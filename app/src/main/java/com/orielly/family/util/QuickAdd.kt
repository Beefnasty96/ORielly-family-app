package com.orielly.family.util

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * Turns quick text like "Dentist tue 3pm", "Dinner with mom tomorrow at 7",
 * "Date night 12/14 7:30pm" or "Oil change dec 3" into a title, date and time.
 */
object QuickAdd {
    data class Parsed(val title: String, val date: LocalDate, val time: LocalTime?)

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private val weekdays = mapOf(
        "sun" to DayOfWeek.SUNDAY, "mon" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY,
        "wed" to DayOfWeek.WEDNESDAY, "thu" to DayOfWeek.THURSDAY, "fri" to DayOfWeek.FRIDAY,
        "sat" to DayOfWeek.SATURDAY,
    )

    private val reNumericDate = Regex("""\b(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?\b""")
    private val reMonthDate = Regex(
        """\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+(\d{1,2})(?:st|nd|rd|th)?\b""",
        RegexOption.IGNORE_CASE
    )
    private val reInDays = Regex("""\bin\s+(\d{1,2})\s+days?\b""", RegexOption.IGNORE_CASE)
    private val reToday = Regex("""\b(today|tonight)\b""", RegexOption.IGNORE_CASE)
    private val reTomorrow = Regex("""\b(tomorrow|tmrw|tmr|tmw)\b""", RegexOption.IGNORE_CASE)
    private val reWeekday = Regex(
        """\b(next\s+|this\s+)?(sun|mon|tue|wed|thu|fri|sat)(?:day|s|sday|nesday|rsday|r|rs|urday)?\b""",
        RegexOption.IGNORE_CASE
    )
    private val reAmPm = Regex("""\b(?:at\s+|@\s*)?(\d{1,2})(?::(\d{2}))?\s*([ap])\.?m?\.?(?=\s|$|,)""", RegexOption.IGNORE_CASE)
    private val reClock = Regex("""\b(?:at\s+|@\s*)?(\d{1,2}):(\d{2})\b""", RegexOption.IGNORE_CASE)
    private val reNoon = Regex("""\b(?:at\s+)?(noon|midnight)\b""", RegexOption.IGNORE_CASE)
    private val reAtHour = Regex("""(?:\bat\s+|@\s*)(\d{1,2})\b""", RegexOption.IGNORE_CASE)

    fun parse(input: String, defaultDate: LocalDate, today: LocalDate = LocalDate.now()): Parsed? {
        var text = " ${input.trim()} "
        var date: LocalDate? = null
        var time: LocalTime? = null

        fun take(re: Regex, block: (MatchResult) -> Boolean) {
            val m = re.find(text) ?: return
            if (block(m)) text = text.removeRange(m.range).let { " $it " }
        }

        // ---- dates ----
        take(reNumericDate) { m ->
            val mo = m.groupValues[1].toInt()
            val d = m.groupValues[2].toInt()
            val yRaw = m.groupValues[3]
            val y = when {
                yRaw.isEmpty() -> today.year
                yRaw.length == 2 -> 2000 + yRaw.toInt()
                else -> yRaw.toInt()
            }
            val parsed = runCatching { LocalDate.of(y, mo, d) }.getOrNull() ?: return@take false
            date = if (yRaw.isEmpty() && parsed.isBefore(today)) parsed.plusYears(1) else parsed
            true
        }
        if (date == null) take(reMonthDate) { m ->
            val mo = months.indexOf(m.groupValues[1].lowercase().take(3)) + 1
            val parsed = runCatching { LocalDate.of(today.year, mo, m.groupValues[2].toInt()) }.getOrNull()
                ?: return@take false
            date = if (parsed.isBefore(today)) parsed.plusYears(1) else parsed
            true
        }
        if (date == null) take(reInDays) { m -> date = today.plusDays(m.groupValues[1].toLong()); true }
        if (date == null) take(reTomorrow) { date = today.plusDays(1); true }
        if (date == null) take(reToday) { date = today; true }
        if (date == null) take(reWeekday) { m ->
            val dow = weekdays[m.groupValues[2].lowercase()] ?: return@take false
            val isNext = m.groupValues[1].trim().equals("next", ignoreCase = true)
            date = if (isNext) today.with(TemporalAdjusters.next(dow))
            else today.with(TemporalAdjusters.nextOrSame(dow))
            true
        }

        // ---- times ----
        take(reAmPm) { m ->
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            if (h !in 1..12 || min > 59) return@take false
            val pm = m.groupValues[3].equals("p", ignoreCase = true)
            if (h == 12) h = 0
            if (pm) h += 12
            time = LocalTime.of(h, min)
            true
        }
        if (time == null) take(reClock) { m ->
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            if (h > 23 || min > 59) return@take false
            if (h in 1..6) h += 12 // "6:30" almost always means evening
            time = LocalTime.of(h, min)
            true
        }
        if (time == null) take(reNoon) { m ->
            time = if (m.groupValues[1].equals("noon", true)) LocalTime.NOON else LocalTime.MIDNIGHT
            true
        }
        if (time == null) take(reAtHour) { m ->
            var h = m.groupValues[1].toInt()
            if (h !in 1..23) return@take false
            if (h in 1..7) h += 12 // "dinner at 7" -> 7pm
            time = LocalTime.of(h, 0)
            true
        }

        // ---- tidy the title ----
        var title = text.replace(Regex("""\s+"""), " ").trim()
        repeat(3) {
            title = title
                .replace(Regex("""(?i)\s+(on|at|@|,|-|by|this|next)$"""), "")
                .replace(Regex("""(?i)^(on|at|@|,|-)\s+"""), "")
                .trim(' ', ',', '-')
        }
        if (title.isBlank()) return null
        title = title.replaceFirstChar { it.uppercase() }
        return Parsed(title, date ?: defaultDate, time)
    }
}
