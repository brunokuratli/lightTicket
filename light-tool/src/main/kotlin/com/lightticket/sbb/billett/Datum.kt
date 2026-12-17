package com.lightticket.sbb.billett

import java.time.DateTimeException
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Dates as people type them on the Light Phone and as the tool shows them. */
object Datum {
    private val iso = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""")
    private val punkt = Regex("""(\d{1,2})\.\s*(\d{1,2})\.\s*(\d{2}|\d{4})?""")
    private val tage = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

    /**
     * «2026-12-18», «18.12.2026», «18.12.26» or «18.12.» (then the next such
     * day from [heute] on, at most a year ahead). Null if it is not a date.
     */
    fun lies(text: String, heute: LocalDate): LocalDate? {
        val t = text.trim()
        return try {
            iso.matchEntire(t)?.let { m ->
                val (j, mo, d) = m.destructured
                return LocalDate.of(j.toInt(), mo.toInt(), d.toInt())
            }
            val m = punkt.matchEntire(t) ?: return null
            val tag = m.groupValues[1].toInt()
            val monat = m.groupValues[2].toInt()
            val jahr = m.groupValues[3]
            when (jahr.length) {
                4 -> LocalDate.of(jahr.toInt(), monat, tag)
                2 -> LocalDate.of(2000 + jahr.toInt(), monat, tag)
                else -> LocalDate.of(heute.year, monat, tag).let { if (it.isBefore(heute)) it.plusYears(1) else it }
            }
        } catch (_: DateTimeException) {
            null // 31.02. and the like
        }
    }

    /** ISO text from a file, or null. */
    fun ausDatei(text: String?): LocalDate? =
        text?.let { iso.matchEntire(it.trim()) }?.let { m ->
            try {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            } catch (_: DateTimeException) {
                null
            }
        }

    /** «Fr 18.12.2026» */
    fun zeige(d: LocalDate): String =
        "${tage[d.dayOfWeek.value - 1]} ${kurz(d)}${d.year}"

    /** «18.12.2026», the form the date fields are prefilled with. */
    fun eingabe(d: LocalDate): String = "${kurz(d)}${d.year}"

    /** «18.12.» */
    fun kurz(d: LocalDate): String = "%02d.%02d.".format(d.dayOfMonth, d.monthValue)

    /** «heute», «morgen», «in 5 Tagen», «gestern», «vor 3 Tagen». */
    fun abstand(d: LocalDate, heute: LocalDate): String {
        val n = ChronoUnit.DAYS.between(heute, d)
        return when {
            n == 0L -> "heute"
            n == 1L -> "morgen"
            n == -1L -> "gestern"
            n > 1 -> "in $n Tagen"
            else -> "vor ${-n} Tagen"
        }
    }
}
