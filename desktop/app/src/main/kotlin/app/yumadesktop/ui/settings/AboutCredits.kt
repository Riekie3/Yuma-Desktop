/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * The people and projects are ported from app/src/main/kotlin/moe/rukamori/archivetune/about/AboutData.kt
 * @ 525b6cf and the "Acknowledgments" of upstream's README.
 */
package app.yumadesktop.ui.settings

import app.yumadesktop.platform.Log
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_credit_archivetune
import app.yumadesktop.resources.desktop_credit_innertune
import app.yumadesktop.resources.desktop_credit_meld
import app.yumadesktop.resources.desktop_credit_metrolist
import app.yumadesktop.resources.desktop_credit_mochy
import app.yumadesktop.resources.desktop_credit_pixelplayer
import app.yumadesktop.resources.desktop_credit_simpmusic
import app.yumadesktop.resources.desktop_credit_yumaplayer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.StringResource

const val SOURCE_URL = "https://github.com/Riekie3/Yuma-Desktop"
const val CONTRIBUTORS_URL = "https://github.com/MuwMx/YumaPlayer/graphs/contributors"
const val TRANSLATORS_URL = "https://hosted.weblate.org/engage/yumaplayer/"

/** A project this app is built on or learned from. */
internal data class Credit(
    val name: String,
    val by: String,
    val what: StringResource,
    val url: String,
)

internal val Credits =
    listOf(
        Credit("YumaPlayer", "MuwMix", Res.string.desktop_credit_yumaplayer, "https://github.com/MuwMx/YumaPlayer"),
        Credit("ArchiveTune", "Rukamori", Res.string.desktop_credit_archivetune, "https://github.com/rukamori/ArchiveTune"),
        Credit("Metrolist", "MO AGAMY", Res.string.desktop_credit_metrolist, "https://github.com/MetrolistGroup/Metrolist"),
        Credit("SimpMusic", "maxrave-dev", Res.string.desktop_credit_simpmusic, "https://github.com/maxrave-dev/SimpMusic"),
        Credit("InnerTune", "Zion Huang", Res.string.desktop_credit_innertune, "https://github.com/z-huang/InnerTune"),
        Credit("Meld", "Francesco Grazioso", Res.string.desktop_credit_meld, "https://github.com/FrancescoGrazioso/Meld"),
        Credit("Mochy Music", "realidkroo", Res.string.desktop_credit_mochy, "https://github.com/realidkroo/Mochy-Music"),
        Credit("PixelPlayer", "theovilardo", Res.string.desktop_credit_pixelplayer, "https://github.com/PixelPlayerHQ/PixelPlayer"),
    )

/** A person shown by name, with their GitHub page. */
internal data class Person(
    val name: String,
    val url: String,
)

/** YumaPlayer's developer and team, as its About screen lists them. */
internal val YumaTeam =
    listOf(
        Person("MuwMix", "https://github.com/MuwMx"),
        Person("Miko", "https://github.com/mikooochi"),
        Person("Shino", "https://github.com/shinonatsukii"),
        Person("WTTexe", "https://github.com/Windowstechtips"),
        Person("Yuki/Reze", "https://github.com/4nx3b"),
    )

/** A third-party part shipped with (or downloaded by) the app, and its licence. */
internal val OpenSourceParts =
    listOf(
        "mpv and FFmpeg (libmpv), the audio player" to "GPL",
        "Eclipse Temurin Java runtime" to "GPL-2.0 with Classpath Exception",
        "NewPipe Extractor" to "GPL-3.0",
        "Rhino" to "MPL-2.0",
        "Kotlin, Compose Multiplatform, Ktor, OkHttp" to "Apache-2.0",
        "Room, DataStore, Coil, Haze, Koin" to "Apache-2.0",
        "KCEF, Reorderable, KMPalette, Apache Commons" to "Apache-2.0",
        "JNA" to "Apache-2.0 or LGPL-2.1",
        "MaterialKolor, jsoup, SLF4J" to "MIT",
        "Protocol Buffers, RE2/J" to "BSD-3-Clause",
        "SQLite" to "Public domain",
        "Poppins font" to "SIL Open Font License 1.1",
        "Material Icons" to "Apache-2.0",
        "Chromium in the JetBrains Runtime, downloaded for sign-in" to "BSD and others",
    )

@Serializable
private data class ContributorEntry(
    val login: String,
    @SerialName("html_url") val url: String,
)

/** The files about the app that the build packs into it (see `processResources`). */
internal object AboutFiles {
    private fun read(name: String): String? =
        AboutFiles::class.java.getResourceAsStream("/about/$name")?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: null.also { Log.w("about", "$name is not in the app") }

    /** The full text of the GNU General Public License; null if it is missing. */
    fun licence(): String? = read("LICENSE.txt")

    /** Everyone upstream's repository lists as a contributor, without the bots. */
    fun contributors(): List<Person> =
        read("contributors.json")
            ?.let { text ->
                runCatching { Json { ignoreUnknownKeys = true }.decodeFromString<List<ContributorEntry>>(text) }
                    .onFailure { Log.w("about", "The contributor list cannot be read", it) }
                    .getOrNull()
            }.orEmpty()
            .filterNot { it.login.endsWith("[bot]") }
            .filter { it.url.startsWith("https://github.com/") }
            .map { Person(it.login, it.url) }
}
