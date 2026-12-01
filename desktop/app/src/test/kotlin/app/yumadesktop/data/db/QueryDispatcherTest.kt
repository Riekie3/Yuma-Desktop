/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.data.db

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/** Closing SQLite under a running query crashes Java itself, so closing waits. */
class QueryDispatcherTest {
    @get:Rule
    val temp = TemporaryFolder()

    /** Room closes a connection's saved statements first, then the connection. */
    @Test
    fun statementsAndConnectionsCloseOnlyBetweenQueries() {
        val queries = QueryDispatcher()
        val connection = queries.guard(BundledSQLiteDriver()).open(File(temp.root, "t.db").path)
        val statement = connection.prepare("SELECT 1")
        val events = CopyOnWriteArrayList<String>()
        val inQuery = CountDownLatch(1)
        runBlocking {
            val query =
                launch(queries) {
                    inQuery.countDown()
                    Thread.sleep(300)
                    statement.step() // the statement must still be there
                    events += "query done"
                }
            withContext(Dispatchers.IO) {
                inQuery.await()
                statement.close()
                events += "statement closed"
                connection.close()
                events += "connection closed"
            }
            query.join()
        }
        assertEquals(listOf("query done", "statement closed", "connection closed"), events)
    }
}
