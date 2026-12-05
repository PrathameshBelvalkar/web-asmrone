package app.echo.core.model

import app.echo.core.model.music.Page
import app.echo.core.model.music.PagedData
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

// Ported from tests/unit/paged-data.test.ts.
class PagedDataTest {
    @Test
    fun `single loads once and returns null as the continuation`() = runTest {
        var calls = 0
        val paged = PagedData.single { calls++; listOf(1, 2) }
        assertEquals(Page(listOf(1, 2), null), paged.loadPage(null))
        assertEquals(listOf(1, 2), paged.loadAll())
        assertEquals(1, calls)
    }

    @Test
    fun `continuous caches each page by its token`() = runTest {
        val requested = mutableListOf<String?>()
        val paged = PagedData.continuous { cont ->
            requested += cont
            val next = when (cont) { null -> "1"; "1" -> "2"; else -> null }
            Page(listOf("p${cont ?: "0"}"), next)
        }
        paged.loadPage(null)
        paged.loadPage(null)
        paged.loadPage("1")
        assertEquals(listOf(null, "1"), requested)
    }

    @Test
    fun `continuous loadAll walks every page`() = runTest {
        val paged = PagedData.continuous { cont ->
            val n = cont?.toInt() ?: 1
            Page(listOf(n), if (n < 3) (n + 1).toString() else null)
        }
        assertEquals(listOf(1, 2, 3), paged.loadAll())
    }

    @Test
    fun `continuous invalidate forces a reload`() = runTest {
        var calls = 0
        val paged = PagedData.continuous { calls++; Page(listOf(calls), null) }
        paged.loadPage(null)
        paged.invalidate(null)
        assertEquals(listOf(2), paged.loadPage(null).data)
    }

    @Test
    fun `concat continues across sources with index_token continuations`() = runTest {
        val a = PagedData.continuous { cont -> if (cont == null) Page(listOf("a1"), "x") else Page(listOf("a2"), null) }
        val b = PagedData.single { listOf("b1") }
        val paged = PagedData.concat(a, b)
        assertEquals(Page(listOf("a1"), "0_x"), paged.loadPage(null))
        assertEquals(Page(listOf("a2"), "1_"), paged.loadPage("0_x"))
        assertEquals(Page(listOf("b1"), "2_"), paged.loadPage("1_"))
        assertEquals(Page(emptyList<String>(), null), paged.loadPage("2_"))
    }

    @Test
    fun `concat loadAll concatenates all sources`() = runTest {
        val paged = PagedData.concat(PagedData.single { listOf(1) }, PagedData.single { listOf(2, 3) })
        assertEquals(listOf(1, 2, 3), paged.loadAll())
    }

    @Test
    fun `concat requires at least one source`() {
        assertFailsWith<IllegalArgumentException> { PagedData.concat<Int>() }
    }
}
