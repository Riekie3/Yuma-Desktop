/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.yumadesktop.account.SignInController
import app.yumadesktop.playlistcopy.PlaylistCopyController
import app.yumadesktop.scrobble.ScrobbleServices
import app.yumadesktop.update.UpdateChecker
import app.yumadesktop.youtube.AccountState
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.about
import app.yumadesktop.resources.account
import app.yumadesktop.resources.appearance
import app.yumadesktop.resources.content
import app.yumadesktop.resources.desktop_network
import app.yumadesktop.resources.integration
import app.yumadesktop.resources.lyrics
import app.yumadesktop.resources.player_and_audio
import app.yumadesktop.resources.storage
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.sync.SyncController
import app.yumadesktop.ui.shell.LocalShellState
import app.yumadesktop.ui.yds.hoverHighlight
import app.yumadesktop.ui.yds.softened
import app.yumadesktop.youtube.YouTubeSession
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The parts of Settings, in the order listed. Integrations holds Spotify (with the playlist
 * copy), Last.fm and ListenBrainz.
 */
enum class SettingsPage(
    val title: StringResource,
) {
    APPEARANCE(Res.string.appearance),
    CONTENT(Res.string.content),
    PLAYER(Res.string.player_and_audio),
    LYRICS(Res.string.lyrics),
    NETWORK(Res.string.desktop_network),
    ACCOUNTS(Res.string.account),
    STORAGE(Res.string.storage),
    INTEGRATIONS(Res.string.integration),
    ABOUT(Res.string.about),
    ;

    val testTag: String
        get() = "settings-page-${name.lowercase()}"
}

/**
 * Settings (task 5.12): the parts on the left, the chosen one on the right. Every change is
 * saved at once (the network settings on Apply) and used from then on.
 */
@Composable
fun SettingsScreen(
    settings: SettingsStore,
    youTube: YouTubeSession? = null,
    signIn: SignInController? = null,
    sync: SyncController? = null,
    storage: AppStorage? = null,
    scrobbling: ScrobbleServices? = null,
    playlistCopy: PlaylistCopyController? = null,
    updates: UpdateChecker? = null,
) {
    val pages =
        SettingsPage.entries.filter {
            when (it) {
                SettingsPage.ACCOUNTS -> youTube != null && signIn != null
                SettingsPage.STORAGE -> storage != null
                SettingsPage.INTEGRATIONS -> signIn?.spotify != null || scrobbling != null
                else -> true
            }
        }
    var chosen by rememberSaveable { mutableStateOf(SettingsPage.APPEARANCE.name) }
    val shell = LocalShellState.current
    val wanted = shell?.wantedSettingsPage
    if (shell != null && wanted != null) {
        LaunchedEffect(wanted) {
            chosen = wanted.name
            shell.wantedSettingsPage = null
        }
    }
    val page = pages.firstOrNull { it.name == (wanted?.name ?: chosen) } ?: pages.first()

    Row(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Column(
            Modifier.width(180.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (entry in pages) {
                PageName(stringResource(entry.title), entry == page, entry.testTag) { chosen = entry.name }
            }
        }
        // Each part keeps its own scroll position and starts at its top.
        key(page) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .testTag("settings-list")
                    .padding(horizontal = 24.dp),
            ) {
                Column(Modifier.widthIn(max = 640.dp).padding(bottom = 24.dp)) {
                    when (page) {
                        SettingsPage.APPEARANCE -> AppearanceSettings(settings)
                        SettingsPage.CONTENT -> ContentSettings(settings)
                        SettingsPage.PLAYER -> PlayerSettings(settings)
                        SettingsPage.LYRICS -> LyricsSettings(settings)
                        SettingsPage.NETWORK -> NetworkSettings(settings)
                        SettingsPage.ACCOUNTS ->
                            if (youTube != null && signIn != null) {
                                AccountSettings(youTube, signIn, sync)
                                TokenSettings(settings) { signIn.browserInstalled }
                            }
                        SettingsPage.STORAGE -> if (storage != null) StorageSettings(settings, storage)
                        SettingsPage.INTEGRATIONS -> {
                            val youTubeSignedIn =
                                youTube?.accountState?.collectAsState()?.value is AccountState.SignedIn
                            signIn?.spotify?.let { SpotifySettings(it, signIn, playlistCopy, youTubeSignedIn) }
                            if (scrobbling != null) ScrobbleSettings(scrobbling, settings)
                        }
                        SettingsPage.ABOUT -> AboutSettings(settings = settings, updates = updates)
                    }
                }
            }
        }
    }
    // Outside the parts, so that leaving the page that asked does not hide the question.
    if (signIn != null) SignInDialogs(signIn)
}

@Composable
private fun PageName(
    name: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    Text(
        name,
        style = MaterialTheme.typography.bodyMedium,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (selected) MaterialTheme.colorScheme.primary.softened() else Color.Transparent)
                .hoverHighlight()
                .pointerHoverIcon(PointerIcon.Hand)
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .testTag(testTag)
                .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}
