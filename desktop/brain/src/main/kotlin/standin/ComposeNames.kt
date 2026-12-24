/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package androidx.compose.runtime
@Target(AnnotationTarget.CLASS) annotation class Immutable
class StandInLocal<T>(val default: () -> T)
fun <T> staticCompositionLocalOf(default: () -> T) = StandInLocal(default)
