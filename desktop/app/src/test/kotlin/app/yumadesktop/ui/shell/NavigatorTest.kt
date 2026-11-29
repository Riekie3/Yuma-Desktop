/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigatorTest {
    @Test
    fun navigatesAndGoesBack() {
        val navigator = Navigator()
        assertFalse(navigator.canGoBack)
        assertFalse(navigator.back())

        navigator.navigate(Screen.Search)
        navigator.navigate(Screen.Search) // same page: ignored
        navigator.navigate(Screen.Library)
        assertEquals(Screen.Library, navigator.current)

        assertTrue(navigator.back())
        assertEquals(Screen.Search, navigator.current)
        assertTrue(navigator.back())
        assertEquals(Screen.Home, navigator.current)
        assertFalse(navigator.canGoBack)
    }

    @Test
    fun reportsOnlyPagesThatLeftTheStack() {
        val navigator = Navigator()
        val removed = mutableListOf<String>()
        navigator.onRemoved = { removed += it }

        navigator.navigate(Screen.Search)
        navigator.navigate(Screen.Library)
        navigator.navigate(Screen.Search) // Search is now in the stack twice
        navigator.back()
        assertEquals(emptyList<String>(), removed)
        navigator.back()
        assertEquals(listOf("library"), removed)
    }

    @Test
    fun stackDepthIsLimited() {
        val navigator = Navigator(maxDepth = 3)
        repeat(10) { navigator.navigate(Screen.Playlist("$it", "List $it")) }
        var steps = 0
        while (navigator.back()) steps++
        assertEquals(2, steps)
    }
}
