/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

class SettingsTopicTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun JsonObject.v() = this["v"]!!.jsonObject

    private fun JsonObject.sub() = this["sub"]?.jsonPrimitive?.int

    private fun JsonObject.value(name: String) = v()["values"]!!.jsonObject[name]!!

    private fun JsonObject.color(name: String) = v()["colors"]!!.jsonObject[name]!!.jsonPrimitive.content

    private fun Harness.set(
        name: String,
        value: String,
    ) = call("""{"do":"set","key":"$name","value":$value}""")

    /** Asks and waits, so that everything sent before has been handled. */
    private fun Harness.settle() {
        call("""{"ask":"echo","req":77,"text":""}""")
        await { "re" in it }
    }

    @Test
    fun setSavesKnownSettingsAndRefusesTheRest() {
        val data = temp.newFolder("set")
        Harness(data).use { harness ->
            val ready = harness.start()
            assertFalse("visitorData" in ready["settings"]!!.jsonObject["values"]!!.jsonObject)
            harness.call("""{"watch":"settings","sub":1}""")
            harness.set("pureBlack", "true")
            harness.await { it.sub() == 1 && it.value("pureBlack").jsonPrimitive.content == "true" }
            harness.set("sponsorBlockCategories", """["sponsor","intro"]""")
            val categories = harness.await { it.sub() == 1 && (it.value("sponsorBlockCategories") as JsonArray).size == 2 }
            assertEquals("""["intro","sponsor"]""", categories.value("sponsorBlockCategories").toString())
            harness.set("proxyPassword", "\"hunter2\"")
            val secret = harness.await { it.sub() == 1 && it.v()["secretsSet"].toString().contains("\"proxyPassword\":true") }
            assertFalse("the password may not leave the brain", "hunter2" in secret.toString())

            harness.set("nonsense", "1")
            harness.set("pureBlack", "\"yes\"")
            harness.set("playerVolume", "\"0.5\"")
            harness.set("proxyPort", "1.5")
            harness.set("visitorData", "\"abc\"")
            harness.set("desktopUpdateFound", "\"9.9.9\"")
            harness.set("pureBlack", "null") // back to the default
            val back = harness.await { it.sub() == 1 && it.value("pureBlack").jsonPrimitive.content == "false" }
            assertEquals("1.0", back.value("playerVolume").jsonPrimitive.content)
            assertEquals(JsonNull, back.value("proxyPort"))
            assertEquals("", back.value("desktopUpdateFound").jsonPrimitive.content)
        }
        val log = File(data, "logs/yuma.log").readText()
        for (name in listOf("nonsense", "pureBlack", "playerVolume", "proxyPort", "visitorData", "desktopUpdateFound")) {
            assertEquals(name, true, "\"set $name\" refused" in log)
        }
        assertFalse("hunter2" in log)
    }

    @Test
    fun theThemeFollowsSettingsTheCoverAndWindows() {
        Harness(temp.newFolder("theme")).use { harness ->
            val ready = harness.start()["theme"]!!.jsonObject
            assertEquals("false", ready["dark"]!!.jsonPrimitive.content)
            harness.call("""{"watch":"theme","sub":2}""")
            val first = harness.await { it.sub() == 2 }

            fun next() = harness.await { it.sub() == 2 }

            harness.systemDark = true
            harness.call("""{"do":"system_theme"}""")
            val dark = next()
            assertEquals("true", dark.v()["dark"]!!.jsonPrimitive.content)

            harness.call("""{"do":"seed","color":"#FF0000FF"}""")
            val blue = next()
            assertNotEquals(dark.color("primary"), blue.color("primary"))

            harness.set("pureBlack", "true")
            assertEquals("#FF000000", next().color("surface"))

            harness.set("dynamicTheme", "false") // the cover's colour no longer counts
            assertEquals(dark.color("primary"), next().color("primary"))

            harness.set("darkMode", "\"OFF\"")
            assertEquals(first.color("surface"), next().color("surface"))
        }
    }

    @Test
    fun noticesArriveAsNamesAndUndoRunsOnce() {
        Harness(temp.newFolder("notices")).use { harness ->
            harness.start()
            harness.call("""{"watch":"notices","sub":3}""")
            harness.call("""{"do":"test_notice","title":"日本 🎵"}""")
            val skipped = harness.await { it.sub() == 3 }.v()
            assertEquals("desktop_song_skipped", skipped["code"]!!.jsonPrimitive.content)
            assertEquals("""["日本 🎵"]""", skipped["args"].toString())
            assertEquals(JsonNull, skipped["action"])

            var undone = 0
            harness.core.app!!.koin.get<Notices>().show(Notice.Disliked { undone++ })
            val disliked = harness.await { it.sub() == 3 }.v()
            assertEquals("undo", disliked["action"]!!.jsonPrimitive.content)
            val n = disliked["n"]!!.jsonPrimitive.int
            harness.call("""{"do":"notice_action","n":$n}""")
            harness.call("""{"do":"notice_action","n":$n}""")
            harness.settle()
            assertEquals(1, undone)
        }
    }

    @Test
    fun theLanguageSetsJavasDefaultAndIsPartOfTheSettings() {
        val data = temp.newFolder("language")
        val before = Locale.getDefault()
        Harness(data).use { harness ->
            harness.start()
            harness.call("""{"watch":"settings","sub":4}""")
            harness.set("appLanguage", "\"ar\"")
            val arabic = harness.await { it.sub() == 4 && it.v()["language"]!!.jsonObject["choice"]!!.jsonPrimitive.content == "ar" }
            assertEquals("""{"choice":"ar","tag":"ar","rtl":true}""", arabic.v()["language"].toString())
            harness.settle()
            assertEquals("ar", Locale.getDefault().toLanguageTag())
        }
        Harness(data).use { harness ->
            val language = harness.start()["settings"]!!.jsonObject["language"]!!.jsonObject
            assertEquals("ar", language["tag"]!!.jsonPrimitive.content)
            assertEquals("ar", Locale.getDefault().toLanguageTag())
        }
        assertEquals(before, Locale.getDefault())
    }

    @Test
    fun appearanceAndContentSettingsRoundTripThroughBrain() {
        val before = Locale.getDefault()
        try {
            Harness(temp.newFolder("r6_1")).use { harness ->
                harness.start()
                harness.call("""{"watch":"settings","sub":10}""")
                val changes =
                    listOf(
                        "appLanguage" to "\"ja\"",
                        "darkMode" to "\"ON\"",
                        "pureBlack" to "true",
                        "dynamicTheme" to "false",
                        "disableBlur" to "true",
                        "blurRadius" to "32.0",
                        "quickPicksDisplayMode" to "\"CARD\"",
                        "disableAnimations" to "true",
                        "contentLanguage" to "\"ja\"",
                        "contentCountry" to "\"MY\"",
                        "hideExplicit" to "true",
                        "hideVideo" to "true",
                    )
                for ((key, value) in changes) {
                    harness.set(key, value)
                }
                val expectedLast =
                    harness.await {
                        it.sub() == 10 &&
                            it.value("hideVideo").jsonPrimitive.content == "true" &&
                            it.value("blurRadius").jsonPrimitive.content == "32.0"
                    }
                for ((key, raw) in changes) {
                    val expected = raw.trim('"')
                    assertEquals(key, expected, expectedLast.value(key).jsonPrimitive.content)
                }
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun playerAndLyricsSettingsRoundTripThroughBrain() {
        Harness(temp.newFolder("r6_2")).use { harness ->
            harness.start()
            harness.call("""{"watch":"settings","sub":11}""")
            val changes =
                listOf(
                    "audioQuality" to "\"HIGH\"",
                    "networkMetered" to "true",
                    "audioNormalization" to "false",
                    "skipSilence" to "true",
                    "desktopCrossfadeSeconds" to "5",
                    "autoLoadMore" to "false",
                    "autoSkipNextOnError" to "false",
                    "persistentQueue" to "false",
                    "sponsorBlockEnabled" to "false",
                    "sponsorBlockApiUrl" to "\"https://sb.example.org\"",
                    "pauseListenHistory" to "true",
                    "historyDuration" to "45",
                    "pauseSearchHistory" to "true",
                    "karaokeStrip" to "false",
                    "enableBetterLyrics" to "false",
                    "enableYouLyPlusLyrics" to "false",
                    "enableLrclib" to "false",
                    "enableKugou" to "false",
                    "enableSimpMusicLyrics" to "false",
                    "enableUnisonLyrics" to "false",
                    "lyricsProviderOrder" to "\"YOULY_PLUS,BETTER_LYRICS,LRCLIB,KUGOU,SIMPMUSIC,UNISON\"",
                    "lyricsRomanizeJapanese" to "false",
                    "lyricsRomanizeKorean" to "false",
                    "lyricsRomanizeChinese" to "false",
                    "lyricsRomanizeHindi" to "false",
                    "lyricsRomanizeOtherLanguages" to "false",
                    "translateLyrics" to "true",
                    "translatorTargetLang" to "\"de\"",
                    "preload_queue_lyrics_enabled" to "false",
                    "queue_lyrics_preload_count" to "7",
                )
            for ((key, value) in changes) {
                harness.set(key, value)
            }
            harness.set("sponsorBlockCategories", """["intro","sponsor"]""")
            val latest =
                harness.await {
                    it.sub() == 11 &&
                        it.value("queue_lyrics_preload_count").jsonPrimitive.content == "7" &&
                        it.value("sponsorBlockCategories").toString() == """["intro","sponsor"]"""
                }
            for ((key, raw) in changes) {
                assertEquals(key, raw.trim('"'), latest.value(key).jsonPrimitive.content)
            }
        }
    }

    @Test
    fun severalSettingsAreSavedInOneStepOrNotAtAll() {
        val data = temp.newFolder("set_all")
        Harness(data).use { harness ->
            harness.start()
            harness.call("""{"watch":"settings","sub":5}""")
            harness.await { it.sub() == 5 }
            harness.call("""{"do":"set_all","values":{"proxyEnabled":true,"proxyHost":"proxy.invalid","proxyPort":8080,"proxyPassword":"top-secret-pw"}}""")
            // The first value that comes after it already has all of it.
            val next = harness.await { it.sub() == 5 && it.value("proxyEnabled").jsonPrimitive.content == "true" }
            assertEquals("proxy.invalid", next.value("proxyHost").jsonPrimitive.content)
            assertEquals("8080", next.value("proxyPort").jsonPrimitive.content)
            assertEquals("true", next.v()["secretsSet"]!!.jsonObject["proxyPassword"]!!.jsonPrimitive.content)

            harness.call("""{"do":"set_all","values":{"proxyHost":"other.invalid","proxyPort":"not a number"}}""")
            harness.set("pureBlack", "true")
            val after = harness.await { it.sub() == 5 && it.value("pureBlack").jsonPrimitive.content == "true" }
            assertEquals("proxy.invalid", after.value("proxyHost").jsonPrimitive.content)
        }
        assertFalse("top-secret-pw" in File(data, "logs/yuma.log").readText())
    }

    @Test
    fun networkAndStorageSettingsRoundTripThroughBrainAndKeepPasswordSecret() {
        val data = temp.newFolder("r6_3")
        Harness(data).use { harness ->
            harness.start()
            harness.call("""{"watch":"settings","sub":12}""")
            val changes =
                listOf(
                    "proxyEnabled" to "true",
                    "proxyType" to "\"SOCKS\"",
                    "proxyHost" to "\"10.0.0.1\"",
                    "proxyPort" to "1080",
                    "proxyUsername" to "\"alice\"",
                    "enableDnsOverHttps" to "true",
                    "dnsOverHttpsProvider" to "\"Quad9\"",
                    "customDnsUrl" to "\"https://dns.example/dns-query\"",
                    "downloadAudioQuality" to "\"HIGH\"",
                    "downloadLikedSongs" to "true",
                    "maxImageCacheSize" to "512",
                )
            for ((key, value) in changes) {
                harness.set(key, value)
            }
            harness.set("proxyPassword", "\"top-secret-pw\"")
            val latest =
                harness.await {
                    it.sub() == 12 &&
                        it.value("maxImageCacheSize").jsonPrimitive.content == "512" &&
                        it.v()["secretsSet"]!!.jsonObject["proxyPassword"]!!.jsonPrimitive.content == "true"
                }
            for ((key, raw) in changes) {
                assertEquals(key, raw.trim('"'), latest.value(key).jsonPrimitive.content)
            }
            assertFalse("password must never be echoed back", "top-secret-pw" in latest.toString())
        }
        assertFalse("password must never appear in log", "top-secret-pw" in File(data, "logs/yuma.log").readText())
    }

    @Test
    fun tokenSettingsRoundTripThroughBrain() {
        Harness(temp.newFolder("r6_4")).use { harness ->
            harness.start()
            harness.call("""{"watch":"settings","sub":13}""")
            harness.set("webClientPoTokenEnabled", "true")
            harness.set("useVisitorData", "true")
            val latest =
                harness.await {
                    it.sub() == 13 &&
                        it.value("webClientPoTokenEnabled").jsonPrimitive.content == "true" &&
                        it.value("useVisitorData").jsonPrimitive.content == "true"
                }
            assertEquals("true", latest.value("webClientPoTokenEnabled").jsonPrimitive.content)
            assertEquals("true", latest.value("useVisitorData").jsonPrimitive.content)
        }
    }

    @Test
    fun scrobbleSettingsRoundTripThroughBrain() {
        Harness(temp.newFolder("r6_5")).use { harness ->
            harness.start()
            harness.call("""{"watch":"settings","sub":14}""")
            val changes =
                listOf(
                    "lastfmScrobblingEnable" to "true",
                    "lastfmUseNowPlaying" to "true",
                    "scrobbleDelayPercent" to "0.7",
                    "scrobbleMinSongDuration" to "20",
                    "scrobbleDelaySeconds" to "120",
                    "listenbrainz_enabled" to "true",
                )
            for ((key, value) in changes) {
                harness.set(key, value)
            }
            val latest =
                harness.await {
                    it.sub() == 14 &&
                        it.value("listenbrainz_enabled").jsonPrimitive.content == "true" &&
                        it.value("scrobbleDelaySeconds").jsonPrimitive.content == "120"
                }
            for ((key, raw) in changes) {
                assertEquals(key, raw.trim('"'), latest.value(key).jsonPrimitive.content)
            }
        }
    }

    @Test
    fun updatesAndOnboardingSettingsRoundTripThroughBrain() {
        Harness(temp.newFolder("r6_6")).use { harness ->
            harness.start()
            harness.call("""{"watch":"settings","sub":15}""")
            harness.set("desktopUpdateCheck", "false")
            harness.set("onboarding_completed", "true")
            val latest =
                harness.await {
                    it.sub() == 15 &&
                        it.value("desktopUpdateCheck").jsonPrimitive.content == "false" &&
                        it.value("onboarding_completed").jsonPrimitive.content == "true"
                }
            assertEquals("false", latest.value("desktopUpdateCheck").jsonPrimitive.content)
            assertEquals("true", latest.value("onboarding_completed").jsonPrimitive.content)
        }
    }
}
