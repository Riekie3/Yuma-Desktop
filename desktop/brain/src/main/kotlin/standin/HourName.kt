/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Copied word for word from ui/stats/StatsScreen.kt.
package app.yumadesktop.ui.stats

fun hourName(
    hour: Int,
    clock24: Boolean = false,
): String {
    if (clock24) return "${hour.toString().padStart(2, '0')}:00"
    val twelve = if (hour % 12 == 0) 12 else hour % 12
    return "$twelve ${if (hour < 12) "AM" else "PM"}"
}
