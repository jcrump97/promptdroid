package io.github.jcrump97.promptdroid.engine

import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * The argument of a date variable: zero or more shifts, then an optional `:`, then an optional pattern.
 *
 * Shifts, separated by spaces or commas, applied left to right:
 * - `+3d`, `-2w`, `+1M`, `-1y`, `+2h`, `-30m`, `+10s` (M is months, m is minutes)
 * - `sow`/`eow` start/end of week, `som`/`eom` month, `soy`/`eoy` year, `today` (no change)
 * - `next-mon` ... `next-sun`, `last-mon` ... `last-sun`
 *
 * The pattern is a java.time pattern such as `yyyy-MM-dd` or `EEEE h:mm a`.
 */
data class DateSpec(val shifts: List<String>, val pattern: String?) {

    /** Applies the shifts to [now]; returns null when a shift is too large to represent. */
    fun resolve(now: ZonedDateTime, locale: Locale): ZonedDateTime? = try {
        shifts.fold(now) { t, s -> applyShift(t, s, locale) ?: return null }
    } catch (e: java.time.DateTimeException) {
        null
    } catch (e: ArithmeticException) {
        null
    }

    companion object {
        private val SHIFT = Regex("""[+-]\d+[smhdwMy]|sow|eow|som|eom|soy|eoy|today|(?:next|last)-(?:mon|tue|wed|thu|fri|sat|sun)""")

        fun parse(arg: String?): DateSpec {
            if (arg.isNullOrEmpty()) return DateSpec(emptyList(), null)
            val shifts = ArrayList<String>()
            var i = 0
            while (true) {
                var j = i
                while (j < arg.length && (arg[j] == ' ' || arg[j] == ',')) j++
                val m = SHIFT.matchAt(arg, j) ?: break
                val end = m.range.last + 1
                if (end < arg.length && arg[end] != ' ' && arg[end] != ',' && arg[end] != ':') break
                shifts += m.value
                i = end
            }
            if (shifts.isEmpty()) return DateSpec(emptyList(), arg)
            var rest = arg.substring(i).trimStart(' ', ',')
            if (rest.startsWith(":")) rest = rest.substring(1)
            return DateSpec(shifts, rest.ifEmpty { null })
        }

        private fun applyShift(t: ZonedDateTime, s: String, locale: Locale): ZonedDateTime? {
            if (s[0] == '+' || s[0] == '-') {
                val amount = s.substring(0, s.length - 1).toLongOrNull() ?: return null
                val unit = when (s.last()) {
                    's' -> ChronoUnit.SECONDS
                    'm' -> ChronoUnit.MINUTES
                    'h' -> ChronoUnit.HOURS
                    'd' -> ChronoUnit.DAYS
                    'w' -> ChronoUnit.WEEKS
                    'M' -> ChronoUnit.MONTHS
                    else -> ChronoUnit.YEARS
                }
                return t.plus(amount, unit)
            }
            val firstDay = WeekFields.of(locale).firstDayOfWeek
            return when (s) {
                "today" -> t
                "sow" -> t.with(TemporalAdjusters.previousOrSame(firstDay))
                "eow" -> t.with(TemporalAdjusters.nextOrSame(firstDay.minus(1)))
                "som" -> t.with(TemporalAdjusters.firstDayOfMonth())
                "eom" -> t.with(TemporalAdjusters.lastDayOfMonth())
                "soy" -> t.with(TemporalAdjusters.firstDayOfYear())
                "eoy" -> t.with(TemporalAdjusters.lastDayOfYear())
                else -> {
                    val day = dayOf(s.substringAfter('-'))
                    if (s.startsWith("next")) t.with(TemporalAdjusters.next(day)) else t.with(TemporalAdjusters.previous(day))
                }
            }
        }

        private fun dayOf(abbrev: String): DayOfWeek = when (abbrev) {
            "mon" -> DayOfWeek.MONDAY
            "tue" -> DayOfWeek.TUESDAY
            "wed" -> DayOfWeek.WEDNESDAY
            "thu" -> DayOfWeek.THURSDAY
            "fri" -> DayOfWeek.FRIDAY
            "sat" -> DayOfWeek.SATURDAY
            else -> DayOfWeek.SUNDAY
        }

        /** Formats [t]; returns null when [pattern] is not a valid java.time pattern. */
        fun format(t: ZonedDateTime, pattern: String, locale: Locale): String? = try {
            DateTimeFormatter.ofPattern(pattern, locale).format(t)
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: java.time.DateTimeException) {
            null
        }
    }
}
