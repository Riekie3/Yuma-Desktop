/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Follows app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/home/QuickPicksSection.kt and
 * its Hero, Card and List contents @ 525b6cf. Carousel (HERO): big covers and a "Roll" button
 * that lands on a random pick and plays it; Card: smaller covers with "Play all"; List: the
 * songs in rows (HomeScreen). Simpler than Android's: the roll lights the covers one after
 * another instead of its spinning 3D effect, and there is no haptic feedback.
 */
package app.yumadesktop.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.quick_picks
import app.yumadesktop.resources.quick_picks_hero_roll_action
import app.yumadesktop.resources.quick_picks_hero_roll_again
import app.yumadesktop.resources.quick_picks_hero_roll_result
import app.yumadesktop.resources.quick_picks_hero_rolling
import app.yumadesktop.ui.items.LocalPageActions
import app.yumadesktop.ui.items.Shelf
import app.yumadesktop.ui.yds.LocalDisableAnimations
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.random.Random

/** How the roll goes: cover by cover, [RollStepMs] apart, [RollSteps] times, then it lands. */
private const val RollSteps = 14
private const val RollStepMs = 90L

private val HeroCover = 280.dp
private val CardCover = 190.dp

private enum class RollPhase { IDLE, ROLLING, LANDED }

/**
 * The quick picks as covers in a row that scrolls sideways. [hero] makes them big and swaps
 * "Play all" for the "Roll" button.
 */
@Composable
internal fun QuickPicksCards(
    tracks: List<Track>,
    hero: Boolean,
    random: Random = Random.Default,
) {
    val actions = LocalPageActions.current
    val still = LocalDisableAnimations.current
    val scope = rememberCoroutineScope()
    val rowState = rememberLazyListState()
    var phase by remember(tracks) { mutableStateOf(RollPhase.IDLE) }
    var lit by remember(tracks) { mutableStateOf<Int?>(null) }
    val play = actions.play

    fun roll() {
        if (phase == RollPhase.ROLLING || tracks.isEmpty() || play == null) return
        phase = RollPhase.ROLLING
        scope.launch {
            val winner = random.nextInt(tracks.size)
            if (!still) {
                val start = random.nextInt(tracks.size)
                for (step in 0 until RollSteps) {
                    val now = (start + step) % tracks.size
                    lit = now
                    rowState.animateScrollToItem(now)
                    delay(RollStepMs)
                }
            }
            lit = winner
            rowState.scrollToItem(winner)
            phase = RollPhase.LANDED
            play(tracks, winner)
        }
    }

    Shelf(
        title = stringResource(Res.string.quick_picks),
        modifier = Modifier.testTag("quick-picks"),
        state = rowState,
        actions =
            if (hero) {
                { RollControls(phase, tracks.getOrNull(lit ?: -1), enabled = play != null, onRoll = ::roll) }
            } else {
                play?.let { start -> { PlayAll("quick-picks-play") { start(tracks, PlayerController.FROM_START) } } }
            },
    ) {
        val size = if (hero) HeroCover else CardCover
        items(tracks.size, key = { tracks[it].id }) { index ->
            QuickPickCard(
                track = tracks[index],
                size = size,
                lit = lit == index && phase != RollPhase.IDLE,
                playing = tracks[index].id == actions.nowPlayingId,
                onClick = play?.let { start -> { start(tracks, index) } },
            )
        }
    }
}

@Composable
private fun RollControls(
    phase: RollPhase,
    pick: Track?,
    enabled: Boolean,
    onRoll: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (phase == RollPhase.LANDED && pick != null) {
            Text(
                stringResource(Res.string.quick_picks_hero_roll_result) + ": " + pick.title,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 4.dp).testTag("quick-picks-result"),
            )
        }
        FilledTonalButton(
            onClick = onRoll,
            enabled = enabled && phase != RollPhase.ROLLING,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("quick-picks-roll"),
        ) {
            Text(
                stringResource(
                    when (phase) {
                        RollPhase.IDLE -> Res.string.quick_picks_hero_roll_action
                        RollPhase.ROLLING -> Res.string.quick_picks_hero_rolling
                        RollPhase.LANDED -> Res.string.quick_picks_hero_roll_again
                    },
                ),
            )
        }
    }
}

/** One cover with the title and artist over its bottom; the one playing, or lit by the roll, gets a frame. */
@Composable
private fun QuickPickCard(
    track: Track,
    size: Dp,
    lit: Boolean,
    playing: Boolean,
    onClick: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(20.dp)
    val frame =
        when {
            lit -> BorderStroke(3.dp, MaterialTheme.colorScheme.primary)
            playing -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
            else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f))
        }
    Box(
        Modifier
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(frame, shape)
            .then(if (onClick != null) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick) else Modifier)
            .testTag("quick-pick"),
    ) {
        AsyncImage(
            model = track.thumbnailUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.5f to Color.Black.copy(alpha = 0.08f),
                    1f to Color.Black.copy(alpha = 0.84f),
                ),
            ),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                track.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artists,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
