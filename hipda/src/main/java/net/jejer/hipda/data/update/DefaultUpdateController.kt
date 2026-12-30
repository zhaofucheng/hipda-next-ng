package net.jejer.hipda.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.jejer.hipda.BuildConfig
import net.jejer.hipda.di.ApplicationScope
import net.jejer.hipda.di.UpdateHttpClient
import okhttp3.OkHttpClient

@Singleton
class DefaultUpdateController internal constructor(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val clockMs: () -> Long,
    private val scope: CoroutineScope,
) : UpdateController {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @UpdateHttpClient httpClient: OkHttpClient,
        @ApplicationScope scope: CoroutineScope,
    ) : this(context, httpClient, System::currentTimeMillis, scope)

    private class Task {
        lateinit var job: Job
        fun cancel() = job.cancel()
    }

    private val lock = Any()
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    override val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val updatesDir: File get() = File(context.cacheDir, UPDATES_DIR_NAME)
    private val downloads by lazy { ApkDownloads(updatesDir, clockMs) }
    private var autoTask: Task? = null
    private var manualTask: Task? = null
    private var workTask: Task? = null
    private var ignoreWriteJob: Job? = null
    private var activeSessionId: Int? = null
    private var activeInstallManifest: UpdateManifest? = null
    private var installRecoveryJob: Job? = null
    private val cleanupJob: Job = scope.launch(Dispatchers.IO) { performStartupCleanup() }

    private fun prefs() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun autoCheckOnLaunch() {
        synchronized(lock) {
            if (_state.value != UpdateState.Idle || autoTask?.job?.isActive == true || manualTask?.job?.isActive == true) return
            autoTask = launchTask { task ->
                try {
                    val now = clockMs()
                    val prefs = prefs()
                    val last = prefs.takeIf { it.contains(KEY_LAST_AUTO_CHECK_AT_MS) }?.getLong(KEY_LAST_AUTO_CHECK_AT_MS, 0L)
                    val interval = if (prefs.getBoolean(KEY_AUTO_CHECK_SUCCEEDED, false)) AUTO_CHECK_INTERVAL_MS else AUTO_FAILURE_INTERVAL_MS
                    if (last != null && now >= last && now - last < interval) return@launchTask
                    val manifest = fetchManifestOrNull()
                    currentCoroutineContext().ensureActive()
                    if (synchronized(lock) { autoTask !== task }) return@launchTask
                    prefs.edit(commit = true) {
                        putLong(KEY_LAST_AUTO_CHECK_AT_MS, clockMs())
                        putBoolean(KEY_AUTO_CHECK_SUCCEEDED, manifest != null)
                    }
                    val available = checkResult(manifest) as? UpdateState.Available ?: return@launchTask
                    synchronized(lock) { ignoreWriteJob }?.join()
                    val ignored = prefs.getInt(KEY_IGNORED_VERSION_CODE, 0)
                    val active = currentCoroutineContext().isActive
                    synchronized(lock) {
                        if (active && autoTask === task && _state.value == UpdateState.Idle && available.manifest.versionCode != ignored) {
                            autoTask = null
                            _state.value = available
                        }
                    }
                } finally {
                    synchronized(lock) { if (autoTask === task) autoTask = null }
                }
            }
        }
    }

    override fun checkNow() {
        val autoToCancel: Task?
        synchronized(lock) {
            if (_state.value.busy || manualTask?.job?.isActive == true) return
            autoToCancel = autoTask.also { autoTask = null }
            manualTask = launchTask { task ->
                try {
                    val next = checkResult(fetchManifestOrNull())
                    val active = currentCoroutineContext().isActive
                    synchronized(lock) {
                        if (active && manualTask === task && _state.value == UpdateState.Checking) {
                            manualTask = null
                            _state.value = next
                        }
                    }
                } finally {
                    synchronized(lock) { if (manualTask === task) manualTask = null }
                }
            }
            _state.value = UpdateState.Checking
        }
        autoToCancel?.cancel()
    }

    override fun startUpdate() {
        val autoToCancel: Task?
        synchronized(lock) {
            val manifest = when (val current = _state.value) {
                is UpdateState.Available -> current.manifest
                is UpdateState.Failed -> current.manifest?.takeIf { current.failure != UpdateFailure.Check }
                else -> null
            } ?: return
            if (workTask?.job?.isActive == true) return
            autoToCancel = autoTask.also { autoTask = null }
            workTask = launchWorkTask { task -> stageAndInstall(manifest, task, allowDownload = true) }
            _state.value = UpdateState.Downloading(manifest, 0L, manifest.size, preparing = true)
        }
        autoToCancel?.cancel()
    }

    override fun onInstallPermissionResult() {
        synchronized(lock) {
            val current = _state.value as? UpdateState.NeedsInstallPermission ?: return
            if (workTask?.job?.isActive == true || activeSessionId != null || !canInstallUnknownApps()) return
            workTask = launchWorkTask { task -> stageAndInstall(current.manifest, task, allowDownload = false) }
            _state.value = current.copy(preparing = true)
        }
    }

    private fun canInstallUnknownApps(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    override fun onConfirmIntentLaunched() {
        val (sid, manifest) = synchronized(lock) {
            val current = _state.value as? UpdateState.ConfirmInstall ?: return
            _state.value = UpdateState.Installing(current.manifest)
            activeSessionId to current.manifest
        }
        if (sid != null) {
            installRecoveryJob?.cancel()
            installRecoveryJob = scope.launch(Dispatchers.IO) {
                kotlinx.coroutines.delay(INSTALLING_RECOVERY_CHECK_DELAY_MS)
                val info = runCatching { context.packageManager.packageInstaller.getSessionInfo(sid) }.getOrNull()
                if (info == null) {
                    synchronized(lock) {
                        if (activeSessionId == sid && (_state.value as? UpdateState.Installing)?.manifest == manifest) {
                            clearActiveSessionLocked()
                            _state.value = UpdateState.Idle
                        }
                    }
                }
            }
        }
    }

    override fun onConfirmIntentLaunchFailed() {
        val sid = synchronized(lock) {
            val current = _state.value as? UpdateState.ConfirmInstall ?: return
            clearActiveSessionLocked().also { _state.value = UpdateState.Failed(current.manifest, UpdateFailure.Install) }
        }
        if (sid != null) abandonSessionBestEffort(sid)
    }

    override fun cancel() = abortToIdle(cancelManualCheck = true, onlyDismissible = false)

    override fun dismiss() = abortToIdle(cancelManualCheck = false, onlyDismissible = true)

    override fun ignoreCurrent() {
        synchronized(lock) {
            val versionCode = (_state.value as? UpdateState.Available)?.manifest?.versionCode ?: return
            _state.value = UpdateState.Idle
            val prev = ignoreWriteJob
            ignoreWriteJob = scope.launch(Dispatchers.IO) {
                prev?.join()
                prefs().edit(commit = true) { putInt(KEY_IGNORED_VERSION_CODE, versionCode) }
            }
        }
    }

    internal fun onInstallCallback(intent: Intent) {
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, INVALID_SESSION_ID)
        var sessionToAbandon: Int? = null
        synchronized(lock) {
            if (sessionId == INVALID_SESSION_ID || sessionId != activeSessionId) return
            val manifest = activeInstallManifest ?: return
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    if (_state.value is UpdateState.Installing) return
                    val confirmIntent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    if (confirmIntent != null) _state.value = UpdateState.ConfirmInstall(manifest, confirmIntent)
                    else { sessionToAbandon = clearActiveSessionLocked(); _state.value = UpdateState.Failed(manifest, UpdateFailure.Install) }
                }
                PackageInstaller.STATUS_SUCCESS -> clearActiveSessionLocked()
                PackageInstaller.STATUS_FAILURE_ABORTED -> { clearActiveSessionLocked(); _state.value = UpdateState.Idle }
                PackageInstaller.STATUS_FAILURE_STORAGE -> { clearActiveSessionLocked(); _state.value = UpdateState.Failed(manifest, UpdateFailure.Storage) }
                else -> { clearActiveSessionLocked(); _state.value = UpdateState.Failed(manifest, UpdateFailure.Install) }
            }
        }
        if (sessionToAbandon != null) abandonSessionBestEffort(sessionToAbandon)
    }

    private suspend fun stageAndInstall(manifest: UpdateManifest, task: Task, allowDownload: Boolean) {
        cleanupJob.join()
        val finalFile = File(updatesDir, "${manifest.versionCode}.apk")
        try {
            val cachedValid = finalFile.isFile &&
                UpdateNetwork.verifyFileSizeAndSha256(finalFile, manifest) &&
                verifyApkArchive(context, finalFile, manifest)
            if (!cachedValid) {
                if (!allowDownload) throw UpdateVerificationException("Cached APK verification failed")
                currentCoroutineContext().ensureActive()
                synchronized(lock) {
                    if (workTask !== task) throw CancellationException()
                    if (finalFile.exists()) finalFile.delete()
                    _state.value = UpdateState.Downloading(manifest, 0L, manifest.size)
                }
                val tmpPart = downloads.download(httpClient, manifest) { progress ->
                    synchronized(lock) {
                        if (workTask === task && _state.value is UpdateState.Downloading) _state.value = progress
                    }
                }
                synchronized(lock) {
                    if (workTask !== task || !task.job.isActive) {
                        tmpPart.delete()
                        throw CancellationException()
                    }
                    _state.value = UpdateState.Downloading(manifest, manifest.size, manifest.size, preparing = true)
                    if (!tmpPart.renameTo(finalFile)) {
                        tmpPart.delete()
                        throw UpdateStorageException(IOException("Failed to rename APK"))
                    }
                }
                if (!verifyApkArchive(context, finalFile, manifest)) throw UpdateVerificationException("APK verification failed")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: UpdateVerificationException) {
            synchronized(lock) { if (workTask === task) finalFile.delete() }
            finishWorkWithState(task, UpdateState.Failed(manifest, UpdateFailure.Verification))
            return
        } catch (_: UpdateStorageException) {
            finishWorkWithState(task, UpdateState.Failed(manifest, UpdateFailure.Storage))
            return
        } catch (_: IOException) {
            finishWorkWithState(task, UpdateState.Failed(manifest, if (allowDownload) UpdateFailure.Download else UpdateFailure.Verification))
            return
        }
        if (!canInstallUnknownApps()) {
            finishWorkWithState(task, UpdateState.NeedsInstallPermission(manifest))
            return
        }
        commitInstallSession(manifest, finalFile, task)
    }

    private suspend fun commitInstallSession(manifest: UpdateManifest, apkFile: File, task: Task) {
        currentCoroutineContext().ensureActive()
        val pi = context.packageManager.packageInstaller
        val length = apkFile.length()
        var sessionId: Int? = null
        var session: PackageInstaller.Session? = null
        try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(length)
            }
            val sid = pi.createSession(params).also { sessionId = it }
            val registered = synchronized(lock) { if (workTask !== task) false else { activeSessionId = sid; activeInstallManifest = manifest; true } }
            if (!registered) { abandonSessionBestEffort(sid); return }
            val opened = pi.openSession(sid).also { session = it }
            opened.openWrite("base.apk", 0L, length).use { out ->
                apkFile.inputStream().use { it.copyTo(out) }
                opened.fsync(out)
            }
            val active = currentCoroutineContext().isActive
            val canCommit = synchronized(lock) {
                if (active && workTask === task && activeSessionId == sid) {
                    workTask = null
                    true
                } else false
            }
            if (!canCommit) { abandonSession(opened, sid); return }
            opened.commit(createInstallStatusPendingIntent(context, sid).intentSender)
            opened.close()
        } catch (e: CancellationException) {
            abandonSession(session, sessionId)
            synchronized(lock) { if (sessionId != null && activeSessionId == sessionId) clearActiveSessionLocked() }
            throw e
        } catch (e: Exception) {
            if (e is IOException || e is SecurityException || e is IllegalStateException || e is IllegalArgumentException) {
                abandonSession(session, sessionId)
                synchronized(lock) {
                    if ((sessionId != null && activeSessionId == sessionId) || workTask === task) {
                        if (workTask === task) workTask = null
                        if (sessionId != null && activeSessionId == sessionId) clearActiveSessionLocked()
                        _state.value = UpdateState.Failed(manifest, UpdateFailure.Install)
                    }
                }
            } else throw e
        }
    }

    private fun abortToIdle(cancelManualCheck: Boolean, onlyDismissible: Boolean) {
        val workToCancel: Task?
        val checkToCancel: Task?
        val sessionToAbandon: Int?
        synchronized(lock) {
            if (onlyDismissible) {
                when (_state.value) {
                    is UpdateState.NeedsInstallPermission -> Unit
                    is UpdateState.Available, is UpdateState.UpToDate, is UpdateState.Incompatible, is UpdateState.Failed -> { _state.value = UpdateState.Idle; return }
                    else -> return
                }
            }
            workToCancel = workTask.also { workTask = null }
            checkToCancel = if (cancelManualCheck) manualTask.also { manualTask = null } else null
            sessionToAbandon = clearActiveSessionLocked()
            _state.value = UpdateState.Idle
        }
        workToCancel?.cancel()
        checkToCancel?.cancel()
        if (sessionToAbandon != null) abandonSessionBestEffort(sessionToAbandon)
    }

    private suspend fun fetchManifestOrNull(): UpdateManifest? {
        val manifest = try {
            // Bound the whole check, including redirects and the legacy Releases asset.
            withTimeoutOrNull(15_000L) { UpdateNetwork.fetchManifest(httpClient) } ?: return null
        } catch (e: Exception) {
            if (e is IOException || e is IllegalArgumentException) return null else throw e
        }
        cleanupJob.join()
        currentCoroutineContext().ensureActive()
        downloads.prune(manifest)
        return manifest
    }

    private fun launchTask(block: suspend (Task) -> Unit): Task = Task().apply {
        job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) { block(this@apply) }
        job.start()
    }

    private fun launchWorkTask(block: suspend (Task) -> Unit): Task = launchTask { task ->
        try { block(task) } finally { synchronized(lock) { if (workTask === task) workTask = null } }
    }

    private fun finishWorkWithState(task: Task, nextState: UpdateState) = synchronized(lock) {
        if (workTask === task) { workTask = null; _state.value = nextState }
    }

    private fun abandonSession(session: PackageInstaller.Session?, sessionId: Int?) {
        if (session != null) {
            try { session.abandon() } catch (_: SecurityException) {} catch (_: IllegalStateException) {}
            session.close()
        } else if (sessionId != null) {
            abandonSessionBestEffort(sessionId)
        }
    }

    private fun abandonSessionBestEffort(sessionId: Int) =
        try { context.packageManager.packageInstaller.abandonSession(sessionId) } catch (_: SecurityException) {}

    private fun clearActiveSessionLocked(): Int? = activeSessionId.also {
        activeSessionId = null
        activeInstallManifest = null
        installRecoveryJob?.cancel()
        installRecoveryJob = null
    }

    private fun checkResult(manifest: UpdateManifest?): UpdateState = when {
        manifest == null -> UpdateState.Failed(null, UpdateFailure.Check)
        manifest.versionCode <= BuildConfig.VERSION_CODE -> UpdateState.UpToDate
        Build.VERSION.SDK_INT < manifest.minSdk -> UpdateState.Incompatible(manifest)
        else -> UpdateState.Available(manifest)
    }

    private fun performStartupCleanup() {
        runCatching { downloads.prune() }
        runCatching {
            context.packageManager.packageInstaller.mySessions
                .filter { Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !it.isSealed }
                .forEach { abandonSessionBestEffort(it.sessionId) }
        }
    }

    companion object {
        internal const val PREFS_NAME: String = "hipda_next_update"
        internal const val AUTO_CHECK_INTERVAL_MS: Long = 24L * 60L * 60L * 1000L
        internal const val AUTO_FAILURE_INTERVAL_MS: Long = 15L * 60L * 1000L
        internal const val UPDATES_DIR_NAME: String = "updates"
        private const val INSTALLING_RECOVERY_CHECK_DELAY_MS: Long = 90_000L
        private const val KEY_LAST_AUTO_CHECK_AT_MS: String = "last_auto_check_at_ms"
        private const val KEY_AUTO_CHECK_SUCCEEDED = "auto_check_succeeded"
        private const val KEY_IGNORED_VERSION_CODE: String = "ignored_version_code"
        private const val INVALID_SESSION_ID: Int = -1
    }
}
