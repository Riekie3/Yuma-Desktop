/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.brain.topics.allSettings
import app.yumadesktop.settings.DefaultQueueLyricsPreloadCount
import app.yumadesktop.network.DEFAULT_DNS_PROVIDER
import app.yumadesktop.player.AudioOptions
import app.yumadesktop.scrobble.DefaultScrobbleDelayPercent
import app.yumadesktop.scrobble.DefaultScrobbleDelaySeconds
import app.yumadesktop.scrobble.DefaultScrobbleMinSongSeconds
import app.yumadesktop.sponsorblock.DEFAULT_SPONSOR_BLOCK_API_URL
import app.yumadesktop.sponsorblock.SponsorBlockSettings
import app.yumadesktop.ui.yds.YdsDimens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The app has no one list of defaults: each place that reads a setting says what it takes when
 * nothing is saved. This reads those places from the source and holds them against the table of
 * the "settings" topic.
 */
class SettingsDefaultsTest {
    private val notADefault = setOf("return", "null", "default")

    private val root = File(System.getProperty("yuma.appSources"), "kotlin")
    private val sources = root.walk().filter { it.extension == "kt" }.associate { it.relativeTo(root).invariantSeparatorsPath to it.readText() }
    private val all = sources.values.joinToString("\n")

    /** "val DarkModeKey = stringPreferencesKey("darkMode")": the Kotlin name of each saved name. */
    private val declared =
        Regex("""val (\w+)\s*=\s*\w+PreferencesKey\("(\w+)"\)""").findAll(all).associate { it.groupValues[1] to it.groupValues[2] }

    private val table = allSettings.associate { it.key.name to it.default }

    /** What a default written in the source comes to. */
    private fun meaning(written: String): Any {
        val symbols =
            mapOf<String, Any>(
                "true" to true,
                "false" to false,
                "0L" to 0L,
                "emptySet()" to emptySet<String>(),
                "SYSTEM_DEFAULT" to "SYSTEM_DEFAULT",
                "DefaultSeconds" to 30, // private in history/DatabaseHistory.kt, checked below
                "DefaultQueueLyricsPreloadCount" to DefaultQueueLyricsPreloadCount,
                "DefaultScrobbleDelayPercent" to DefaultScrobbleDelayPercent,
                "DefaultScrobbleDelaySeconds" to DefaultScrobbleDelaySeconds,
                "DefaultScrobbleMinSongSeconds" to DefaultScrobbleMinSongSeconds,
                "DEFAULT_DNS_PROVIDER" to DEFAULT_DNS_PROVIDER,
                "DEFAULT_SPONSOR_BLOCK_API_URL" to DEFAULT_SPONSOR_BLOCK_API_URL,
                "SponsorBlockSettings.Default.enabled" to SponsorBlockSettings.Default.enabled,
                "AudioOptions().normalize" to AudioOptions().normalize,
                "AudioOptions().skipSilence" to AudioOptions().skipSilence,
                "YdsDimens.BlurRadiusDefault" to YdsDimens.BlurRadiusDefault,
                "SponsorBlockSettings.Default.categories.map" to SponsorBlockSettings.Default.categories.map { it.apiValue }.toSet(),
                "usual" to 256, // the picture cache's size in MB, checked below
                "SAME_AS_PLAYING" to "SAME", // checked below
            )
        symbols[written]?.let { return it }
        if (written.startsWith('"')) return written.trim('"')
        written.toIntOrNull()?.let { return it }
        // "LibraryViewType.LIST", "DarkMode.AUTO.name", "Proxy.Type.HTTP.name": the name is saved.
        val name = Regex("""^(?:\w+\.)+([A-Z][A-Z_]*)(?:\.name)?$""").find(written)
        return name?.groupValues?.get(1) ?: error("A default this test does not know: $written")
    }

    private fun comparable(value: Any?): Any? = if (value is Number) value.toDouble() else value

    @Test
    fun everySettingIsInTheTable() {
        assertEquals((declared.values).toSet(), table.keys)
        assertEquals("a setting is listed twice", allSettings.size, table.size)
    }

    @Test
    fun theDefaultsAreTheOnesTheAppTakes() {
        // The last choice is a text in quotes, such as "".
        val value = """(AudioOptions\(\)\.\w+|emptySet\(\)|[\w.]+|"\w*")"""
        // One key is named without the usual ending.
        val key = """(\w+Key|LastFMUseNowPlaying)"""
        // observe(Key, D), savedValue(Key, D), x[Key] ?: D, get(Key) ?: D, savedView(s, Key, D)
        val patterns =
            listOf(
                Regex("""(?:observe|savedValue)\(\s*$key,\s*$value"""),
                Regex("""\[$key\]\s*\?:\s*$value"""),
                Regex("""get\($key\)\s*\?:\s*$value"""),
                Regex("""savedView\(\s*\w+,\s*$key,\s*$value"""),
                // "key = DarkModeKey, default = DarkMode.AUTO.name"
                Regex("""key\s*=\s*$key,\s*default\s*=\s*$value"""),
                Regex("""\w*Switch\w*\(\s*\w+,\s*$key,\s*$value"""),
                Regex("""firstOrNull \{ it\.name == \w+\[$key\] \} \?: $value"""),
            )
        val found = mutableListOf<Pair<String, Any>>()
        for (pattern in patterns) {
            for (match in pattern.findAll(all)) {
                val (name, written) = match.destructured
                // "?: return" reads without any default; "default" is a helper's own parameter.
                if (name in declared && written !in notADefault) found += declared.getValue(name) to meaning(written)
            }
        }
        // savedSort(TypeKey, DescendingKey, D): largest or newest first unless saved otherwise.
        for (match in Regex("""savedSort\(\s*$key,\s*$key,\s*$value""").findAll(all)) {
            val (type, descending, written) = match.destructured
            if (type !in declared) continue
            found += declared.getValue(type) to meaning(written)
            found += declared.getValue(descending) to true
        }
        // "== true" reads nothing saved as off; "== false" and "!= false" as on.
        for (match in Regex("""(?:\[$key\]|get\($key\))\s*(==|!=)\s*(true|false)""").findAll(all)) {
            val (indexed, got, sign, side) = match.destructured
            val name = indexed.ifEmpty { got }
            val default = if (side == "true") false else true
            if (name in declared) found += declared.getValue(name) to default
        }

        val wrong = found.filter { (name, default) -> comparable(table[name]) != comparable(default) }
        assertTrue("table and app differ (name, what the app takes): $wrong", wrong.isEmpty())
        assertTrue("only ${found.size} places found: has the way of reading settings changed?", found.size >= 70)
    }

    /** The defaults that are not written beside their key. */
    @Test
    fun theDefaultsWrittenElsewhere() {
        fun has(
            file: String,
            text: String,
        ) = assertTrue("$file no longer says: $text", text in sources.getValue("app/yumadesktop/$file"))

        has("ui/library/SortControl.kt", "saved[descendingKey] ?: true")
        has("ui/library/LibraryScreen.kt", "?: CollectionFilter.LIBRARY")
        assertEquals("LIBRARY", table["albumFilter"])
        assertEquals("LIBRARY", table["artistFilter"])
        has("lyrics/LyricsHelper.kt", "provider.enabledKey?.let { preferences[it] } ?: true")
        for (name in listOf("enableBetterLyrics", "enableYouLyPlusLyrics", "enableLrclib", "enableKugou", "enableSimpMusicLyrics", "enableUnisonLyrics")) {
            assertEquals(name, true, table[name])
        }
        has("history/DatabaseHistory.kt", "DefaultSeconds = 30")
        has("ui/settings/StorageSettings.kt", "val usual = (IMAGE_DISK_CACHE_BYTES / (1024 * 1024)).toInt()")
        has("ui/images/Images.kt", "IMAGE_DISK_CACHE_BYTES = 256L * 1024 * 1024")
        has("ui/settings/StorageSettings.kt", "private const val SAME_AS_PLAYING = \"SAME\"")
        has("ui/yds/Tokens.kt", "BlurRadiusMin = ${YdsDimens.BlurRadiusMin.toInt()}f")
        has("ui/yds/Tokens.kt", "BlurRadiusMax = ${YdsDimens.BlurRadiusMax.toInt()}f")
        has("ui/yds/Tokens.kt", "BlurRadiusDefault = ${YdsDimens.BlurRadiusDefault.toInt()}f")
        has("ui/settings/NetworkForm.kt", "?: Proxy.Type.HTTP.name")
    }
}
