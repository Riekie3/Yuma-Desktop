/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Lyrics, accounts and services with pretend services: nothing goes to the internet. Every text
// of a lyric is invented.
package app.yumadesktop.brain

import app.yumadesktop.account.AccountStore
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.lyrics.LyricsController
import app.yumadesktop.playlistcopy.InnerTubePlaylists
import app.yumadesktop.playlistcopy.PlaylistCopier
import app.yumadesktop.playlistcopy.PlaylistCopyController
import app.yumadesktop.playlistcopy.PlaylistCopyWriter
import app.yumadesktop.player.Track
import app.yumadesktop.scrobble.ListenBrainzClient
import app.yumadesktop.scrobble.ScrobbleAccountStore
import app.yumadesktop.scrobble.ScrobbleServices
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.spotify.SpotifyPlaylistSummary
import app.yumadesktop.spotify.SpotifyProfileDetails
import app.yumadesktop.spotify.SpotifySession
import app.yumadesktop.spotify.SpotifySong
import app.yumadesktop.spotify.SpotifyToken
import app.yumadesktop.spotify.SpotifyWeb
import app.yumadesktop.sync.FakeYtmApi
import app.yumadesktop.sync.SyncController
import app.yumadesktop.sync.SyncRecordStore
import app.yumadesktop.sync.YtmSync
import app.yumadesktop.update.UpdateApi
import app.yumadesktop.update.UpdateChecker
import app.yumadesktop.youtube.AccountApi
import app.yumadesktop.youtube.YouTubeSession
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.dsl.module
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.AccountInfo
import re.muwmix.yuma.innertube.network.PlaybackAuthState
import java.io.File
import java.net.InetSocketAddress
import java.util.Locale

class ServiceTopicsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.requestBody.readBytes()
                val bytes = """{"code":200,"valid":true,"user_name":"made_up"}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }

    @After
    fun tearDown() {
        server.stop(0)
        YouTube.authState = PlaybackAuthState()
    }

    private val spotifyWeb =
        object : SpotifyWeb {
            override suspend fun token(
                spDc: String,
                spKey: String,
            ) = Result.success(SpotifyToken("token", System.currentTimeMillis() + 3_600_000))

            override suspend fun profile(accessToken: String) = Result.success(SpotifyProfileDetails("Made-up Listener", null))

            override suspend fun playlists(accessToken: String) =
                Result.success(listOf(SpotifyPlaylistSummary("p1", "Road Trip", null, 2, null)))
        }

    private fun pretend() =
        module {
            single {
                LyricsController(
                    get<MusicDatabase>(),
                    fetch = { _, _ -> "[00:01.00]Invented first line\n[00:05.00]Invented second line" },
                    settings = get<SettingsStore>(),
                    translate = { lines, _, _ -> lines.mapIndexed { i, line -> i to "in another tongue: $line" }.toMap() },
                )
            }
            single { UpdateChecker(UpdateApi { listOf("v9.0.0") }, get(), "2.0.0") }
            single { SpotifySession(null, spotifyWeb) }
            single {
                val api =
                    object : AccountApi {
                        override suspend fun dataSyncId() = Result.success("made-up-channel")

                        override suspend fun accountInfo() = Result.success(AccountInfo("Made-up Listener", null, null, null))
                    }
                YouTubeSession(get(), Locale.US, AccountStore(temp.newFolder("accounts")), api) { Result.success("visitor") }
            }
            single {
                val records = SyncRecordStore(File(temp.newFolder("records"), SyncRecordStore.FILE_NAME))
                SyncController(get(), YtmSync(get(), FakeYtmApi(), records), get())
            }
            single {
                ScrobbleServices(
                    ScrobbleAccountStore(temp.newFolder("scrobbling")),
                    ListenBrainzClient(OkHttpClient(), "http://127.0.0.1:${server.address.port}/"),
                )
            }
            single {
                PlaylistCopyController(
                    PlaylistCopier(
                        reader = { listOf(SpotifySong("s1", "Glass Meadow", listOf("Paper Lantern"), durationMs = 100_000)) },
                        resolve = { Track("seed1", it.title, "Paper Lantern") },
                        writer = PlaylistCopyWriter(get(), InnerTubePlaylists(get())),
                    ),
                )
            }
        }

    private val kept = mutableListOf<JsonObject>()

    private fun Harness.message(wanted: (JsonObject) -> Boolean): JsonObject =
        kept.firstOrNull(wanted)?.also { kept.remove(it) } ?: await { wanted(it).also { yes -> if (!yes) kept.add(it) } }

    private fun Harness.value(
        sub: Int,
        wanted: (JsonObject) -> Boolean = { true },
    ): JsonObject = message { it["sub"]?.jsonPrimitive?.int == sub && wanted(it["v"]!!.jsonObject) }["v"]!!.jsonObject

    private fun Harness.answer(req: Int): JsonObject = message { it["re"]?.jsonPrimitive?.int == req }

    private fun JsonObject.text(name: String) = this[name]!!.jsonPrimitive.content

    private fun JsonObject.list(name: String) = this[name]!!.jsonArray

    @Test
    fun everyServiceTopicAnswers() {
        Harness(temp.newFolder("data"), overrides = pretend()).use { harness ->
            harness.start()
            val song = """{"id":"seed1","title":"Glass Meadow","artists":"Paper Lantern","thumbnailUrl":null,""" +
                """"durationSeconds":100,"explicit":false,"artistList":[],"albumId":null,"albumName":null,"isVideo":false}"""

            harness.call("""{"watch":"lyrics","sub":1,"song":$song}""")
            val found = harness.value(1) { it.text("state") == "found" }
            assertEquals("true", found.text("synced"))
            harness.call("""{"do":"translate","on":true}""")
            harness.value(1) { it.text("translating") == "done" }
            harness.call("""{"do":"lyrics_search_again","song":$song}""")

            harness.call("""{"watch":"accounts","sub":2}""")
            harness.value(2) { it.text("state") == "signed_out" }
            harness.call("""{"watch":"signin","sub":3}""")
            harness.call("""{"do":"signin_cookie","service":"youtube","cookie":"nothing useful"}""")
            harness.value(3) { it.text("state") == "failed" }
            harness.call("""{"do":"signin_cancel"}""")
            harness.call("""{"watch":"sync","sub":4}""")
            harness.value(4) { it.text("state") == "idle" }
            harness.call("""{"do":"signin_cookie","service":"youtube","cookie":"SAPISID=made-up; SID=made-up"}""")
            val signedIn = harness.value(2) { it.text("state") == "signed_in" }
            val account = signedIn.text("id")
            harness.value(4) { it.text("state") == "done" }
            harness.call("""{"do":"sync_playlists","id":"$account","ids":["PLmade"]}""")
            harness.value(2) { it.list("accounts").firstOrNull()?.jsonObject?.list("playlists")?.size == 1 }
            harness.call("""{"do":"sync_enabled","id":"$account","enabled":false}""")
            harness.value(2) { it.list("accounts").firstOrNull()?.jsonObject?.text("sync") == "false" }
            harness.call("""{"do":"sync_now"}""")
            harness.call("""{"do":"sync_stop"}""")
            harness.call("""{"do":"switch_account","id":"$account"}""")
            harness.call("""{"do":"sign_out"}""")
            harness.value(2) { it.text("state") == "signed_out" }
            harness.call("""{"do":"remove_account","id":"$account"}""")
            harness.value(2) { it.list("accounts").isEmpty() }

            harness.call("""{"watch":"spotify","sub":5}""")
            harness.value(5) { it.text("state") == "signed_out" }
            harness.call("""{"do":"signin_cookie","service":"spotify","cookie":"sp_dc=${"x".repeat(40)}"}""")
            harness.value(5) { it.text("state") == "signed_in" }
            harness.call("""{"ask":"spotify_playlists","req":6}""")
            assertEquals(1, harness.answer(6)["v"]!!.jsonObject.list("playlists").size)

            harness.call("""{"watch":"playlist_copy","sub":7}""")
            harness.call("""{"do":"copy_start","playlistId":"p1","name":"Road Trip","picture":null,"destination":"local","target":"Road Trip"}""")
            assertEquals("1", harness.value(7) { it.text("state") == "success" }.text("added"))
            harness.call("""{"do":"copy_retry"}""")
            harness.value(7) { it.text("state") == "success" }
            harness.call("""{"do":"copy_dismiss"}""")
            harness.value(7) { it.text("state") == "idle" }
            harness.call("""{"do":"spotify_sign_out"}""")
            harness.value(5) { it.text("state") == "signed_out" }

            harness.call("""{"watch":"scrobble","sub":8}""")
            harness.value(8) { it.text("lastFmKeys") == "false" }
            harness.call("""{"do":"lastfm_keys","key":"made-up-key","secret":"made-up-secret"}""")
            val keys = harness.value(8) { it.text("lastFmKeys") == "true" }
            assertFalse("the key left the brain", "made-up-key" in keys.toString())
            harness.call("""{"ask":"listenbrainz_connect","req":9,"token":"made-up-token"}""")
            assertEquals("made_up", harness.answer(9)["v"]!!.jsonObject.text("name"))
            harness.value(8) { it["listenBrainzUser"]!!.jsonPrimitive.content == "made_up" }
            harness.call("""{"do":"listenbrainz_sign_out"}""")
            harness.call("""{"do":"lastfm_sign_out"}""")
            harness.call("""{"ask":"lastfm_finish","req":10}""")
            assertEquals("FAILED", harness.answer(10).text("error"))

            harness.call("""{"watch":"update","sub":11}""")
            harness.call("""{"ask":"update_check","req":12}""")
            assertEquals("newer", harness.answer(12)["v"]!!.jsonObject.text("result"))
            harness.value(11) { it["available"] is JsonObject }
            harness.call("""{"do":"update_dismiss"}""")
            harness.value(11) { it["available"] !is JsonObject }

            harness.call("""{"ask":"translator_languages","req":13}""")
            assert(harness.answer(13)["v"]!!.jsonObject.list("languages").size > 50)
            harness.call("""{"watch":"storage","sub":14}""")
            harness.value(14) { it.text("freeBytes").toLong() > 0 }
        }
    }
}
