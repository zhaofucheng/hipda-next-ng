package net.jejer.hipda.data.user

import java.io.ByteArrayInputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class UserRemarkTest {
    @Test
    fun importKeepsOriginalIdentityAndRejectsInvalidFiles() = runTest {
        val row = UserRemark("345", "原名", "摄影爱好者", 19)
        val bytes = RemarkJson.encode(listOf(row))
        assertEquals(listOf(row), RemarkJson.readFrom(bytes.inputStream()).items)
        val invalid = listOf(
            RemarkJson.encode(listOf(row, row)),
            RemarkJson.encode(listOf(row.copy(uid = "0"))),
            RemarkJson.encode(listOf(row.copy(remark = " "))),
            RemarkJson.encode(listOf(row.copy(remark = "😀".repeat(25)))),
            ByteArray(RemarkJson.LIMIT + 1),
            """{"schemaVersion":2,"items":[]}""".encodeToByteArray(),
        )
        for (file in invalid) assertTrue(runCatching { RemarkJson.readFrom(ByteArrayInputStream(file)) }.isFailure)
        assertTrue(RemarkJson.validRemark("😀".repeat(24)))
    }
}
