package app.echo.android.ui

import app.echo.data.model.Paged
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PagedLoaderTest {
    private val asked = mutableListOf<Int>()
    private fun loader(answer: (Int) -> Load<Paged<Int>>) =
        PagedLoader(TestScope(UnconfinedTestDispatcher()), { it: Int -> it }) { page -> asked += page; flowOf(Load.Loading, answer(page)) }

    @Test
    fun `pages follow each other and an item shows once`() {
        val l = loader { Load.Content(Paged(if (it == 1) listOf(1, 2) else listOf(2, 3), it, hasMore = it < 2)) }
        l.restart()
        assertEquals(listOf(1, 2), l.state.value.list)
        l.more()
        assertEquals(listOf(1, 2, 3), l.state.value.list)
        l.more()
        assertEquals(listOf(1, 2), asked)
    }

    @Test
    fun `an emptied page is followed by the next, a few at most`() {
        val l = loader { Load.Content(Paged(if (it == 3) listOf(1) else emptyList(), it, hasMore = true)) }
        l.restart()
        assertEquals(listOf(1), l.state.value.list)
        assertEquals(listOf(1, 2, 3), asked)
        l.more()
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), asked)
    }

    @Test
    fun `a failed next page keeps the list and can be tried again`() {
        var down = true
        val l = loader { if (it == 2 && down) Load.Error(ErrorKind.OFFLINE) else Load.Content(Paged(listOf(it), it, hasMore = true)) }
        l.restart()
        l.more()
        assertEquals(listOf(1), l.state.value.list)
        assertTrue(l.state.value.moreFailed)
        l.more()
        assertEquals(listOf(1, 2), asked)
        down = false
        l.retryMore()
        assertEquals(listOf(1, 2), l.state.value.list)
        assertFalse(l.state.value.moreFailed)
    }

    @Test
    fun `a failed first page is the list's error, nothing at all is empty`() {
        val failed = loader { Load.Error(ErrorKind.BUSY) }
        failed.restart()
        assertEquals(Load.Error(ErrorKind.BUSY), failed.state.value.items)
        val empty = loader { Load.Empty }
        empty.restart()
        assertEquals(Load.Empty, empty.state.value.items)
    }
}
