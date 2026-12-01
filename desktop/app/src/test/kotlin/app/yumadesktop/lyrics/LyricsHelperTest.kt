/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 *
 * The order test is ported from
 * app/src/test/kotlin/moe/rukamori/archivetune/lyrics/LyricsHelperOrderTest.kt @ 525b6cf
 */
package app.yumadesktop.lyrics

import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.data.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import app.yumadesktop.settings.EnableKugouKey
import app.yumadesktop.settings.EnableLrcLibKey
import app.yumadesktop.settings.LyricsProviderOrderKey
import app.yumadesktop.settings.PreferredLyricsProvider
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.deserializeLyricsProviderOrder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class FakeLyricsProvider(
    override val name: String,
    private val answer: String?,
    private val after: Long = 0,
    override val enabledKey: Preferences.Key<Boolean>? = null,
) : LyricsProvider {
    val asked = AtomicInteger()

    override suspend fun getLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
    ): Result<String> {
        asked.incrementAndGet()
        delay(after)
        return answer?.let { Result.success(it) } ?: Result.failure(IllegalStateException("nothing"))
    }
}

class LyricsHelperTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val settings by lazy { SettingsStore(File(folder.root, "settings.preferences_pb")) }
    private val song = LyricsSong("abc", "A song", "Somebody", null, 200)

    private val plain = "Just words\nwithout times"
    private val lines = "[00:01.00] line one\n[00:02.00] line two"
    private val words = "[00:01.00]<00:01.00>one <00:01.50>two"

    @Test
    fun providersAreAskedInTheSavedOrder() =
        runBlocking {
            settings.set(
                LyricsProviderOrderKey,
                listOf(PreferredLyricsProvider.KUGOU, PreferredLyricsProvider.SIMPMUSIC, PreferredLyricsProvider.LRCLIB)
                    .joinToString(",") { it.name },
            )
            val ordered = LyricsHelper(settings).orderedProviders()
            assertEquals(listOf(KuGouLyricsProvider, SimpMusicLyricsProvider, LrcLibLyricsProvider), ordered.take(3))
            assertEquals(AllLyricsProviders.size, ordered.size)
            assertEquals(AllLyricsProviders.toSet(), ordered.toSet())
        }

    @Test
    fun switchedOffProvidersAreLeftOut() =
        runBlocking {
            settings.set(EnableKugouKey, false)
            settings.set(EnableLrcLibKey, false)
            val ordered = LyricsHelper(settings).orderedProviders()
            assertEquals(AllLyricsProviders - setOf(KuGouLyricsProvider, LrcLibLyricsProvider), ordered.toSet().toList())
        }

    @Test
    fun aDamagedOrderStillHoldsEveryProvider() {
        val read = deserializeLyricsProviderOrder("KUGOU,nonsense,KUGOU")
        assertEquals(PreferredLyricsProvider.KUGOU, read.first())
        assertEquals(PreferredLyricsProvider.entries.toSet(), read.toSet())
        assertEquals(PreferredLyricsProvider.entries.size, read.size)
    }

    @Test
    fun wordSyncedBeatsLineSyncedBeatsPlain() =
        runBlocking {
            val helper =
                LyricsHelper(
                    settings,
                    listOf(
                        FakeLyricsProvider("plain", plain),
                        FakeLyricsProvider("lines", lines, after = 50),
                        FakeLyricsProvider("words", words, after = 100),
                    ),
                )
            assertEquals(words, helper.getLyrics(song))
        }

    @Test
    fun amongEqualsTheFirstProviderWins() =
        runBlocking {
            val second = "[00:01.00] the other\n[00:02.00] one"
            val helper =
                LyricsHelper(
                    settings,
                    listOf(FakeLyricsProvider("first", lines, after = 200), FakeLyricsProvider("second", second)),
                )
            assertEquals(lines, helper.getLyrics(song))
        }

    @Test
    fun nothingFoundSaysSoAndIsAskedAgainNextTime() =
        runBlocking {
            val empty = FakeLyricsProvider("none", null)
            val blank = FakeLyricsProvider("blank", "   ")
            val helper = LyricsHelper(settings, listOf(empty, blank))
            assertEquals(LYRICS_NOT_FOUND, helper.getLyrics(song))
            assertEquals(LYRICS_NOT_FOUND, helper.getLyrics(song))
            assertEquals(2, empty.asked.get())
        }

    @Test
    fun twoAskingAtOnceShareOneRequestAndTheAnswerIsKept() =
        runBlocking {
            val slow = FakeLyricsProvider("slow", lines, after = 200)
            val helper = LyricsHelper(settings, listOf(slow))
            val answers = List(3) { async { helper.getLyrics(song) } }.awaitAll()
            assertEquals(listOf(lines, lines, lines), answers)
            assertEquals(lines, helper.getLyrics(song))
            assertEquals(1, slow.asked.get())
            assertEquals(lines, helper.getLyrics(song, forceRefresh = true))
            assertEquals(2, slow.asked.get())
        }

    @Test
    fun everyAnswerIsListed() =
        runBlocking {
            val helper =
                LyricsHelper(settings, listOf(FakeLyricsProvider("a", lines), FakeLyricsProvider("b", plain), FakeLyricsProvider("c", null)))
            val seen = java.util.concurrent.CopyOnWriteArrayList<LyricsResult>()
            helper.getAllLyrics(song) { seen += it }
            assertEquals(setOf("a", "b"), seen.map { it.providerName }.toSet())
        }
}
