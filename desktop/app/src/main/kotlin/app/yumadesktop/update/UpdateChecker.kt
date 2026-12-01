/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.update

import app.yumadesktop.platform.Log
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.UpdateCheckEnabledKey
import app.yumadesktop.settings.UpdateCheckedAtKey
import app.yumadesktop.settings.UpdateDismissedKey
import app.yumadesktop.settings.UpdateFoundKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Request
import java.io.IOException

/** A release of Yuma Desktop on GitHub. [tag] is its Git tag (for example `v0.4.0`). */
data class ReleaseInfo(
    val tag: String,
) {
    /** The tag without a leading "v". */
    val version: String
        get() = tag.removePrefix("v").removePrefix("V")

    /**
     * The page of the release. Built from the tag, never taken from the answer of GitHub: the
     * only address the app ever opens for an update is on this repository.
     */
    val pageUrl: String
        get() = "$RELEASES_PAGE/tag/$tag"
}

const val UPDATE_REPOSITORY = "Riekie3/Yuma-Desktop"
const val RELEASES_PAGE = "https://github.com/$UPDATE_REPOSITORY/releases"

/** A version number such as `0.4.0` or `1.0.0-rc.1`, as release tags write it. */
class AppVersion private constructor(
    private val numbers: List<Int>,
    private val preRelease: String?,
) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        for (i in 0 until 3) {
            val c = numbers[i].compareTo(other.numbers[i])
            if (c != 0) return c
        }
        // 1.0.0-rc.1 comes before 1.0.0.
        return when {
            preRelease == other.preRelease -> 0
            preRelease == null -> 1
            other.preRelease == null -> -1
            else -> comparePreRelease(preRelease, other.preRelease)
        }
    }

    private fun comparePreRelease(
        a: String,
        b: String,
    ): Int {
        val left = a.split('.')
        val right = b.split('.')
        for (i in 0 until minOf(left.size, right.size)) {
            val x = left[i].toIntOrNull()
            val y = right[i].toIntOrNull()
            val c =
                when {
                    x != null && y != null -> x.compareTo(y)
                    x != null -> -1 // numbers come before words
                    y != null -> 1
                    else -> left[i].compareTo(right[i])
                }
            if (c != 0) return c
        }
        return left.size.compareTo(right.size)
    }

    override fun equals(other: Any?) = other is AppVersion && compareTo(other) == 0

    override fun hashCode() = numbers.hashCode() * 31 + (preRelease?.hashCode() ?: 0)

    companion object {
        private val pattern = Regex("""^[vV]?(\d{1,6})(?:\.(\d{1,6}))?(?:\.(\d{1,6}))?(?:-([0-9A-Za-z.-]{1,40}))?(?:\+[0-9A-Za-z.-]*)?$""")

        /** Null when [text] is not a version. */
        fun parse(text: String): AppVersion? {
            val match = pattern.matchEntire(text.trim()) ?: return null
            val numbers = (1..3).map { match.groupValues[it].toIntOrNull() ?: 0 }
            return AppVersion(numbers, match.groupValues[4].ifEmpty { null })
        }
    }
}

/** Where the list of releases comes from. Throws when it cannot be read. */
fun interface UpdateApi {
    /** The tags of the releases that are published (no drafts), in any order. */
    suspend fun releaseTags(): List<String>
}

/**
 * GitHub's list of releases of the repository. Nothing is sent along but the usual request
 * (no account, no key, nothing about this PC or its user).
 */
class GitHubUpdateApi(
    private val calls: Call.Factory,
    private val url: String = "https://api.github.com/repos/$UPDATE_REPOSITORY/releases?per_page=30",
) : UpdateApi {
    @Serializable
    private class Release(
        val tag_name: String = "",
        val draft: Boolean = false,
    )

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun releaseTags(): List<String> =
        withContext(Dispatchers.IO) {
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "YumaDesktop")
                    .build()
            calls.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val source = response.body.source()
                if (source.request(MAX_BYTES + 1)) throw IOException("Too large")
                json.decodeFromString<List<Release>>(source.readUtf8()).filterNot { it.draft }.map { it.tag_name }
            }
        }

    private companion object {
        const val MAX_BYTES = 2_000_000L
    }
}

/** What [UpdateChecker.checkNow] found. */
sealed interface UpdateCheck {
    data class Newer(
        val release: ReleaseInfo,
    ) : UpdateCheck

    data object UpToDate : UpdateCheck

    data object Failed : UpdateCheck
}

/**
 * Finds out whether a newer release exists (task 7.5): once a day at most when the app starts,
 * or when asked in About. It only tells; it never downloads or installs anything. A release
 * that was dismissed is not shown again, a still newer one is.
 */
class UpdateChecker(
    private val api: UpdateApi,
    private val settings: SettingsStore,
    /** This app's version; null (a test run, not a built app) means nothing is ever checked at start. */
    private val currentVersion: String?,
    private val clock: () -> Long = System::currentTimeMillis,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()
    private val mutableAvailable = MutableStateFlow<ReleaseInfo?>(null)

    /** The newer release to tell about, or null. */
    val available: StateFlow<ReleaseInfo?> = mutableAvailable.asStateFlow()

    /** At start: asks GitHub unless it was asked less than a day ago, or the check is switched off. */
    fun checkOnStart(): Job =
        scope.launch {
            if (currentVersion == null || settings.get(UpdateCheckEnabledKey) == false) return@launch
            mutex.withLock {
                val last = settings.get(UpdateCheckedAtKey)
                if (last != null && clock() - last in 0 until DAY_MS) {
                    publish() // what was found then still counts
                } else {
                    ask()
                }
            }
        }

    /** Asks now, whatever the time of the last check. */
    suspend fun checkNow(): UpdateCheck = mutex.withLock { ask() }

    /** The release shown is not wanted: it is not shown again, a newer one will be. */
    fun dismiss(): Job? {
        val tag = mutableAvailable.value?.tag ?: return null
        mutableAvailable.value = null
        return scope.launch { settings.set(UpdateDismissedKey, tag) }
    }

    /** Holds [mutex]. */
    private suspend fun ask(): UpdateCheck {
        val current = currentVersion?.let(AppVersion::parse) ?: return UpdateCheck.Failed
        val tags =
            try {
                api.releaseTags()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Not recorded as a check, so the next start asks again.
                Log.w("update", "Could not look for updates: ${error.javaClass.simpleName}")
                publish()
                return UpdateCheck.Failed
            }
        val newest = tags.mapNotNull { tag -> AppVersion.parse(tag)?.let { tag to it } }.maxByOrNull { it.second }
        val newer = newest?.takeIf { it.second > current }
        settings.edit {
            it[UpdateCheckedAtKey] = clock()
            if (newer != null) it[UpdateFoundKey] = newer.first else it.remove(UpdateFoundKey)
        }
        publish()
        return if (newer != null) UpdateCheck.Newer(ReleaseInfo(newer.first)) else UpdateCheck.UpToDate
    }

    /** Holds [mutex]. Shows the saved find, if it is newer than this app and not dismissed. */
    private suspend fun publish() {
        val saved = settings.data.first()
        val found = saved[UpdateFoundKey]
        val current = currentVersion?.let(AppVersion::parse)
        val newer = found != null && current != null && AppVersion.parse(found)?.let { it > current } == true
        mutableAvailable.value = if (newer && found != saved[UpdateDismissedKey]) ReleaseInfo(found!!) else null
    }

    override fun close() = scope.cancel()

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
