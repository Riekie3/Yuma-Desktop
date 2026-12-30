/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.brain.topics.settingsValue
import app.yumadesktop.brain.topics.themeValue
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.player.RepeatMode
import app.yumadesktop.player.SavedQueue
import app.yumadesktop.player.Track
import app.yumadesktop.player.TrackArtist
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Writes one full example of every message into desktop/rust/fixtures/wire/. The Rust test
 * `tests/wire.rs` reads them all, so the two halves cannot drift apart unnoticed.
 */
@OptIn(ExperimentalSerializationApi::class)
class WireFixturesTest {
    private val pretty =
        Json {
            encodeDefaults = true
            prettyPrint = true
        }
    private val made = linkedMapOf<String, String>()

    private fun <T> example(
        name: String,
        serializer: KSerializer<T>,
        value: T,
    ) {
        check(made.put("$name.json", pretty.encodeToString(serializer, value) + "\n") == null) { "Two examples named $name" }
    }

    private fun <T> json(
        serializer: KSerializer<T>,
        value: T,
    ): JsonElement = wireJson.encodeToJsonElement(serializer, value)

    private val track =
        Track(
            id = "abc123def45",
            title = "A Made-up Song 🎵",
            artists = "The Invented Band, 架空の歌手",
            thumbnailUrl = "https://example.invalid/cover.jpg",
            durationSeconds = 225,
            explicit = true,
            artistList = listOf(TrackArtist("UCmadeup", "The Invented Band"), TrackArtist(null, "架空の歌手")),
            albumId = "MPREmadeup",
            albumName = "فرضي",
            isVideo = false,
        )

    private val commands =
        listOf(
            Command.Stop,
            Command.Shown,
            Command.Reply(3, json(EchoValue.serializer(), EchoValue("from the window"))),
            Command.Echo("Ünï 日本 🎵 العربية"),
            Command.TestStorm(8, 125),
            Command.TestFail,
            Command.TestGc(50),
            Command.TestNeed("please"),
            Command.TestPoToken("a made-up search"),
            Command.Set("blurRadius", JsonPrimitive(12.5f)),
            Command.SetAll(mapOf("proxyEnabled" to JsonPrimitive(true), "proxyHost" to JsonPrimitive("proxy.invalid"), "proxyPort" to JsonNull)),
            Command.Seed("#FF336699"),
            Command.SystemTheme,
            Command.Resumed,
            Command.NoticeAction(4),
            Command.TestNotice("A Made-up Song"),
        ) + playerCommands(track) + pageCommands

    /** The settings of a new install on an English PC (the language depends on the PC). */
    private val settings = settingsValue(emptyPreferences()).copy(language = LanguageValue("SYSTEM_DEFAULT", "en-US", false))
    private val theme = themeValue(ThemeSettings(), cover = null, systemDark = true)

    private val watches =
        listOf(
            Watch.Echo(1),
            Watch.Clock(2, 20, 10),
            Watch.Settings(3),
            Watch.Theme(4),
            Watch.Notices(5),
        ) + playerWatches + pageWatches

    private val asks =
        listOf(
            Ask.Echo(12, "hello"),
            Ask.TestFail(13),
            AllSongs(14, "album:MPREmadeup"),
            EditOnlinePlaylist(15, "PLmadeup"),
        )

    private fun examples() {
        for (command in commands) example("to-brain/do.${name(Command.serializer(), command)}", Command.serializer(), command)
        for (watch in watches) example("to-brain/watch.${name(Watch.serializer(), watch)}", Watch.serializer(), watch)
        for (ask in asks) example("to-brain/ask.${name(Ask.serializer(), ask)}", Ask.serializer(), ask)
        example("to-brain/unwatch", Unwatch.serializer(), Unwatch(3))
        example("to-brain/start-options", StartOptions.serializer(), StartOptions("C:\\data", "C:\\libmpv", "2.0.0", 0, false, true, true))

        val queue = SavedQueue(listOf(track), 0, false, RepeatMode.ALL, emptyList(), 41_000)
        example(
            "from-brain/ready",
            ReadyEvent.serializer(),
            ReadyEvent(ReadyValue(needsSetup = false, clock24 = true, settings = settings, theme = theme, queue = queue)),
        )
        example("from-brain/stopped", StoppedEvent.serializer(), StoppedEvent())
        example("from-brain/failed", FailedEvent.serializer(), FailedEvent(Failure("REAL_DATA_FOLDER")))
        fun <T> topic(
            name: String,
            sub: Int,
            serializer: KSerializer<T>,
            value: T,
        ) = example("from-brain/topic.$name", TopicEvent.serializer(), TopicEvent(sub, json(serializer, value)))
        topic("echo", 1, EchoValue.serializer(), EchoValue("Ünï 日本 🎵 العربية"))
        topic("clock", 2, ClockValue.serializer(), ClockValue(7))
        topic("settings", 3, SettingsValue.serializer(), settings)
        topic("theme", 4, ThemeValue.serializer(), theme)
        topic("notices", 5, NoticeValue.serializer(), NoticeValue(4, "disliked_track", emptyList(), "undo"))
        for (watch in playerWatches) {
            val name = name(Watch.serializer(), watch)
            topic(name, watch.sub, JsonElement.serializer(), playerTopicValues(track).getValue(name))
        }
        for (watch in pageWatches) {
            val name = name(Watch.serializer(), watch)
            topic(name, watch.sub, JsonElement.serializer(), pageTopicValues(track).getValue(name))
        }
        example("from-brain/answer.all_songs", AnswerEvent.serializer(), AnswerEvent(14, json(PageSongsValue.serializer(), PageSongsValue(listOf(track)))))
        example(
            "from-brain/answer.edit_online_playlist",
            AnswerEvent.serializer(),
            AnswerEvent(15, json(SavedPlaylistValue.serializer(), SavedPlaylistValue("LPmadeup", "Road Trip"))),
        )
        example("from-brain/answer.echo", AnswerEvent.serializer(), AnswerEvent(12, json(EchoValue.serializer(), EchoValue("hello"))))
        example("from-brain/answer.error", AnswerErrorEvent.serializer(), AnswerErrorEvent(13, "UNKNOWN"))
        example("from-brain/need", NeedEvent.serializer(), NeedEvent("echo", 3, json(EchoValue.serializer(), EchoValue("please"))))
        example("from-brain/storm", StormEvent.serializer(), StormEvent(Storm(7, 124)))

        example("shared/track", Track.serializer(), track)
        example(
            "shared/card.song",
            Card.serializer(),
            Card(
                id = track.id,
                kind = CardKind.SONG,
                title = track.title,
                line = listOf(LinePart.Text(track.artists), LinePart.Duration(225)),
                picture = track.thumbnailUrl,
                explicit = true,
                liked = true,
                downloaded = false,
                click = Click.Play(track),
            ),
        )
        example(
            "shared/card.album",
            Card.serializer(),
            Card(
                id = "MPREmadeup",
                kind = CardKind.ALBUM,
                title = "A Made-up Album",
                line = listOf(LinePart.Word("sort_by_album"), LinePart.Word("desktop_song_count", listOf("12")), LinePart.Text("2024")),
                picture = null,
                explicit = false,
                liked = false,
                downloaded = true,
                click = Click.Open(CardPage.ALBUM, "MPREmadeup"),
            ),
        )
    }

    private fun <T> name(
        serializer: KSerializer<T>,
        value: T,
    ): String {
        val written = json(serializer, value).jsonObject
        return written[serializer.descriptor.annotations.filterIsInstance<kotlinx.serialization.json.JsonClassDiscriminator>().single().discriminator]!!
            .jsonPrimitive.content
    }

    /** The names of every class of a sealed interface, as they are written into messages. */
    private fun allNames(serializer: KSerializer<*>): Set<String> = serializer.descriptor.getElementDescriptor(1).elementNames.toSet()

    @Test
    fun everyMessageHasAnExample() {
        val partsCommand = PartExamples.commands.map { name(Command.serializer(), it) }.toSet()
        assertEquals(allNames(Command.serializer()) - partsCommand, commands.map { name(Command.serializer(), it) }.toSet())
        val partsWatch = PartExamples.watches.map { name(Watch.serializer(), it) }.toSet()
        assertEquals(allNames(Watch.serializer()) - partsWatch, watches.map { name(Watch.serializer(), it) }.toSet())
        val partsAsk = PartExamples.asks.map { name(Ask.serializer(), it) }.toSet()
        examples()
        // Each watch has a topic example too.
        for (watch in allNames(Watch.serializer()) - partsWatch) check("from-brain/topic.$watch.json" in made) { "No topic example for $watch" }

        val folder = File(System.getProperty("yuma.wireFixtures"))
        for ((name, text) in made) {
            val file = File(folder, name)
            file.parentFile.mkdirs()
            // Only written when it changes: the Rust test may be reading at the same time.
            if (!file.isFile || file.readText().replace("\r\n", "\n") != text) file.writeText(text)
        }
        folder.walk().filter { it.isFile }.forEach { if (it.relativeTo(folder).invariantSeparatorsPath !in made) it.delete() }
    }
}
