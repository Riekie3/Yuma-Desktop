/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/constants/StatPeriod.kt
// and ui/screens/stats/StatsViewModel.kt @ 525b6cf
package app.yumadesktop.stats

import java.time.LocalDateTime
import java.time.ZoneOffset

/** How the time looked at is chosen. */
enum class StatOption { CONTINUOUS, WEEKS, MONTHS, YEARS }

/** The spans of [StatOption.CONTINUOUS]: from then until now. */
enum class StatPeriod { WEEK_1, MONTH_1, MONTH_3, MONTH_6, YEAR_1, ALL }

/** The database writes the wall clock as if it were UTC, as Android does. */
fun LocalDateTime.statTime(): Long = toInstant(ZoneOffset.UTC).toEpochMilli()

/** Plays after [from], up to and with [to]. */
data class TimeSpan(
    val from: Long,
    val to: Long,
)

/**
 * The time of choice number [index]: a [StatPeriod] when continuous, else the week, month or
 * year [index] steps back (0 is the running one).
 */
fun timeSpan(
    option: StatOption,
    index: Int,
    now: LocalDateTime = LocalDateTime.now(),
): TimeSpan {
    val today = now.toLocalDate().atStartOfDay()
    val steps = index.coerceAtLeast(0).toLong()
    return when (option) {
        StatOption.CONTINUOUS -> {
            val from =
                when (StatPeriod.entries.getOrElse(index) { StatPeriod.WEEK_1 }) {
                    StatPeriod.WEEK_1 -> now.minusWeeks(1)
                    StatPeriod.MONTH_1 -> now.minusMonths(1)
                    StatPeriod.MONTH_3 -> now.minusMonths(3)
                    StatPeriod.MONTH_6 -> now.minusMonths(6)
                    StatPeriod.YEAR_1 -> now.minusYears(1)
                    StatPeriod.ALL -> null
                }
            TimeSpan(from?.statTime() ?: 0, now.statTime())
        }
        // The last seven days, today included, then the seven before them, and so on.
        StatOption.WEEKS -> {
            val end = today.plusDays(1).minusWeeks(steps)
            TimeSpan(end.minusWeeks(1).statTime(), end.statTime())
        }
        StatOption.MONTHS -> {
            val start = today.withDayOfMonth(1).minusMonths(steps)
            TimeSpan(start.statTime(), start.plusMonths(1).statTime())
        }
        StatOption.YEARS -> {
            val start = today.withDayOfYear(1).minusYears(steps)
            TimeSpan(start.statTime(), start.plusYears(1).statTime())
        }
    }
}

/** How many weeks, months or years there are to choose, back to the first play at [first]. */
fun stepsBackTo(
    option: StatOption,
    first: LocalDateTime,
    now: LocalDateTime = LocalDateTime.now(),
): Int {
    if (option == StatOption.CONTINUOUS) return StatPeriod.entries.size
    var count = 1
    // Bounded, so that a date from a broken clock cannot make thousands of chips.
    while (count < 520 && timeSpan(option, count - 1, now).from > first.statTime()) count++
    return count
}

/** "2d 3h 4m 5s", "3h 4m 5s" or "4:05", as Android writes a time listened. */
fun listenedTime(milliseconds: Long): String {
    var seconds = milliseconds.coerceAtLeast(0) / 1000
    val days = seconds / 86_400
    seconds %= 86_400
    val hours = seconds / 3600
    seconds %= 3600
    val minutes = seconds / 60
    seconds %= 60
    return when {
        days > 0 -> "${days}d ${hours}h ${minutes}m ${seconds}s"
        hours > 0 -> "${hours}h ${minutes}m ${seconds}s"
        else -> "%d:%02d".format(minutes, seconds)
    }
}
