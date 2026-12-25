/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The messages between the window (Rust) and the brain (Kotlin), plan section 4.5.
// The other half is desktop/rust/crates/yd-bridge/src/messages.rs.
package app.yumadesktop.brain

import app.yumadesktop.player.SavedQueue
import app.yumadesktop.player.Track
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

    /** Sends a "need"; the text of the reply becomes the "echo" topic. */
    @Serializable
    @SerialName("test_need")
    data class TestNeed(
        val text: String,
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
)

@Serializable
data class ReadyValue(
    val needsSetup: Boolean,
    val clock24: Boolean,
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
    val downloaded: Boolean,
    val click: Click,
)
