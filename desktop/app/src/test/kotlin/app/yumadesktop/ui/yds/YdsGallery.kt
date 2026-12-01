/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.yds

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.favorite
import app.yumadesktop.resources.library_music
import app.yumadesktop.resources.play
import app.yumadesktop.resources.speed
import app.yumadesktop.ui.theme.LocalYumaColors
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.jetbrains.compose.resources.painterResource

/** A made-up cover: blocks of [colors], left to right. */
fun stripes(colors: List<Color>): ImageBitmap {
    val image = ImageBitmap(120, 120)
    val canvas = Canvas(image)
    val width = 120f / colors.size
    colors.forEachIndexed { index, color ->
        canvas.drawRect(
            index * width,
            0f,
            (index + 1) * width,
            120f,
            Paint().apply {
                this.color = color
                style = PaintingStyle.Fill
            },
        )
    }
    return image
}

/** Every YDS component on one page (task 5.1 check). */
@Composable
fun YdsGallery() {
    Surface(Modifier.fillMaxSize()) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.width(600.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NavigationTitle("Section title", label = "Label", subtitle = "Subtitle", onClick = {})
                ChipsRow(
                    chips = listOf(1 to "Chill", 2 to "Focus", 3 to "Workout", 4 to "Party"),
                    selected = 2,
                    onSelect = {},
                    icons = mapOf(4 to Res.drawable.favorite),
                )
                YdsListItem(
                    "A song in a list",
                    subtitle = "Artist · 3:45",
                    thumbnail = { Cover(null, YdsDimens.ListThumbnailSize) },
                    trailing = { Icon(painterResource(Res.drawable.favorite), null) },
                )
                YdsListItem(
                    "The song that is playing, with a very long title that does not fit on one line at all",
                    subtitle = "Artist",
                    active = true,
                    thumbnail = { Cover(null, YdsDimens.ListThumbnailSize) },
                )
                Row {
                    YdsGridItem("Album card", subtitle = "2026", onPlay = {}) {
                        Cover(null, YdsDimens.GridThumbnailHeight, shape = coverShape(radius = YdsDimens.GridThumbnailCornerRadius))
                    }
                    YdsGridItem("Artist card", subtitle = "Artist") {
                        Cover(null, YdsDimens.GridThumbnailHeight, shape = CircleShape)
                    }
                    Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Glass cards", style = MaterialTheme.typography.labelLarge)
                        listOf("First", "Middle", "Last").forEachIndexed { index, name ->
                            Box(Modifier.width(180.dp).yumaGlassCard(position = yumaSegmentPosition(index, 3)).padding(12.dp)) {
                                Text(name)
                            }
                        }
                    }
                }
                SettingsGroup("Settings group") {
                    SettingsGroupRow("Speed", icon = Res.drawable.speed, description = "A description", onClick = {})
                    SettingsGroupRow("Library", icon = Res.drawable.library_music, trailing = { Switch(true, onCheckedChange = null) })
                }
                MarqueeText("Marquee text that scrolls sideways while the mouse is over its row, because it is too long")
                Text("Sine wave line", style = MaterialTheme.typography.labelLarge)
                SineWaveLine(Modifier.fillMaxWidth().height(16.dp), color = MaterialTheme.colorScheme.primary, animate = true)
            }
            Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Blurred glass over a picture (left) and with blur off (right)", style = MaterialTheme.typography.labelLarge)
                val haze = rememberHazeState()
                Box(Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(16.dp))) {
                    Row(Modifier.fillMaxSize().hazeSource(haze)) {
                        for (color in listOf(Color(0xFFE91E63), Color(0xFFFFC107), Color(0xFF4CAF50), Color(0xFF2196F3))) {
                            Column(Modifier.weight(1f).fillMaxSize().background(color), verticalArrangement = Arrangement.Center) {
                                repeat(5) { Text("TEXT BEHIND", color = Color.Black, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(Modifier.weight(1f).fillMaxSize().glassPanel(haze).testTag("blur-panel"), Alignment.Center) {
                            Text("Blur")
                        }
                        Box(Modifier.weight(1f).fillMaxSize().glassPanel(null), Alignment.Center) { Text("No blur") }
                    }
                }
                Text("Colours read from a cover", style = MaterialTheme.typography.labelLarge)
                val cover = stripes(listOf(Color(0xFF1565C0), Color(0xFF1565C0), Color(0xFFFFA000)))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("cover-colors")) {
                    for (color in listOf(ArtworkColors.themeColor(cover)) + ArtworkColors.gradient(cover)) {
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(color).coverBorder(RoundedCornerShape(8.dp)))
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(70.dp)
                        .background(Brush.horizontalGradient(ArtworkColors.gradient(cover)), RoundedCornerShape(16.dp)),
                    Alignment.Center,
                ) {
                    Icon(painterResource(Res.drawable.play), null, Modifier.size(56.dp).transparentIconShadow(), tint = Color.White)
                }
                Text("Loading shimmer", style = MaterialTheme.typography.labelLarge)
                ShimmerHost {
                    Row {
                        ListItemPlaceholder(Modifier.width(300.dp))
                        ButtonPlaceholder(Modifier.padding(16.dp).width(120.dp))
                    }
                    Row {
                        GridItemPlaceholder()
                        GridItemPlaceholder()
                        Column(Modifier.width(160.dp)) { repeat(4) { TextPlaceholder() } }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (mood in YumaMood.entries) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            YumaMascot(mood, Modifier.size(90.dp))
                            Text(mood.name, style = MaterialTheme.typography.labelSmall, color = LocalYumaColors.current.textSecondary)
                        }
                    }
                }
                YumaEmptyState("Nothing here yet", subtitle = "An empty page") { Button(onClick = {}) { Text("Action") } }
            }
        }
    }
}
