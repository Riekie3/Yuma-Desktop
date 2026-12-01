/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_update_available
import app.yumadesktop.resources.desktop_update_dismiss
import app.yumadesktop.resources.desktop_update_download
import app.yumadesktop.update.UpdateChecker
import org.jetbrains.compose.resources.stringResource

/**
 * A slim bar above the pages when a newer release exists: "Download" opens the release page in
 * the browser, "Dismiss" hides it for that release. Nothing is downloaded or installed by the app.
 */
@Composable
fun UpdateBanner(updates: UpdateChecker) {
    val release by updates.available.collectAsState()
    val found = release ?: return
    val links = LocalUriHandler.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("update-banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(Res.string.desktop_update_available, found.version),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).testTag("update-banner-text"),
        )
        TextButton(
            onClick = { links.openUri(found.pageUrl) },
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("update-download"),
        ) { Text(stringResource(Res.string.desktop_update_download)) }
        TextButton(
            onClick = { updates.dismiss() },
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("update-dismiss"),
        ) { Text(stringResource(Res.string.desktop_update_dismiss)) }
    }
}
