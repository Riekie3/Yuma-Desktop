/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The "settings" topic: every saved setting with what the app takes when nothing is saved.
// SettingsDefaultsTest compares the defaults with the places in :app that use them.
package app.yumadesktop.brain.topics

import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.brain.SettingsValue
import app.yumadesktop.network.DEFAULT_DNS_PROVIDER
import app.yumadesktop.player.AudioOptions
import app.yumadesktop.scrobble.DefaultScrobbleDelayPercent
import app.yumadesktop.scrobble.DefaultScrobbleDelaySeconds
import app.yumadesktop.scrobble.DefaultScrobbleMinSongSeconds
import app.yumadesktop.settings.*
import app.yumadesktop.sponsorblock.DEFAULT_SPONSOR_BLOCK_API_URL
import app.yumadesktop.sponsorblock.SponsorBlockSettings
import app.yumadesktop.stream.AudioQuality
import app.yumadesktop.stream.AudioQualityKey
import app.yumadesktop.ui.yds.YdsDimens
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal enum class Kind { BOOL, INT, LONG, FLOAT, TEXT, TEXT_SET }

internal class Setting(
    val key: Preferences.Key<*>,
    val kind: Kind,
    /** What the app takes when nothing is saved; null where there is no such value. */
    val default: Any?,
    /** Its value never leaves the brain: the window only learns whether it is set. */
    val secret: Boolean = false,
    /** Written by the brain alone; "set" refuses it. */
    val readOnly: Boolean = false,
)

private fun flag(
    key: Preferences.Key<Boolean>,
    default: Boolean,
) = Setting(key, Kind.BOOL, default)

private fun number(
    key: Preferences.Key<Int>,
    default: Int?,
) = Setting(key, Kind.INT, default)

private fun fraction(
    key: Preferences.Key<Float>,
    default: Float,
) = Setting(key, Kind.FLOAT, default)

private fun time(
    key: Preferences.Key<Long>,
    default: Long?,
    readOnly: Boolean = false,
) = Setting(key, Kind.LONG, default, readOnly = readOnly)

private fun text(
    key: Preferences.Key<String>,
    default: String,
    secret: Boolean = false,
    readOnly: Boolean = false,
) = Setting(key, Kind.TEXT, default, secret, readOnly)

private fun texts(
    key: Preferences.Key<Set<String>>,
    default: Set<String>,
) = Setting(key, Kind.TEXT_SET, default)

/** Every key of PreferenceKeys.kt (and the sound quality), in the order it is declared there. */
internal val allSettings: List<Setting> =
    listOf(
        text(DarkModeKey, DarkMode.AUTO.name),
        flag(PureBlackKey, false),
        flag(DynamicThemeKey, true),
        flag(DisableAnimationsKey, false),
        flag(DisableBlurKey, false),
        fraction(BlurRadiusKey, YdsDimens.BlurRadiusDefault),
        text(AppLanguageKey, SYSTEM_DEFAULT),
        text(ContentLanguageKey, SYSTEM_DEFAULT),
        text(ContentCountryKey, SYSTEM_DEFAULT),
        text(VisitorDataKey, "", secret = true, readOnly = true),
        flag(PauseSearchHistoryKey, false),
        fraction(PlayerVolumeKey, 1f),
        number(CrossfadeSecondsKey, 0),
        flag(PauseListenHistoryKey, false),
        text(LibraryTabKey, "SONGS"),
        text(SongFilterKey, "LIKED"),
        text(SongSortTypeKey, "CREATE_DATE"),
        flag(SongSortDescendingKey, true),
        text(DownloadSortTypeKey, "CREATE_DATE"),
        flag(DownloadSortDescendingKey, true),
        text(AlbumSortTypeKey, "CREATE_DATE"),
        flag(AlbumSortDescendingKey, true),
        text(ArtistSortTypeKey, "CREATE_DATE"),
        flag(ArtistSortDescendingKey, true),
        text(PlaylistSortTypeKey, "CREATE_DATE"),
        flag(PlaylistSortDescendingKey, true),
        text(AlbumFilterKey, "LIBRARY"),
        text(ArtistFilterKey, "LIBRARY"),
        text(AlbumViewTypeKey, "LIST"),
        text(ArtistViewTypeKey, "LIST"),
        text(PlaylistViewTypeKey, "LIST"),
        text(PlaylistSourceKey, "ALL"),
        text(TopPeriodKey, "ALL_TIME"),
        text(SpeedDialSongIdsKey, ""),
        flag(HideExplicitKey, false),
        flag(HideVideoKey, false),
        flag(PersistentQueueKey, true),
        number(HistoryDurationKey, 30),
        flag(AudioNormalizationKey, AudioOptions().normalize),
        flag(SkipSilenceKey, AudioOptions().skipSilence),
        flag(AutoSkipNextOnErrorKey, true),
        flag(AutoLoadMoreKey, true),
        flag(LowDataModeKey, false),
        text(DownloadQualityKey, "SAME"),
        flag(DownloadLikedSongsKey, false),
        flag(ProxyEnabledKey, false),
        text(ProxyTypeKey, "HTTP"),
        text(ProxyHostKey, ""),
        number(ProxyPortKey, null),
        text(ProxyUsernameKey, ""),
        text(ProxyPasswordKey, "", secret = true),
        flag(EnableDnsOverHttpsKey, false),
        text(DnsOverHttpsProviderKey, DEFAULT_DNS_PROVIDER),
        text(CustomDnsUrlKey, ""),
        flag(SponsorBlockEnabledKey, SponsorBlockSettings.Default.enabled),
        texts(SponsorBlockCategoriesKey, SponsorBlockSettings.Default.categories.map { it.apiValue }.toSet()),
        texts(DislikedSongIdsKey, emptySet()),
        text(SponsorBlockApiUrlKey, DEFAULT_SPONSOR_BLOCK_API_URL),
        flag(EnableBetterLyricsKey, true),
        flag(EnableYouLyPlusLyricsKey, true),
        flag(EnableLrcLibKey, true),
        flag(EnableKugouKey, true),
        flag(EnableSimpMusicLyricsKey, true),
        flag(EnableUnisonLyricsKey, true),
        flag(PreloadQueueLyricsEnabledKey, true),
        number(QueueLyricsPreloadCountKey, DefaultQueueLyricsPreloadCount),
        flag(LyricsRomanizeJapaneseKey, true),
        flag(LyricsRomanizeKoreanKey, true),
        flag(LyricsRomanizeChineseKey, true),
        flag(LyricsRomanizeHindiKey, true),
        flag(LyricsRomanizeOtherLanguagesKey, true),
        flag(KaraokeStripKey, true),
        flag(TranslateLyricsKey, false),
        text(TranslatorTargetLangKey, ""),
        text(LyricsProviderOrderKey, DefaultLyricsProviderOrder.joinToString(",") { it.name }),
        text(DesktopSearchHistoryKey, ""),
        flag(WebClientPoTokenEnabledKey, false),
        flag(UseVisitorDataKey, false),
        flag(OnboardingCompletedKey, false),
        // Null: the picture cache's usual size (ui/images/Images.kt, rebuilt by Covers.kt).
        number(MaxImageCacheSizeKey, 256),
        time(NewsLastReadKey, 0L),
        flag(EnableLastFMScrobblingKey, false),
        flag(LastFMUseNowPlaying, false),
        fraction(ScrobbleDelayPercentKey, DefaultScrobbleDelayPercent),
        number(ScrobbleMinSongDurationKey, DefaultScrobbleMinSongSeconds),
        number(ScrobbleDelaySecondsKey, DefaultScrobbleDelaySeconds),
        flag(ListenBrainzEnabledKey, false),
        text(QuickPicksDisplayModeKey, QuickPicksDisplayMode.HERO.name),
        flag(UpdateCheckEnabledKey, true),
        time(UpdateCheckedAtKey, null, readOnly = true),
        text(UpdateFoundKey, "", readOnly = true),
        text(UpdateDismissedKey, ""),
        text(AudioQualityKey, AudioQuality.AUTO.name),
    )

private fun jsonOf(value: Any?): JsonElement =
    when (value) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is String -> JsonPrimitive(value)
        is Set<*> -> JsonArray(value.map { JsonPrimitive(it.toString()) }.sortedBy { it.content })
        else -> JsonNull
    }

internal fun settingsValue(preferences: Preferences): SettingsValue {
    val saved = preferences.asMap().mapKeys { it.key.name }
    val (secret, open) = allSettings.partition { it.secret }
    return SettingsValue(
        values = JsonObject(open.associate { it.key.name to jsonOf(saved[it.key.name] ?: it.default) }),
        secretsSet = secret.associate { it.key.name to ((saved[it.key.name] as? String)?.isNotEmpty() == true) },
    )
}
