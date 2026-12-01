/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 *
 * The options and their ranges follow app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/
 * settings/integrations/LastFMSettings.kt @ 525b6cf, which uses sliders; chips with the same
 * ranges are used here.
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_lastfm
import app.yumadesktop.resources.desktop_lastfm_bad_key
import app.yumadesktop.resources.desktop_lastfm_connect
import app.yumadesktop.resources.desktop_lastfm_connect_help
import app.yumadesktop.resources.desktop_lastfm_connected
import app.yumadesktop.resources.desktop_lastfm_description
import app.yumadesktop.resources.desktop_lastfm_disconnect
import app.yumadesktop.resources.desktop_lastfm_failed
import app.yumadesktop.resources.desktop_lastfm_finish
import app.yumadesktop.resources.desktop_lastfm_keys_saved
import app.yumadesktop.resources.desktop_lastfm_no_connection
import app.yumadesktop.resources.desktop_lastfm_not_allowed
import app.yumadesktop.resources.desktop_lastfm_save_keys
import app.yumadesktop.resources.desktop_listenbrainz
import app.yumadesktop.resources.desktop_listenbrainz_connect
import app.yumadesktop.resources.desktop_listenbrainz_connected
import app.yumadesktop.resources.desktop_listenbrainz_description
import app.yumadesktop.resources.desktop_listenbrainz_invalid
import app.yumadesktop.resources.desktop_listenbrainz_no_connection
import app.yumadesktop.resources.desktop_listenbrainz_token
import app.yumadesktop.resources.desktop_n_seconds
import app.yumadesktop.resources.enable_scrobbling
import app.yumadesktop.resources.lastfm_api_key_override
import app.yumadesktop.resources.lastfm_now_playing
import app.yumadesktop.resources.lastfm_secret_override
import app.yumadesktop.resources.listenbrainz_scrobbling
import app.yumadesktop.resources.listenbrainz_scrobbling_description
import app.yumadesktop.resources.scrobble_delay_minutes
import app.yumadesktop.resources.scrobble_delay_percent
import app.yumadesktop.resources.scrobble_min_track_duration
import app.yumadesktop.resources.scrobbling
import app.yumadesktop.scrobble.DefaultScrobbleDelayPercent
import app.yumadesktop.scrobble.DefaultScrobbleDelaySeconds
import app.yumadesktop.scrobble.DefaultScrobbleMinSongSeconds
import app.yumadesktop.scrobble.LastFmProblem
import app.yumadesktop.scrobble.LastFmSignIn
import app.yumadesktop.scrobble.ListenBrainzException
import app.yumadesktop.scrobble.ScrobbleServices
import app.yumadesktop.settings.EnableLastFMScrobblingKey
import app.yumadesktop.settings.LastFMUseNowPlaying
import app.yumadesktop.settings.ListenBrainzEnabledKey
import app.yumadesktop.settings.ScrobbleDelayPercentKey
import app.yumadesktop.settings.ScrobbleDelaySecondsKey
import app.yumadesktop.settings.ScrobbleMinSongDurationKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

/** What the Last.fm part of Settings tells after something was tried. */
internal enum class LastFmNote {
    KEYS_SAVED,
    BAD_KEY,
    NOT_ALLOWED,
    NO_CONNECTION,
    FAILED,
}

/** The note for an error from Last.fm ([LastFmProblem] carries Last.fm's own error number). */
internal fun lastFmNoteFor(error: Throwable): LastFmNote =
    when ((error as? LastFmProblem)?.code) {
        null -> LastFmNote.NO_CONNECTION
        14 -> LastFmNote.NOT_ALLOWED // "This token has not been authorized"
        4, 10, 26 -> LastFmNote.BAD_KEY // authentication failed, invalid API key, API key suspended
        else -> LastFmNote.FAILED
    }

/** Last.fm, ListenBrainz and the rules for when a song counts (tasks 7.1 and 7.2). */
@Composable
internal fun ScrobbleSettings(
    services: ScrobbleServices,
    settings: SettingsStore,
) {
    LaunchedEffect(services) { runCatching { services.load() } }
    LastFmSettings(services, settings)
    ListenBrainzSettings(services, settings)
    ScrobbleRules(settings)
}

@Composable
private fun LastFmSettings(
    services: ScrobbleServices,
    settings: SettingsStore,
) {
    val accounts by services.accounts.collectAsState()
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current
    var key by remember(accounts.lastFmKey) { mutableStateOf(accounts.lastFmKey) }
    var secret by remember(accounts.lastFmSecret) { mutableStateOf(accounts.lastFmSecret) }
    var signIn by remember { mutableStateOf<LastFmSignIn?>(null) }
    var note by remember { mutableStateOf<LastFmNote?>(null) }
    var busy by remember { mutableStateOf(false) }

    SettingsSection(stringResource(Res.string.desktop_lastfm))
    Hint(stringResource(Res.string.desktop_lastfm_description))
    if (accounts.lastFmConnected) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(Res.string.desktop_lastfm_connected, accounts.lastFmUser),
                Modifier.weight(1f).testTag("lastfm-connected"),
            )
            OutlinedButton(
                onClick = { scope.launch { services.lastFmSignOut() } },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("lastfm-disconnect"),
            ) { Text(stringResource(Res.string.desktop_lastfm_disconnect)) }
        }
        val scrobbling = settings.savedValue(EnableLastFMScrobblingKey, false)
        SwitchSetting(
            settings,
            EnableLastFMScrobblingKey,
            false,
            stringResource(Res.string.enable_scrobbling),
            null,
            "setting-lastfm-scrobbling",
        )
        val nowPlaying = settings.savedValue(LastFMUseNowPlaying, false)
        ToggleRow(
            checked = nowPlaying ?: false,
            title = stringResource(Res.string.lastfm_now_playing),
            description = null,
            testTag = "setting-lastfm-now-playing",
            enabled = nowPlaying != null && scrobbling == true,
        ) { scope.launch { settings.set(LastFMUseNowPlaying, it) } }
    } else {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(key, stringResource(Res.string.lastfm_api_key_override), "lastfm-key", Modifier.fillMaxWidth()) {
                key = it
                signIn = null
            }
            Field(secret, stringResource(Res.string.lastfm_secret_override), "lastfm-secret", Modifier.fillMaxWidth(), secret = true) {
                secret = it
                signIn = null
            }
            val changed = key.trim() != accounts.lastFmKey || secret.trim() != accounts.lastFmSecret
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            services.saveLastFmKeys(key, secret)
                            note = LastFmNote.KEYS_SAVED
                        }
                    },
                    enabled = key.isNotBlank() && secret.isNotBlank() && changed,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("lastfm-save-keys"),
                ) { Text(stringResource(Res.string.desktop_lastfm_save_keys)) }
                Button(
                    onClick = {
                        busy = true
                        note = null
                        scope.launch {
                            services
                                .startLastFmSignIn()
                                .onSuccess {
                                    signIn = it
                                    runCatching { links.openUri(it.url) }
                                }.onFailure { note = lastFmNoteFor(it) }
                            busy = false
                        }
                    },
                    enabled = accounts.lastFmConfigured && !changed && !busy,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("lastfm-connect"),
                ) { Text(stringResource(Res.string.desktop_lastfm_connect)) }
            }
            signIn?.let { waiting ->
                Hint(stringResource(Res.string.desktop_lastfm_connect_help))
                Button(
                    onClick = {
                        busy = true
                        note = null
                        scope.launch {
                            services
                                .finishLastFmSignIn(waiting)
                                .onSuccess {
                                    signIn = null
                                    settings.set(EnableLastFMScrobblingKey, true)
                                }.onFailure { note = lastFmNoteFor(it) }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("lastfm-finish"),
                ) { Text(stringResource(Res.string.desktop_lastfm_finish)) }
            }
            note?.let {
                Text(
                    stringResource(
                        when (it) {
                            LastFmNote.KEYS_SAVED -> Res.string.desktop_lastfm_keys_saved
                            LastFmNote.BAD_KEY -> Res.string.desktop_lastfm_bad_key
                            LastFmNote.NOT_ALLOWED -> Res.string.desktop_lastfm_not_allowed
                            LastFmNote.NO_CONNECTION -> Res.string.desktop_lastfm_no_connection
                            LastFmNote.FAILED -> Res.string.desktop_lastfm_failed
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("lastfm-note-${it.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
private fun ListenBrainzSettings(
    services: ScrobbleServices,
    settings: SettingsStore,
) {
    val accounts by services.accounts.collectAsState()
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<Throwable?>(null) }
    var busy by remember { mutableStateOf(false) }

    SettingsSection(stringResource(Res.string.desktop_listenbrainz))
    Hint(stringResource(Res.string.desktop_listenbrainz_description))
    if (accounts.listenBrainzConnected) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(Res.string.desktop_listenbrainz_connected, accounts.listenBrainzUser),
                Modifier.weight(1f).testTag("listenbrainz-connected"),
            )
            OutlinedButton(
                onClick = { scope.launch { services.listenBrainzSignOut() } },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("listenbrainz-disconnect"),
            ) { Text(stringResource(Res.string.desktop_lastfm_disconnect)) }
        }
        SwitchSetting(
            settings,
            ListenBrainzEnabledKey,
            false,
            stringResource(Res.string.listenbrainz_scrobbling),
            stringResource(Res.string.listenbrainz_scrobbling_description),
            "setting-listenbrainz",
        )
    } else {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(token, stringResource(Res.string.desktop_listenbrainz_token), "listenbrainz-token", Modifier.fillMaxWidth(), secret = true) {
                token = it
                problem = null
            }
            Button(
                onClick = {
                    busy = true
                    problem = null
                    scope.launch {
                        services
                            .connectListenBrainz(token)
                            .onSuccess {
                                token = ""
                                settings.set(ListenBrainzEnabledKey, true)
                            }.onFailure { problem = it }
                        busy = false
                    }
                },
                enabled = token.isNotBlank() && !busy,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("listenbrainz-connect"),
            ) { Text(stringResource(Res.string.desktop_listenbrainz_connect)) }
            problem?.let {
                val invalid = it is ListenBrainzException
                Text(
                    stringResource(if (invalid) Res.string.desktop_listenbrainz_invalid else Res.string.desktop_listenbrainz_no_connection),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag(if (invalid) "listenbrainz-note-invalid" else "listenbrainz-note-offline"),
                )
            }
        }
    }
}

/** When a song counts as listened to: the same for Last.fm and ListenBrainz. */
@Composable
private fun ScrobbleRules(settings: SettingsStore) {
    val scope = rememberCoroutineScope()
    SettingsSection(stringResource(Res.string.scrobbling))

    val percent = settings.savedValue(ScrobbleDelayPercentKey, DefaultScrobbleDelayPercent)
    ChipRow(
        title = stringResource(Res.string.scrobble_delay_percent),
        choices = PERCENTS.map { "$it" to "$it%" },
        selected = percent?.let { saved -> PERCENTS.minByOrNull { abs(it / 100f - saved) }?.toString() },
        testTag = "setting-scrobble-percent",
    ) { chosen -> scope.launch { settings.set(ScrobbleDelayPercentKey, chosen.toInt() / 100f) } }

    val min = settings.savedValue(ScrobbleMinSongDurationKey, DefaultScrobbleMinSongSeconds)
    ChipRow(
        title = stringResource(Res.string.scrobble_min_track_duration),
        choices = MIN_SECONDS.map { "$it" to stringResource(Res.string.desktop_n_seconds, it) },
        selected = min?.toString(),
        testTag = "setting-scrobble-min",
    ) { chosen -> scope.launch { settings.set(ScrobbleMinSongDurationKey, chosen.toInt()) } }

    val delay = settings.savedValue(ScrobbleDelaySecondsKey, DefaultScrobbleDelaySeconds)
    ChipRow(
        title = stringResource(Res.string.scrobble_delay_minutes),
        choices = DELAY_SECONDS.map { "$it" to stringResource(Res.string.desktop_n_seconds, it) },
        selected = delay?.toString(),
        testTag = "setting-scrobble-delay",
    ) { chosen -> scope.launch { settings.set(ScrobbleDelaySecondsKey, chosen.toInt()) } }
}

// The ranges of upstream's sliders: 30 to 95 %, 10 to 60 s, 30 to 360 s.
private val PERCENTS = listOf(30, 40, 50, 60, 70, 80, 90)
private val MIN_SECONDS = listOf(10, 20, 30, 40, 50, 60)
private val DELAY_SECONDS = listOf(30, 60, 120, 180, 240, 300, 360)
