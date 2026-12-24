/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.images
private val pathSize = Regex("w\\d+-h\\d+")
private val squareSize = Regex("=s(\\d+)")
private val brokenSizeSuffix = Regex("-s\\d+")

/**
 * Asks Google's image servers for a [size] x [size] version of a cover, so that small rows do
 * not download large pictures. Other addresses are returned unchanged.
 */
fun resizeThumbnail(
    url: String,
    size: Int,
): String {
    if (!url.contains("googleusercontent.com") && !url.contains("ggpht.com")) return url
    if (pathSize.containsMatchIn(url)) return url.replace(pathSize, "w$size-h$size")
    val match = squareSize.find(url) ?: return url
    val before = url.substring(0, match.range.first)
    val after = url.substring(match.range.last + 1)
    return "$before=s$size${after.replace(brokenSizeSuffix, "")}"
}
