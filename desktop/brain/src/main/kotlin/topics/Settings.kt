/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The "settings" topic: every saved setting with what the app takes when nothing is saved.
// SettingsDefaultsTest compares the defaults with the places in :app that use them.
package app.yumadesktop.brain.topics

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.brain.LanguageValue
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
import app.yumadesktop.ui.language.AppLanguages
import app.yumadesktop.ui.yds.YdsDimens
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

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
    val choice = saved[AppLanguageKey.name] as? String ?: SYSTEM_DEFAULT
    val locale = AppLanguages.localeOf(choice)
    return SettingsValue(
        values = JsonObject(open.associate { it.key.name to jsonOf(saved[it.key.name] ?: it.default) }),
        secretsSet = secret.associate { it.key.name to ((saved[it.key.name] as? String)?.isNotEmpty() == true) },
        language = LanguageValue(choice, locale.toLanguageTag(), AppLanguages.isRightToLeft(locale)),
    )
}

/** What "set" comes to: a change to save, or why not. */
internal sealed interface Change {
    class Save(
        val into: (MutablePreferences) -> Unit,
    ) : Change

    /** Holds no value: it may be a password, and this goes into the log. */
    class Refused(
        val why: String,
    ) : Change
}

private fun typed(
    kind: Kind,
    value: JsonElement,
): Any? {
    if (kind == Kind.TEXT_SET) {
        val list = value as? JsonArray ?: return null
        return list.map { item -> (item as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }.toSet()
    }
    val one = value as? JsonPrimitive ?: return null
    if (kind == Kind.TEXT) return one.content.takeIf { one.isString }
    if (one.isString) return null
    return when (kind) {
        Kind.BOOL -> one.booleanOrNull
        Kind.INT -> one.intOrNull
        Kind.LONG -> one.longOrNull
        Kind.FLOAT -> one.floatOrNull?.takeIf { it.isFinite() }
        else -> null
    }
}

/** The change that "set [name] to [value]" asks for; JsonNull removes the setting. */
internal fun changeOf(
    name: String,
    value: JsonElement,
): Change {
    val setting = allSettings.firstOrNull { it.key.name == name } ?: return Change.Refused("there is no setting of this name")
    if (setting.readOnly) return Change.Refused("only the brain writes it")

    @Suppress("UNCHECKED_CAST") // the table pairs each key with the kind of its values
    val key = setting.key as Preferences.Key<Any>
    if (value is JsonNull) return Change.Save { it.remove(key) }
    val wanted = typed(setting.kind, value) ?: return Change.Refused("the value is not a ${setting.kind}")
    return Change.Save { it[key] = wanted }
}
