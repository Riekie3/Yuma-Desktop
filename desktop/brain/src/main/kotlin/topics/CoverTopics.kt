/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain.topics

import app.yumadesktop.brain.AnswerErrorEvent
import app.yumadesktop.brain.AnswerEvent
import app.yumadesktop.brain.App
import app.yumadesktop.brain.AskCover
import app.yumadesktop.brain.ClearPictures
import app.yumadesktop.brain.CoverAnswer
import app.yumadesktop.brain.CoverAsk
import app.yumadesktop.brain.CoverCancel
import app.yumadesktop.brain.CoverCommand
import app.yumadesktop.brain.Covers
import app.yumadesktop.brain.send
import app.yumadesktop.brain.wireJson
import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

internal class CoverTopics(
    private val app: App,
    private val out: (ByteArray) -> Unit,
    private val cleared: () -> Unit,
) {
    private val covers get() = app.koin.get<Covers>()
    private val asked = ConcurrentHashMap<Int, Job>()

    /** Called from the loop that reads messages, so a later "cover_cancel" always finds it. */
    fun ask(ask: CoverAsk) {
        when (ask) {
            is AskCover -> {
                val job = app.scope.launch(start = CoroutineStart.LAZY) { answer(ask) }
                asked[ask.req] = job
                // Also runs when the job is cancelled before it has begun.
                job.invokeOnCompletion { error ->
                    asked.remove(ask.req, job)
                    if (error is CancellationException && app.scope.isActive) { // not while stopping
                        out.send(AnswerErrorEvent.serializer(), AnswerErrorEvent(ask.req, "CANCELLED"))
                    }
                }
                job.start()
            }
        }
    }

    private suspend fun answer(ask: AskCover) {
        try {
            val file = covers.cover(ask.url, ask.px)
            if (file == null) {
                out.send(AnswerErrorEvent.serializer(), AnswerErrorEvent(ask.req, "NO_PICTURE"))
            } else {
                val answer = wireJson.encodeToJsonElement(CoverAnswer.serializer(), CoverAnswer(file.absolutePath))
                out.send(AnswerEvent.serializer(), AnswerEvent(ask.req, answer))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("covers", "A picture failed: ${error.javaClass.simpleName}")
            out.send(AnswerErrorEvent.serializer(), AnswerErrorEvent(ask.req, "NO_PICTURE"))
        }
    }

    fun command(command: CoverCommand) {
        when (command) {
            is CoverCancel -> asked[command.req]?.cancel()
            ClearPictures ->
                app.scope.launch(Dispatchers.IO) {
                    covers.clear()
                    cleared()
                }
        }
    }
}
