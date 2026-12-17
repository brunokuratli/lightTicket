package com.lightticket.sbb.billett

import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * A note about the SwissPass card: which subscription is on it and until
 * when. The Light Phone cannot show the SwissPass itself; the plastic card
 * is what counts at a control. The note only reminds the traveller to carry
 * it, and warns before the subscription runs out. Typed in by hand, never
 * read from anywhere.
 */
data class Merkzettel(val abo: String = "", val bis: LocalDate? = null, val notiz: String = "") {
    val leer: Boolean get() = abo.isBlank() && bis == null && notiz.isBlank()

    /** «Halbtax, gültig bis Mi 31.03.2027» / «…, läuft in 12 Tagen ab (…)» / «…, abgelaufen seit …». */
    fun zeile(heute: LocalDate): String {
        val name = abo.ifBlank { "SwissPass" }
        val ende = bis ?: return name
        val tage = ChronoUnit.DAYS.between(heute, ende)
        return when {
            tage < 0 -> "$name, abgelaufen seit ${Datum.zeige(ende)}"
            tage == 0L -> "$name, läuft heute ab"
            tage <= WARNTAGE -> "$name, läuft ${Datum.abstand(ende, heute)} ab (${Datum.zeige(ende)})"
            else -> "$name, gültig bis ${Datum.zeige(ende)}"
        }
    }

    /** True from 30 days before the end: time to renew. */
    fun warnt(heute: LocalDate): Boolean = bis != null && ChronoUnit.DAYS.between(heute, bis) <= WARNTAGE

    companion object {
        const val WARNTAGE = 30L
    }
}

class MerkzettelAblage(filesDir: File) {
    private val datei = File(File(filesDir, "billette"), "merkzettel.txt")

    fun lies(): Merkzettel = try {
        val w = if (datei.isFile) Zeilen.lies(datei.readText()) else emptyMap()
        Merkzettel(w["abo"].orEmpty(), Datum.ausDatei(w["bis"]), w["notiz"].orEmpty())
    } catch (_: Exception) {
        Merkzettel()
    }

    fun schreib(m: Merkzettel) {
        if (m.leer) { datei.delete(); return }
        datei.parentFile?.mkdirs()
        datei.writeText(Zeilen.schreib(mapOf("abo" to m.abo, "bis" to m.bis?.toString(), "notiz" to m.notiz)))
    }
}
