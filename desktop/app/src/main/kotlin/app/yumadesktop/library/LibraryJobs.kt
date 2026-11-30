/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs the changes a screen asks for (a like, a new playlist) off the UI thread. A change that
 * fails is logged and shown as a message; it never stops the app.
 */
class LibraryJobs(
    private val notices: Notices? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val changes = CoroutineScope(SupervisorJob() + dispatcher)

    /** [what] completes the sentence "Could not …" in the log. */
    fun launch(
        what: String,
        block: suspend () -> Unit,
    ): Job =
        changes.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("library", "Could not $what", error)
                notices?.show(Notice.SaveFailed)
            }
        }

    /** Lets changes that are still being written finish (briefly), then stops everything. */
    override fun close() {
        runBlocking {
            withTimeoutOrNull(CLOSE_WAIT_MS) { changes.coroutineContext.job.children.toList().joinAll() }
        }
        changes.cancel()
        scope.cancel()
    }

    private companion object {
        const val CLOSE_WAIT_MS = 2_000L
    }
}
