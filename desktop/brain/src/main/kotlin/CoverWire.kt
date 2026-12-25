/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The messages of pictures (step R1.8). The other half is
// desktop/rust/crates/yd-bridge/src/covers.rs.
package app.yumadesktop.brain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

sealed interface CoverAsk : Ask

sealed interface CoverCommand : Command

/** Answered with a [CoverAnswer], or an error "NO_PICTURE" or "CANCELLED". */
@Serializable
@SerialName("cover")
data class AskCover(override val req: Int, val url: String, val px: Int) : CoverAsk

/** The window no longer needs the answer to this question: its place is given up. */
@Serializable
@SerialName("cover_cancel")
data class CoverCancel(val req: Int) : CoverCommand

@Serializable
@SerialName("clear_pictures")
data object ClearPictures : CoverCommand

@Serializable
data class CoverAnswer(val path: String)
