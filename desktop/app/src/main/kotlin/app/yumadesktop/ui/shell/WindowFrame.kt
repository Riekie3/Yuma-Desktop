/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.close
import app.yumadesktop.resources.desktop_window_maximize
import app.yumadesktop.resources.desktop_window_minimize
import java.awt.Cursor
import org.jetbrains.compose.resources.stringResource

/*
 * The window without Windows' title bar: the app draws minimise, maximise and close itself and
 * says where the window can be picked up. With no [WindowFrame] (tests, pictures, or when
 * Windows would not give up its title bar) none of this shows or does anything.
 */

/** What the app's own buttons and drag areas ask of the window. */
interface WindowFrame {
    fun minimize()

    fun toggleMaximize()

    fun close()

    /** The mouse is down and moving: Windows takes over and moves the window, snapping as usual. */
    fun startMove()

    /** The mouse went down on the top edge. */
    fun startTopResize()
}

val LocalWindowFrame = staticCompositionLocalOf<WindowFrame?> { null }

private val CloseColor = Color(0xFFFF5F57)
private val MinimizeColor = Color(0xFFFEBC2E)
private val MaximizeColor = Color(0xFF28C840)
private val GlyphColor = Color(0xB3000000)

private enum class Glyph { CLOSE, MINIMIZE, MAXIMIZE }

/**
 * The three round window buttons, in Windows' order; their signs show while the mouse is over
 * them. They belong in the window's top right corner.
 */
@Composable
fun WindowButtons(modifier: Modifier = Modifier) {
    val frame = LocalWindowFrame.current ?: return
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(modifier.hoverable(source).testTag("window-buttons"), verticalAlignment = Alignment.CenterVertically) {
        val dot: @Composable (Color, Glyph, String, String, () -> Unit) -> Unit = { color, glyph, label, tag, onClick ->
            Box(
                Modifier
                    .size(20.dp)
                    .testTag(tag)
                    .semantics { contentDescription = label }
                    // No highlight: a square behind a round button looks wrong.
                    .clickable(interactionSource = null, indication = null, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(12.dp).background(color, CircleShape)) {
                    if (hovered) Canvas(Modifier.size(12.dp)) { sign(glyph) }
                }
            }
        }
        dot(MinimizeColor, Glyph.MINIMIZE, stringResource(Res.string.desktop_window_minimize), "window-minimize", frame::minimize)
        dot(MaximizeColor, Glyph.MAXIMIZE, stringResource(Res.string.desktop_window_maximize), "window-maximize", frame::toggleMaximize)
        dot(CloseColor, Glyph.CLOSE, stringResource(Res.string.close), "window-close", frame::close)
    }
}

private fun DrawScope.sign(glyph: Glyph) {
    val near = size.width * 0.3f
    val far = size.width * 0.7f
    val middle = size.width * 0.5f
    val width = 1.4.dp.toPx()

    fun line(
        from: Offset,
        to: Offset,
    ) = drawLine(GlyphColor, from, to, width, StrokeCap.Round)

    when (glyph) {
        Glyph.CLOSE -> {
            line(Offset(near, near), Offset(far, far))
            line(Offset(far, near), Offset(near, far))
        }
        Glyph.MINIMIZE -> line(Offset(near * 0.85f, middle), Offset(far * 1.08f, middle))
        Glyph.MAXIMIZE -> drawRect(GlyphColor, Offset(near, near), Size(far - near, far - near), style = Stroke(width))
    }
}

/**
 * Lets the window be picked up here: drag moves it, double-click maximises or restores it.
 * Presses that a button or text box already used are left alone.
 */
@Composable
fun Modifier.windowDrag(): Modifier {
    val frame = LocalWindowFrame.current ?: return this
    return pointerInput(frame) {
        var lastClick = Long.MIN_VALUE / 2
        val slop = 4.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown()
            if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val second = down.uptimeMillis - lastClick < viewConfiguration.doubleTapTimeoutMillis
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    // Only now: Windows will not maximise while the button is still held.
                    if (second) frame.toggleMaximize()
                    lastClick = if (second) Long.MIN_VALUE / 2 else change.uptimeMillis
                    break
                }
                if ((change.position - down.position).getDistance() > slop) {
                    change.consume()
                    lastClick = Long.MIN_VALUE / 2
                    frame.startMove()
                    break
                }
            }
        }
    }
}

/** A strip with the buttons for screens without the sidebar (first-run setup). */
@Composable
fun WindowTitleStrip() {
    if (LocalWindowFrame.current == null) return
    Row(
        Modifier.fillMaxWidth().windowDrag().height(40.dp).padding(end = 16.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WindowButtons()
    }
}

/** The window with its top edge still resizable, now that there is no title bar above the app. */
@Composable
fun WindowArea(content: @Composable () -> Unit) {
    val frame = LocalWindowFrame.current
    Box {
        content()
        if (frame != null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .pointerHoverIcon(PointerIcon(Cursor(Cursor.N_RESIZE_CURSOR)))
                    .pointerInput(frame) {
                        awaitEachGesture {
                            awaitFirstDown()
                            frame.startTopResize()
                        }
                    }.testTag("window-top-edge"),
            )
        }
    }
}
