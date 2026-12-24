/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/constants/PreferenceKeys.kt @ 525b6cf
 * (and DarkMode from ui/screens/settings/appearance/AppearanceContract.kt).
 * Only the keys the desktop app uses. Key NAMES must stay identical to Android, so that an
 * Android backup's settings can be imported later (task 4.7).
 */
package app.yumadesktop.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey

/** Stored value meaning "follow the system". */
const val SYSTEM_DEFAULT = "SYSTEM_DEFAULT"

enum class DarkMode {
    ON,
    OFF,
    AUTO,
}

val DarkModeKey = stringPreferencesKey("darkMode")
val PureBlackKey = booleanPreferencesKey("pureBlack")

/** Take the app colours from the cover of the song playing (on unless set off). */
val DynamicThemeKey = booleanPreferencesKey("dynamicTheme")
val DisableAnimationsKey = booleanPreferencesKey("disableAnimations")
val DisableBlurKey = booleanPreferencesKey("disableBlur")
val BlurRadiusKey = floatPreferencesKey("blurRadius")

/** The language of the app's own text; SYSTEM_DEFAULT follows Windows. */
val AppLanguageKey = stringPreferencesKey("appLanguage")
val ContentLanguageKey = stringPreferencesKey("contentLanguage")
val ContentCountryKey = stringPreferencesKey("contentCountry")
val VisitorDataKey = stringPreferencesKey("visitorData")
val PauseSearchHistoryKey = booleanPreferencesKey("pauseSearchHistory")
val PlayerVolumeKey = floatPreferencesKey("playerVolume")

/** Seconds the end of a song fades into the next (task 10.2); 0 = off, the default. */
val CrossfadeSecondsKey = intPreferencesKey("desktopCrossfadeSeconds")
val PauseListenHistoryKey = booleanPreferencesKey("pauseListenHistory")

/** The library tab last used, and how its lists are filtered and sorted. */
val LibraryTabKey = stringPreferencesKey("chipSortType")
val SongFilterKey = stringPreferencesKey("songFilter")
val SongSortTypeKey = stringPreferencesKey("songSortType")
val SongSortDescendingKey = booleanPreferencesKey("songSortDescending")
val DownloadSortTypeKey = stringPreferencesKey("downloadSortType")
val DownloadSortDescendingKey = booleanPreferencesKey("downloadSortDescending")
val AlbumSortTypeKey = stringPreferencesKey("albumSortType")
val AlbumSortDescendingKey = booleanPreferencesKey("albumSortDescending")
val ArtistSortTypeKey = stringPreferencesKey("artistSortType")
val ArtistSortDescendingKey = booleanPreferencesKey("artistSortDescending")
val PlaylistSortTypeKey = stringPreferencesKey("playlistSortType")
val PlaylistSortDescendingKey = booleanPreferencesKey("playlistSortDescending")
val AlbumFilterKey = stringPreferencesKey("albumFilter")
val ArtistFilterKey = stringPreferencesKey("artistFilter")
val AlbumViewTypeKey = stringPreferencesKey("albumViewType")
val ArtistViewTypeKey = stringPreferencesKey("artistViewType")
val PlaylistViewTypeKey = stringPreferencesKey("playlistViewType")
val PlaylistSourceKey = stringPreferencesKey("desktopPlaylistSource")
val TopPeriodKey = stringPreferencesKey("desktopTopPeriod")

/** What is pinned to speed dial ("type:id", comma separated). Android's name, which says songs. */
val SpeedDialSongIdsKey = stringPreferencesKey("speedDialSongIds")

/** Leave explicit songs, or music videos, out of results. */
val HideExplicitKey = booleanPreferencesKey("hideExplicit")
val HideVideoKey = booleanPreferencesKey("hideVideo")

/** Bring the queue back at the next start (on unless set off). */
val PersistentQueueKey = booleanPreferencesKey("persistentQueue")

/** Seconds a song must play to be saved in the history. */
val HistoryDurationKey = intPreferencesKey("historyDuration")
val AudioNormalizationKey = booleanPreferencesKey("audioNormalization")
val SkipSilenceKey = booleanPreferencesKey("skipSilence")
val AutoSkipNextOnErrorKey = booleanPreferencesKey("autoSkipNextOnError")

/** Songs like the last one are added when the queue is nearly over (Android's key and default). */
val AutoLoadMoreKey = booleanPreferencesKey("autoLoadMore")

/** Android calls this "low data mode"; the saved name is the old one. */
val LowDataModeKey = booleanPreferencesKey("networkMetered")
/** Sound quality for downloads: an [app.yumadesktop.stream.AudioQuality] name, anything else = as playing. */
val DownloadQualityKey = stringPreferencesKey("downloadAudioQuality")

/** Songs liked in this app are downloaded. */
val DownloadLikedSongsKey = booleanPreferencesKey("downloadLikedSongs")

val ProxyEnabledKey = booleanPreferencesKey("proxyEnabled")
val ProxyTypeKey = stringPreferencesKey("proxyType")
val ProxyHostKey = stringPreferencesKey("proxyHost")
val ProxyPortKey = intPreferencesKey("proxyPort")
val ProxyUsernameKey = stringPreferencesKey("proxyUsername")
val ProxyPasswordKey = stringPreferencesKey("proxyPassword")
val EnableDnsOverHttpsKey = booleanPreferencesKey("enableDnsOverHttps")
val DnsOverHttpsProviderKey = stringPreferencesKey("dnsOverHttpsProvider")
val CustomDnsUrlKey = stringPreferencesKey("customDnsUrl")
val SponsorBlockEnabledKey = booleanPreferencesKey("sponsorBlockEnabled")
val SponsorBlockCategoriesKey = stringSetPreferencesKey("sponsorBlockCategories")

/** Ids of disliked songs, under Android's key. */
val DislikedSongIdsKey = stringSetPreferencesKey("dislikedSongIds")
val SponsorBlockApiUrlKey = stringPreferencesKey("sponsorBlockApiUrl")

/** Lyrics (Phase 6): which places are asked, and in what order. */
val EnableBetterLyricsKey = booleanPreferencesKey("enableBetterLyrics")
val EnableYouLyPlusLyricsKey = booleanPreferencesKey("enableYouLyPlusLyrics")
val EnableLrcLibKey = booleanPreferencesKey("enableLrclib")
val EnableKugouKey = booleanPreferencesKey("enableKugou")
val EnableSimpMusicLyricsKey = booleanPreferencesKey("enableSimpMusicLyrics")
val EnableUnisonLyricsKey = booleanPreferencesKey("enableUnisonLyrics")

/** Get the lyrics of the next songs in the queue ahead of time (task 6.3). */
val PreloadQueueLyricsEnabledKey = booleanPreferencesKey("preload_queue_lyrics_enabled")
val QueueLyricsPreloadCountKey = intPreferencesKey("queue_lyrics_preload_count")
const val DefaultQueueLyricsPreloadCount = 3
const val MaxQueueLyricsPreloadCount = 10

/** Show lyrics in Latin letters too, per language; all on unless switched off (task 6.4). */
val LyricsRomanizeJapaneseKey = booleanPreferencesKey("lyricsRomanizeJapanese")
val LyricsRomanizeKoreanKey = booleanPreferencesKey("lyricsRomanizeKorean")
val LyricsRomanizeChineseKey = booleanPreferencesKey("lyricsRomanizeChinese")
val LyricsRomanizeHindiKey = booleanPreferencesKey("lyricsRomanizeHindi")
val LyricsRomanizeOtherLanguagesKey = booleanPreferencesKey("lyricsRomanizeOtherLanguages")

/** Translations under the lyrics (task 6.5): off unless switched on, as the words are sent away. */
/** The two-line lyrics strip above the song name in the player (on unless switched off). */
val KaraokeStripKey = booleanPreferencesKey("karaokeStrip")

val TranslateLyricsKey = booleanPreferencesKey("translateLyrics")

/** A language name or code as Android saves it; empty means Windows' language. */
val TranslatorTargetLangKey = stringPreferencesKey("translatorTargetLang")
val LyricsProviderOrderKey = stringPreferencesKey("lyricsProviderOrder")

enum class PreferredLyricsProvider {
    BETTER_LYRICS,
    YOULY_PLUS,
    LRCLIB,
    KUGOU,
    SIMPMUSIC,
    UNISON,
}

val DefaultLyricsProviderOrder =
    listOf(
        PreferredLyricsProvider.BETTER_LYRICS,
        PreferredLyricsProvider.YOULY_PLUS,
        PreferredLyricsProvider.LRCLIB,
        PreferredLyricsProvider.KUGOU,
        PreferredLyricsProvider.SIMPMUSIC,
        PreferredLyricsProvider.UNISON,
    )

fun deserializeLyricsProviderOrder(orderStr: String?): List<PreferredLyricsProvider> {
    if (orderStr.isNullOrBlank()) return DefaultLyricsProviderOrder

    val parsed =
        orderStr
            .split(",")
            .mapNotNull { name ->
                PreferredLyricsProvider.entries.find { it.name == name.trim() }
            }.distinct()

    val normalized =
        when {
            parsed.take(3) ==
                listOf(
                    PreferredLyricsProvider.LRCLIB,
                    PreferredLyricsProvider.KUGOU,
                    PreferredLyricsProvider.BETTER_LYRICS,
                )
            -> listOf(PreferredLyricsProvider.BETTER_LYRICS) + parsed.filterNot { it == PreferredLyricsProvider.BETTER_LYRICS }

            else -> parsed
        }

    val missing = DefaultLyricsProviderOrder.filterNot { it in normalized }
    return normalized + missing
}

/** Desktop only (Android keeps search history in its database): JSON list, newest first. */
val DesktopSearchHistoryKey = stringPreferencesKey("desktopSearchHistory")

/**
 * PoToken switches (task 4.2). Android: "Web Client PO Token" puts tokens on every web / TV
 * player request; "Use Visitor Data" says tokens are for signed-out requests.
 */
val WebClientPoTokenEnabledKey = booleanPreferencesKey("webClientPoTokenEnabled")
val UseVisitorDataKey = booleanPreferencesKey("useVisitorData")

/** First-run setup was finished or skipped (task 5.13). Android's name. */
val OnboardingCompletedKey = booleanPreferencesKey("onboarding_completed")

/** The most disk space downloaded covers may use, in MB (task 5.12). */
val MaxImageCacheSizeKey = intPreferencesKey("maxImageCacheSize")

/** Date of the newest announcement looked at (task 5.10), as Android names it. */
val NewsLastReadKey = longPreferencesKey("news_last_read_timestamp")

/**
 * Last.fm and ListenBrainz (Phase 7), under Android's names. Only the options live here: the
 * API key, secret, session and token are secrets and are kept encrypted (see `scrobble/`).
 */
val EnableLastFMScrobblingKey = booleanPreferencesKey("lastfmScrobblingEnable")
val LastFMUseNowPlaying = booleanPreferencesKey("lastfmUseNowPlaying")
val ScrobbleDelayPercentKey = floatPreferencesKey("scrobbleDelayPercent")
val ScrobbleMinSongDurationKey = intPreferencesKey("scrobbleMinSongDuration")
val ScrobbleDelaySecondsKey = intPreferencesKey("scrobbleDelaySeconds")
val ListenBrainzEnabledKey = booleanPreferencesKey("listenbrainz_enabled")

/** How Home shows the quick picks (task 7.4). Android's names; Carousel is the default there too. */
enum class QuickPicksDisplayMode {
    HERO,
    CARD,
    LIST,
}

val QuickPicksDisplayModeKey = stringPreferencesKey("quickPicksDisplayMode")

/**
 * The update check (task 7.5), desktop only. On by default; [UpdateCheckedAtKey] is when GitHub
 * was last asked (ms), [UpdateFoundKey] the newest release tag found, [UpdateDismissedKey] the
 * tag the user closed the banner for.
 */
val UpdateCheckEnabledKey = booleanPreferencesKey("desktopUpdateCheck")
val UpdateCheckedAtKey = longPreferencesKey("desktopUpdateCheckedAt")
val UpdateFoundKey = stringPreferencesKey("desktopUpdateFound")
val UpdateDismissedKey = stringPreferencesKey("desktopUpdateDismissed")
