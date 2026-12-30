/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The messages between the window (Rust) and the brain (Kotlin), plan section 4.5.
// The other half is desktop/rust/crates/yd-bridge/src/messages.rs.
package app.yumadesktop.brain

import app.yumadesktop.player.SavedQueue
import app.yumadesktop.player.Track
import app.yumadesktop.player.TrackArtist
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Every field is written, also those at their default, so that Rust can insist on them. */
internal val wireJson = Json { encodeDefaults = true }

/** Writes [value] as one message to the window. */
internal fun <T> ((ByteArray) -> Unit).send(
    serializer: KSerializer<T>,
    value: T,
) = invoke(wireJson.encodeToString(serializer, value).encodeToByteArray())

// From the window to the brain.

/** What "start" is given. */
@Serializable
data class StartOptions(
    val data: String,
    val libmpv: String = "",
    val version: String,
    /** The window's handle, for the media keys; 0 = no window. */
    val window: Long = 0,
    val silent: Boolean = false,
    val dev: Boolean = false,
    /** WebView2 is on this PC: sign-in can use a browser window, and tokens can be made. */
    val webview2: Boolean = false,
)

/** `{"do":"…"}`: something to do. The result shows up as a changed topic. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("do")
sealed interface Command {
    @Serializable
    @SerialName("stop")
    data object Stop : Command

    /** The window has drawn its first frame. */
    @Serializable
    @SerialName("shown")
    data object Shown : Command

    /** The answer to a "need" with the same [req]. */
    @Serializable
    @SerialName("reply")
    data class Reply(
        val req: Int,
        val v: JsonElement,
    ) : Command

    /** Saves one setting; `value` null removes it. Refused for names the brain does not know. */
    @Serializable
    @SerialName("set")
    data class Set(
        val key: String,
        val value: JsonElement,
    ) : Command

    /** Saves several settings in one step, or none of them when one is refused. */
    @Serializable
    @SerialName("set_all")
    data class SetAll(
        val values: Map<String, JsonElement>,
    ) : Command

    /** The colour the window read from the cover playing, `#AARRGGBB`; null when there is none. */
    @Serializable
    @SerialName("seed")
    data class Seed(
        val color: String?,
    ) : Command

    /** Windows changed its light or dark setting: look again. */
    @Serializable
    @SerialName("system_theme")
    data object SystemTheme : Command

    /** The PC woke from sleep. */
    @Serializable
    @SerialName("resumed")
    data object Resumed : Command

    /** The button of notice [n] was pressed. */
    @Serializable
    @SerialName("notice_action")
    data class NoticeAction(
        val n: Int,
    ) : Command

    /** The text of the "echo" topic. */
    @Serializable
    @SerialName("echo")
    data class Echo(
        val text: String,
    ) : Command

    // The "test_…" commands are for checks: a brain that was not started with "dev" refuses them.

    /** [threads] threads send [count] "storm" messages each, as fast as they can. */
    @Serializable
    @SerialName("test_storm")
    data class TestStorm(
        val threads: Int,
        val count: Int,
    ) : Command

    /** Fails with an exception. */
    @Serializable
    @SerialName("test_fail")
    data object TestFail : Command

    /** Makes Java clean up, [times] times, then sends one "storm" whose n is [times]. */
    @Serializable
    @SerialName("test_gc")
    data class TestGc(
        val times: Int,
    ) : Command

    /** Shows the "song skipped" notice for [title]. */
    @Serializable
    @SerialName("test_notice")
    data class TestNotice(
        val title: String,
    ) : Command

    /** Sends a "need"; the text of the reply becomes the "echo" topic. */
    @Serializable
    @SerialName("test_need")
    data class TestNeed(
        val text: String,
    ) : Command

    /** Makes one token and plays one song found for [query] with it, silently, once. */
    @Serializable
    @SerialName("test_po_token")
    data class TestPoToken(
        val query: String,
    ) : Command
}

/** `{"watch":"…","sub":7}`: tell me now and whenever this changes. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("watch")
sealed interface Watch {
    val sub: Int

    @Serializable
    @SerialName("echo")
    data class Echo(
        override val sub: Int,
    ) : Watch

    /** For checks: counts from 1 to [count], one number every [everyMs]. */
    @Serializable
    @SerialName("clock")
    data class Clock(
        override val sub: Int,
        val everyMs: Int,
        val count: Int,
    ) : Watch

    @Serializable
    @SerialName("settings")
    data class Settings(
        override val sub: Int,
    ) : Watch

    @Serializable
    @SerialName("theme")
    data class Theme(
        override val sub: Int,
    ) : Watch

    /** One value per notice, from the moment of watching on. */
    @Serializable
    @SerialName("notices")
    data class Notices(
        override val sub: Int,
    ) : Watch
}

/** `{"unwatch":7}` */
@Serializable
data class Unwatch(
    val unwatch: Int,
)

/** `{"ask":"…","req":12}`: one question, one answer. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("ask")
sealed interface Ask {
    val req: Int

    @Serializable
    @SerialName("echo")
    data class Echo(
        override val req: Int,
        val text: String,
    ) : Ask

    /** For checks: the answer is an error. */
    @Serializable
    @SerialName("test_fail")
    data class TestFail(
        override val req: Int,
    ) : Ask
}

// From the brain to the window.

/** The whole new value of a watched topic. */
@Serializable
data class TopicEvent(
    val sub: Int,
    val v: JsonElement,
)

@Serializable
data class AnswerEvent(
    val re: Int,
    val v: JsonElement,
)

@Serializable
data class AnswerErrorEvent(
    val re: Int,
    val error: String,
)

/** Something only the window can do. It answers with [Command.Reply]. */
@Serializable
data class NeedEvent(
    val need: String,
    val req: Int,
    val v: JsonElement,
)

@Serializable
data class Storm(
    val thread: Int,
    val n: Int,
)

/** For checks, see [Command.TestStorm]. */
@Serializable
data class StormEvent(
    val storm: Storm,
)

// The values of the simple topics.

@Serializable
data class EchoValue(
    val text: String,
)

@Serializable
data class ClockValue(
    val n: Int,
)

@Serializable
data class SettingsValue(
    /** Every setting by the name it is saved under, with the default where nothing is saved. */
    val values: JsonObject,
    /** For settings that never leave the brain: only whether something is saved. */
    val secretsSet: Map<String, Boolean>,
    val language: LanguageValue,
)

/** The language of the app's texts, as the setting "appLanguage" comes out on this PC. */
@Serializable
data class LanguageValue(
    /** The saved choice (Android's codes, or "SYSTEM_DEFAULT"). */
    val choice: String,
    /** The language tag to use, such as "ms-MY". */
    val tag: String,
    val rtl: Boolean,
)

@Serializable
data class ThemeValue(
    val dark: Boolean,
    /** `#AARRGGBB` under the names of ColorScheme's and YumaColorScheme's properties. */
    val colors: Map<String, String>,
    /** The same names for the full-screen player, which is always dark. */
    val player: Map<String, String>,
)

@Serializable
data class NoticeValue(
    /** Counts up; "notice_action" names it. */
    val n: Int,
    /** The name of the text in the app's texts. */
    val code: String,
    val args: List<String>,
    /** "undo" or null. */
    val action: String?,
)

@Serializable
data class ReadyValue(
    val needsSetup: Boolean,
    val clock24: Boolean,
    val settings: SettingsValue,
    val theme: ThemeValue,
    val queue: SavedQueue,
)

@Serializable
data class ReadyEvent(
    val ready: ReadyValue,
)

@Serializable
data class StoppedEvent(
    val stopped: Boolean = true,
)

@Serializable
data class Failure(
    /** REAL_DATA_FOLDER, BAD_OPTIONS or START. */
    val code: String,
)

@Serializable
data class FailedEvent(
    val failed: Failure,
)

// The shapes that songs and things to open travel in, for every page.

/*
 * A song is the player's own [Track] (player/Track.kt), in both directions: the window sends it
 * back unchanged in commands such as "like".
 */

@Serializable
enum class CardKind {
    @SerialName("song")
    SONG,

    @SerialName("album")
    ALBUM,

    @SerialName("artist")
    ARTIST,

    @SerialName("playlist")
    PLAYLIST,
}

/** One part of the line under a title. The window joins the parts with " • ". */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("type")
sealed interface LinePart {
    /** Text as it is: a name, a year, what YouTube wrote. */
    @Serializable
    @SerialName("text")
    data class Text(
        val text: String,
    ) : LinePart

    /** A word or sentence of the app: the window looks [key] up in its texts. */
    @Serializable
    @SerialName("word")
    data class Word(
        val key: String,
        val args: List<String> = emptyList(),
    ) : LinePart

    /** A length, written as minutes and seconds. */
    @Serializable
    @SerialName("duration")
    data class Duration(
        val seconds: Int,
    ) : LinePart
}

@Serializable
enum class CardPage {
    @SerialName("album")
    ALBUM,

    @SerialName("artist")
    ARTIST,

    @SerialName("online_playlist")
    ONLINE_PLAYLIST,

    @SerialName("library_album")
    LIBRARY_ALBUM,

    @SerialName("library_artist")
    LIBRARY_ARTIST,

    @SerialName("playlist")
    PLAYLIST,
}

/** What a click on a card does. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("type")
sealed interface Click {
    /** Plays the songs of the same row, starting with this one. */
    @Serializable
    @SerialName("play")
    data class Play(
        val track: Track,
    ) : Click

    /** Opens a page, headed by the card's title until it has loaded. */
    @Serializable
    @SerialName("open")
    data class Open(
        val page: CardPage,
        val id: String,
    ) : Click
}

/** A song, album, artist or playlist as a card. */
@Serializable
data class Card(
    val id: String,
    val kind: CardKind,
    val title: String,
    val line: List<LinePart>,
    val picture: String?,
    val explicit: Boolean,
    val liked: Boolean,
    val saved: Boolean = false,
    val downloaded: Boolean,
    val click: Click,
    /** An album's artists, for its menu. */
    val artists: List<TrackArtist> = emptyList(),
    /** The account's own online playlist: it is in the library already. A library album without
     *  an entry of its own: there is nothing to save. */
    val editable: Boolean = false,
    /** Its page on YouTube Music, where the id alone does not say it. */
    val link: String? = null,
)
