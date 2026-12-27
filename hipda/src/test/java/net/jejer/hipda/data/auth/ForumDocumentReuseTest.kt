package net.jejer.hipda.data.auth

import kotlinx.coroutines.runBlocking
import net.jejer.hipda.parser.common.DiscuzCommonParser
import org.jsoup.Jsoup
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class ForumDocumentReuseTest {
    @Test
    fun businessParsingReusesNetworkDocumentAndMetaOffCallerThread() = runBlocking {
        val caller = Thread.currentThread()
        val doc = Jsoup.parse("<div>content</div>")
        val meta = DiscuzCommonParser.parsePageMeta(doc)
        val response = ForumHtmlResponse("https://example.com/", 200, doc.html(), meta).attachParsedDocument(doc)
        response.parseDocument { parsed, header ->
            assertNotSame(caller, Thread.currentThread())
            assertSame(doc, parsed)
            assertSame(meta, header)
        }
    }
}
