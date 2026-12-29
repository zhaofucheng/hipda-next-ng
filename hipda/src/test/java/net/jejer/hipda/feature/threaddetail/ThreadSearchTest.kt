package net.jejer.hipda.feature.threaddetail

import net.jejer.hipda.parser.threaddetail.*
import org.junit.Assert.*
import org.junit.Test

class ThreadSearchTest {
    @Test
    fun searchesCodeAndAuthorAndResumesWithoutDuplicatingFloors() {
        val floor = PostFloor("42", 3, 1, "5", "Linus", null, "", false, null, null, null, listOf(ContentBlock.Code("Kotlin")))
        assertNotNull(findThreadHit(floor, "linus"))
        assertNull(findThreadHit(floor, "nothing"))
        val hit = requireNotNull(findThreadHit(floor, "kotlin"))
        val search = ThreadSearch()
        search.input = "kotlin"
        search.submit()
        search.append(2, listOf(hit.copy(pid = "55", page = 2)))
        search.running = false
        search.submit()
        search.append(1, listOf(hit, hit))
        assertEquals(listOf("42", "55"), search.hits.map { it.pid })
        search.reset("other")
        assertTrue(search.hits.isEmpty() && search.done.isEmpty() && !search.running)
    }
}
