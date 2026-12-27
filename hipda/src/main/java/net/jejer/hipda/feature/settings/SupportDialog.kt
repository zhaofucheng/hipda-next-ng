package net.jejer.hipda.feature.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.experimental.xor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.data.security.installedSignerDigests
import net.jejer.hipda.feature.common.currentHiImageLoader
import net.jejer.hipda.feature.common.readablePrimaryOn
import net.jejer.hipda.feature.imageviewer.requiresLegacyStoragePermission
import net.jejer.hipda.feature.imageviewer.savePictureToGallery
import net.jejer.hipda.ui.designsystem.HiShapeTokens

private const val SUPPORT_JPEG_SHA256 = "a1fe7bc82cf06de7ad88c5e6f833e603f30cb4d508df92cb046c22ef9a7c73e4"

// 微信圆形赞赏码保留原始字节。证书指纹仅用于混淆，完整性由原件摘要校验。
internal suspend fun readVerifiedSupportCode(context: Context, openImage: () -> InputStream): ByteArray? = withContext(Dispatchers.IO) {
    val signer = installedSignerDigests(context).singleOrNull() ?: return@withContext null
    val jpeg = try {
        openImage().use { it.readBytes() }
    } catch (_: Resources.NotFoundException) {
        return@withContext null
    } catch (_: IOException) {
        return@withContext null
    }
    for (i in jpeg.indices) jpeg[i] = jpeg[i] xor signer[i % signer.size]
    jpeg.takeIf { MessageDigest.getInstance("SHA-256").digest(it).toHexString() == SUPPORT_JPEG_SHA256 }
}

private suspend fun saveSupportCode(context: Context, jpeg: ByteArray): Boolean = withContext(Dispatchers.IO) {
    savePictureToGallery(context, "HiPDA_WeChat_${System.currentTimeMillis()}.jpg", "image/jpeg") {
        jpeg.inputStream()
    }
}

@Composable
internal fun SupportDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val accent = colors.readablePrimaryOn(colors.surfaceContainerHigh)
    var saving by remember { mutableStateOf(false) }
    var verifiedCode by remember(context, resources) { mutableStateOf<ByteArray?>(null) }
    var hint by remember(context, resources) { mutableIntStateOf(R.string.image_loading) }
    LaunchedEffect(context, resources) {
        verifiedCode = readVerifiedSupportCode(context) { resources.openRawResource(R.raw.support_code) }
        hint = if (verifiedCode != null) R.string.settings_support_hint else R.string.settings_support_unavailable
    }
    fun save() {
        val jpeg = verifiedCode ?: return
        if (saving) return
        saving = true
        scope.launch {
            try {
                hint = if (saveSupportCode(context, jpeg)) R.string.settings_support_saved else R.string.image_viewer_save_failed
            } finally {
                saving = false
            }
        }
    }
    val permission = if (requiresLegacyStoragePermission() && LocalActivityResultRegistryOwner.current != null) {
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) save() else hint = R.string.image_viewer_save_failed
        }
    } else null
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = HiShapeTokens.Large,
        title = { Text(stringResource(R.string.settings_support)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.settings_support_message), style = MaterialTheme.typography.bodyMedium)
                verifiedCode?.let { jpeg ->
                    // 原始微信卡片的码心在 (576, 420) / 1152。只在展示时放大码区，保存仍使用完整原件。
                    AsyncImage(
                        model = remember(context, jpeg) {
                            ImageRequest.Builder(context).data(jpeg).size(Size.ORIGINAL).build()
                        },
                        imageLoader = currentHiImageLoader(),
                        contentDescription = stringResource(R.string.settings_support_code),
                        modifier = Modifier.size(208.dp).clipToBounds().background(Color.White).graphicsLayer {
                            scaleX = 2f
                            scaleY = 2f
                            translationY = size.height * (2f * (576f - 420f) / 1152f)
                        },
                    )
                }
                Text(stringResource(hint), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    if (requiresLegacyStoragePermission() &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                    ) {
                        if (permission != null) permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        else hint = R.string.image_viewer_save_failed
                    } else save()
                },
                enabled = verifiedCode != null && !saving,
                colors = ButtonDefaults.textButtonColors(contentColor = accent),
            ) {
                Text(stringResource(R.string.settings_support_save))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_action_close), color = accent) } },
    )
}
