package net.jejer.hipda.data.user

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.jejer.hipda.parser.common.DiscuzUrlHelper

@Serializable
data class UserRemark(val uid: String, val username: String = "", val remark: String, val updatedAt: Long)

@Serializable
internal data class RemarkFile(val schemaVersion: Int, val items: List<UserRemark>)

internal object RemarkJson : Serializer<RemarkFile> {
    const val LIMIT = 2 * 1024 * 1024
    override val defaultValue = RemarkFile(1, emptyList())

    fun encode(items: Collection<UserRemark>): ByteArray =
        Json.encodeToString(RemarkFile(1, items.toList())).encodeToByteArray().also { require(it.size <= LIMIT) }

    override suspend fun writeTo(t: RemarkFile, output: OutputStream) = output.write(encode(t.items))

    override suspend fun readFrom(input: InputStream): RemarkFile = try {
        val data = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(data.size() + count <= LIMIT)
            data.write(buffer, 0, count)
        }
        val file = Json.decodeFromString<RemarkFile>(data.toByteArray().decodeToString(throwOnInvalidSequence = true))
        require(file.schemaVersion == 1)
        val ids = HashSet<String>()
        file.items.forEach {
            require(DiscuzUrlHelper.isValidId(it.uid) && it.uid.toInt().toString() == it.uid && ids.add(it.uid))
            require(validRemark(it.remark) && it.username.length <= 128 && it.updatedAt >= 0)
        }
        file
    } catch (e: IllegalArgumentException) {
        throw CorruptionException("Invalid user_remarks.json", e)
    } catch (e: kotlinx.serialization.SerializationException) {
        throw CorruptionException("Malformed user_remarks.json", e)
    }

    fun validRemark(text: String) =
        text.isNotBlank() && text.codePointCount(0, text.length) <= 24 && text.none(Char::isISOControl)
}

/** 不参与系统备份，不随论坛账号切换。所有修改均对最新快照原子合并。 */
@Singleton
class UserRemarkStore @Inject constructor(@ApplicationContext context: Context) {
    private val store = DataStoreFactory.create(
        serializer = RemarkJson,
        corruptionHandler = ReplaceFileCorruptionHandler { RemarkJson.defaultValue },
    ) { File(context.noBackupFilesDir, "user_remarks.json") }
    val records = store.data.map { it.items.associateBy(UserRemark::uid) }

    suspend fun merge(items: Collection<UserRemark>, overwrite: Boolean) {
        val valid = items.filter {
            DiscuzUrlHelper.isValidId(it.uid) && RemarkJson.validRemark(it.remark) && it.username.length <= 128 && it.updatedAt >= 0
        }
        if (valid.isEmpty()) return
        store.updateData { current ->
            val merged = current.items.associateByTo(linkedMapOf(), UserRemark::uid)
            valid.forEach { if (overwrite || it.uid !in merged) merged[it.uid] = it }
            current.copy(items = merged.values.toList())
        }
    }

    suspend fun remove(uid: String?) {
        store.updateData { current ->
            if (uid == null) RemarkJson.defaultValue else current.copy(items = current.items.filterNot { it.uid == uid })
        }
    }
}
