/*
 * YumaPlayer (2026) | Original work by MuwMix
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/component/YumaMascot.kt
 * and YumaEmptyState.kt @ 525b6cf. The pictures are upstream's, scaled to 480 px.
 */
package app.yumadesktop.ui.yds

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.yuma_alert
import app.yumadesktop.resources.yuma_chill
import app.yumadesktop.resources.yuma_panic
import app.yumadesktop.resources.yuma_shrug
import app.yumadesktop.resources.yuma_stress
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

enum class YumaMood(
    val drawable: DrawableResource,
) {
    Chill(Res.drawable.yuma_chill),
    Alert(Res.drawable.yuma_alert),
    Stress(Res.drawable.yuma_stress),
    Panic(Res.drawable.yuma_panic),
    Shrug(Res.drawable.yuma_shrug),
}

@Composable
fun YumaMascot(
    mood: YumaMood,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    Image(
        painter = painterResource(mood.drawable),
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = ContentScale.Fit,
    )
}

/** What a page shows when there is nothing in it (or something went wrong). */
@Composable
fun YumaEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    mood: YumaMood = YumaMood.Shrug,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            YumaMascot(mood, Modifier.size(150.dp).testTag("mascot-${mood.name}"))
            Spacer(Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    textAlign = TextAlign.Center,
                )
            }
            if (action != null) {
                Spacer(Modifier.height(16.dp))
                action()
            }
        }
    }
}
