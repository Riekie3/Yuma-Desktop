/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.yumadesktop.data.db.entities.ArtistEntity
import app.yumadesktop.data.db.entities.SongArtistMap
import app.yumadesktop.data.db.entities.SongEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

class MusicDatabaseTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val folder get() = File(temp.root, "db")

    private val added = LocalDateTime.of(2026, 11, 30, 14, 5, 9)

    private val song =
        SongEntity(
            id = "dQw4w9WgXcQ",
            title = "Test song",
            duration = 213,
            liked = true,
            likedYtm = true,
            totalPlayTime = 61_000,
            inLibrary = added,
        )

    /** Upstream's layout file for this version: the desktop database must be the same. */
    private val upstreamSchema: JsonObject by lazy {
        val file = File("../../database/schemas/moe.rukamori.archivetune.db.InternalDatabase/$DATABASE_VERSION.json")
        assertTrue("upstream schema not found at ${file.absolutePath}", file.isFile)
        Json.parseToJsonElement(file.readText()).jsonObject["database"]!!.jsonObject
    }

    private val upstreamHash get() = upstreamSchema["identityHash"]!!.jsonPrimitive.content

    @Test
    fun createsInsertsReadsBackAndKeepsAfterReopening() =
        runBlocking {
            MusicDatabase.open(folder).use { db ->
                assertEquals(1L, db.insert(song))
                db.insert(ArtistEntity(id = "UC1", name = "Test artist"))
                db.insert(SongArtistMap(songId = song.id, artistId = "UC1", position = 0))

                val read = db.getSongById(song.id)!!
                assertEquals(song, read.song)
                assertEquals(listOf("Test artist"), read.artists.map { it.name })
                assertEquals(song, db.song(song.id).first()?.song)
            }
            assertTrue(File(folder, "song.db").isFile)

            MusicDatabase.open(folder).use { db ->
                val read = db.getSongById(song.id)!!
                assertEquals("Test song", read.song.title)
                assertEquals(added, read.song.inLibrary)
                assertTrue(read.song.liked)
            }
        }

    @Test
    fun fileHasUpstreamVersionIdentityAndSettings() =
        runBlocking {
            MusicDatabase.open(folder).use { db ->
                db.insert(song)
                db.checkpoint()
            }
            withFile { connection ->
                assertEquals("39", connection.single("PRAGMA user_version"))
                assertEquals(upstreamHash, connection.single("SELECT identity_hash FROM room_master_table WHERE id = 42"))
                assertEquals("wal", connection.single("PRAGMA journal_mode"))
                // The extra index the app adds on open, as upstream does.
                assertEquals("1", connection.single("SELECT COUNT(*) FROM sqlite_master WHERE name = 'index_playlist_browseId'"))
                assertEquals("Test song", connection.single("SELECT title FROM song"))
            }
        }

    @Test
    fun opensAFileBuiltFromUpstreamLayout() =
        runBlocking {
            // Like a database file copied from the Android app: same layout, Android's own table too.
            folder.mkdirs()
            withFile { connection ->
                connection.execSQL("CREATE TABLE android_metadata (locale TEXT)")
                connection.execSQL("INSERT INTO android_metadata VALUES ('en_US')")
                for (table in upstreamSchema["entities"]!!.jsonArray.map { it.jsonObject }) {
                    val name = table["tableName"]!!.jsonPrimitive.content
                    connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", name))
                    table["indices"]?.jsonArray?.forEach {
                        connection.execSQL(it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", name))
                    }
                }
                for (view in upstreamSchema["views"]!!.jsonArray.map { it.jsonObject }) {
                    val name = view["viewName"]!!.jsonPrimitive.content
                    connection.execSQL(view["createSql"]!!.jsonPrimitive.content.replace("\${VIEW_NAME}", name))
                }
                upstreamSchema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
                connection.execSQL("PRAGMA user_version = $DATABASE_VERSION")
                connection.execSQL(
                    "INSERT INTO song (id, title, duration, explicit, liked, totalPlayTime, inLibrary, isLocal, likedYtm, likedSpotify) " +
                        "VALUES ('abc', 'From Android', 180, 0, 1, 5000, 1764511509000, 0, 1, 0)",
                )
            }

            MusicDatabase.open(folder).use { db ->
                val read = db.getSongById("abc")!!.song
                assertEquals("From Android", read.title)
                assertEquals(LocalDateTime.of(2025, 11, 30, 14, 5, 9), read.inLibrary)
                assertEquals(listOf("abc"), db.likedSongsByRowIdAsc().first().map { it.id })
            }
        }

    @Test
    fun transactionSavesAllOrNothing() =
        runBlocking {
            MusicDatabase.open(folder).use { db ->
                try {
                    db.withTransaction {
                        insert(song)
                        error("stop half-way")
                    }
                    fail("the transaction should have failed")
                } catch (expected: IllegalStateException) {
                    assertEquals("stop half-way", expected.message)
                }
                assertNull(db.getSongById(song.id))

                db.withTransaction {
                    insert(song)
                    insert(ArtistEntity(id = "UC1", name = "Test artist"))
                    insert(SongArtistMap(songId = song.id, artistId = "UC1", position = 0))
                }
                assertEquals(listOf("Test artist"), db.getSongById(song.id)!!.artists.map { it.name })
            }
        }

    private fun withFile(block: (SQLiteConnection) -> Unit) {
        val connection = BundledSQLiteDriver().open(File(folder, MusicDatabase.DB_NAME).absolutePath)
        try {
            block(connection)
        } finally {
            connection.close()
        }
    }

    private fun SQLiteConnection.single(sql: String): String =
        prepare(sql).use { statement ->
            assertTrue("no row for $sql", statement.step())
            statement.getText(0)
        }
}
