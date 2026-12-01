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
val PauseListenHistoryKey = booleanPreferencesKey("pauseListenHistory")

/** The library tab last used, and how its lists are filtered and sorted. */
val LibraryTabKey = stringPreferencesKey("chipSortType")
val SongFilterKey = stringPreferencesKey("songFilter")
val SongSortTypeKey = stringPreferencesKey("songSortType")
val SongSortDescendingKey = booleanPreferencesKey("songSortDescending")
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

/** Android calls this "low data mode"; the saved name is the old one. */
val LowDataModeKey = booleanPreferencesKey("networkMetered")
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
val SponsorBlockApiUrlKey = stringPreferencesKey("sponsorBlockApiUrl")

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
