package com.lightticket.sbb.billett

import com.lightticket.sbb.schleuse.Paket
import com.lightticket.sbb.schleuse.SchleusePaket
import com.lightticket.sbb.ticket.FileKind
import com.lightticket.sbb.ticket.SharedTicket
import java.io.File
import java.time.LocalDate

/**
 * Where tickets fetched with a pickup code live: the tool's private storage
 * (filesDir/billette), the original PDF next to a small text file with title
 * and validity. For tickets uploaded with the Tool Manager only that text
 * file is kept here (filesDir/billette/computer); the PDF stays where the
 * Tool Manager put it.
 *
 * Nothing in here is ever sent anywhere. Plain java.io, unit-tested on the JVM.
 */
class BillettAblage(filesDir: File) {

    private val dir = File(filesDir, "billette")
    private val computer = File(dir, "computer")

    /** Tickets fetched through the Schleuse. */
    fun liste(): List<Billett> =
        (dir.listFiles() ?: emptyArray())
            .filter { it.isFile && it.name.endsWith(".pdf") && !it.name.startsWith(".") }
            .map { f ->
                val meta = lies(File(dir, f.name.removeSuffix(".pdf") + ".txt"))
                Billett(
                    quelle = Quelle.SCHLEUSE,
                    datei = f.name,
                    art = FileKind.PDF,
                    titel = meta["titel"]?.ifBlank { null } ?: f.name.removeSuffix(".pdf"),
                    von = Datum.ausDatei(meta["von"]),
                    bis = Datum.ausDatei(meta["bis"]),
                    geaendert = f.lastModified(),
                )
            }

    /** Tool Manager uploads, joined with the travel day the user gave them here. */
    fun ausComputer(shared: List<SharedTicket>): List<Billett> = shared.map { s ->
        val meta = lies(File(computer, sicher(s.name) + ".txt"))
        Billett(
            quelle = Quelle.COMPUTER,
            datei = s.name,
            art = s.kind,
            titel = s.title,
            von = Datum.ausDatei(meta["von"]),
            bis = Datum.ausDatei(meta["bis"]),
            geaendert = s.lastModifiedMillis,
        )
    }

    /**
     * Stores an opened parcel. The PDF is written to a hidden file first and
     * renamed when complete, so a half-written ticket never shows up.
     * Returns null if the content is not a PDF.
     */
    fun nimm(paket: Paket): Billett? {
        if (!SchleusePaket.istPdf(paket.pdf)) return null
        dir.mkdirs()
        val titel = Zeilen.sauber(paket.kopf["strecke"].orEmpty()).ifBlank {
            Zeilen.sauber(paket.kopf["name"].orEmpty().substringBeforeLast('.').replace('_', ' ')).ifBlank { "Billett" }
        }
        val von = Datum.ausDatei(paket.kopf["von"])
        val bis = Datum.ausDatei(paket.kopf["bis"])?.takeIf { von != null && !it.isBefore(von) } ?: von
        val stamm = frei(sicher(titel))
        val teil = File(dir, ".$stamm.teil")
        val ziel = File(dir, "$stamm.pdf")
        try {
            teil.writeBytes(paket.pdf)
            schreibMeta(File(dir, "$stamm.txt"), titel, von, bis)
            if (!teil.renameTo(ziel)) { teil.copyTo(ziel, overwrite = false); teil.delete() }
        } catch (e: Exception) {
            teil.delete(); ziel.delete(); File(dir, "$stamm.txt").delete()
            throw e
        }
        return Billett(Quelle.SCHLEUSE, ziel.name, FileKind.PDF, titel, von, bis, ziel.lastModified())
    }

    /** The PDF of a Schleuse ticket, or null if it is gone. */
    fun datei(b: Billett): File? =
        File(dir, b.datei).takeIf { b.quelle == Quelle.SCHLEUSE && it.isFile && it.parentFile == dir }

    /** Sets or changes the days a ticket is valid (for both sources). */
    fun merkeTag(b: Billett, von: LocalDate?, bis: LocalDate?) {
        val ende = bis?.takeIf { von != null && !it.isBefore(von) } ?: von
        when (b.quelle) {
            Quelle.SCHLEUSE -> if (datei(b) != null) {
                schreibMeta(File(dir, b.datei.removeSuffix(".pdf") + ".txt"), b.titel, von, ende)
            }
            Quelle.COMPUTER -> {
                computer.mkdirs()
                schreibMeta(File(computer, sicher(b.datei) + ".txt"), null, von, ende)
            }
        }
    }

    /** Deletes a Schleuse ticket, or the note about a Tool Manager ticket. */
    fun loesche(b: Billett) {
        when (b.quelle) {
            Quelle.SCHLEUSE -> datei(b)?.let { f ->
                f.delete()
                File(dir, f.name.removeSuffix(".pdf") + ".txt").delete()
            }
            Quelle.COMPUTER -> File(computer, sicher(b.datei) + ".txt").delete()
        }
    }

    /** Leftovers: interrupted downloads, and notes about Tool Manager files that are gone. */
    fun raeumeAuf(computerDateien: Collection<String>?) {
        dir.listFiles()?.filter { it.isFile && it.name.startsWith(".") && it.name.endsWith(".teil") }?.forEach { it.delete() }
        if (computerDateien != null) {
            val gueltig = computerDateien.map { sicher(it) + ".txt" }.toSet()
            computer.listFiles()?.filter { it.isFile && it.name !in gueltig }?.forEach { it.delete() }
        }
    }

    private fun lies(f: File): Map<String, String> =
        try { if (f.isFile) Zeilen.lies(f.readText()) else emptyMap() } catch (_: Exception) { emptyMap() }

    private fun schreibMeta(f: File, titel: String?, von: LocalDate?, bis: LocalDate?) {
        f.writeText(Zeilen.schreib(mapOf("titel" to titel, "von" to von?.toString(), "bis" to bis?.toString())))
    }

    private fun frei(stamm: String): String {
        if (!File(dir, "$stamm.pdf").exists()) return stamm
        var n = 2
        while (File(dir, "$stamm ($n).pdf").exists()) n++
        return "$stamm ($n)"
    }

    companion object {
        /**
         * A file name stem: ASCII only (the title with its umlauts is kept in
         * the text file), no path parts, no leading dot, at most 60 characters.
         */
        fun sicher(name: String): String =
            name.replace(Regex("""[^A-Za-z0-9 ._()-]+"""), "_")
                .trimStart('.', ' ', '_').trim().take(60).trimEnd('.', ' ')
                .ifBlank { "Billett" }
    }
}
