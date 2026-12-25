/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The messages between the window (Rust) and the brain (Kotlin), plan section 4.5.
// The other half is desktop/rust/crates/yd-bridge/src/messages.rs.
package app.yumadesktop.brain

import app.yumadesktop.player.SavedQueue
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator

/** Every field is written, also those at their default, so that Rust can insist on them. */
internal val wireJson = Json { encodeDefaults = true }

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
}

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
