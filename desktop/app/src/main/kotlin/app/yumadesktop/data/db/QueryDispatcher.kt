/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.coroutines.CoroutineContext

/**
 * Runs the database's queries, and lets a connection and its statements close only between
 * them. Closing SQLite under a running query crashes Java itself (an access violation or a
 * damaged memory heap), and a query of a list on screen can still be running when it stops
 * being collected.
 *
 * The wait is made by [guard], at each close. A connection from Room closes its saved
 * statements before itself, so both have to wait. Waiting around the whole of
 * `RoomDatabase.close()` would never end: Room first waits there for work that runs here.
 */
class QueryDispatcher(
    private val threads: CoroutineDispatcher = Dispatchers.IO,
) : CoroutineDispatcher() {
    private val running = ReentrantReadWriteLock()

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        threads.dispatch(context, Runnable { running.read { block.run() } })
    }

    /** [driver], with connections and statements that close only once running queries have finished. */
    fun guard(driver: SQLiteDriver): SQLiteDriver =
        object : SQLiteDriver by driver {
            override fun open(fileName: String): SQLiteConnection {
                val connection = driver.open(fileName)
                return object : SQLiteConnection by connection {
                    override fun prepare(sql: String): SQLiteStatement {
                        val statement = connection.prepare(sql)
                        return object : SQLiteStatement by statement {
                            override fun close() = whenIdle { statement.close() }
                        }
                    }

                    override fun close() = whenIdle { connection.close() }
                }
            }
        }

    /** Runs [close] once the running queries have finished; after [waitMs] it runs anyway. */
    fun whenIdle(
        waitMs: Long = 5_000,
        close: () -> Unit,
    ) {
        // A query closing its own connection cannot wait for itself.
        val alone = running.readHoldCount == 0 && running.writeLock().tryLock(waitMs, TimeUnit.MILLISECONDS)
        try {
            close()
        } finally {
            if (alone) running.writeLock().unlock()
        }
    }
}
