package com.lightticket.sbb.data

/**
 * Platform rule shared by the connection head and the details. Same as
 * `platInfo` in the PWA (app.js): the live (prognosis) platform wins over the
 * planned one; it counts as a change if it differs from the plan, or if the
 * source marks the planned platform with a trailing «!».
 */
object Platforms {
    /** As `cleanPlat` in app.js: a trailing «!» removed, then trimmed. */
    fun clean(raw: String): String = raw.removeSuffix("!").trim()

    /** Platform to show (live if known, else planned; may be empty) and whether it changed. */
    fun of(plannedRaw: String, liveRaw: String): Pair<String, Boolean> {
        val planned = clean(plannedRaw)
        val live = clean(liveRaw)
        val now = live.ifEmpty { planned }
        if (now.isEmpty()) return "" to false
        val changed = (live.isNotEmpty() && live != planned) || plannedRaw.endsWith("!")
        return now to changed
    }
}
