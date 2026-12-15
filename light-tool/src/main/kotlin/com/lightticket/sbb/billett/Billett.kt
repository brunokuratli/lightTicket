package com.lightticket.sbb.billett

import com.lightticket.sbb.ticket.FileKind
import java.time.LocalDate

/** How a ticket file reached the phone. */
enum class Quelle {
    /** Fetched with a pickup code (Billett-Schleuse), kept in the tool's private storage. */
    SCHLEUSE,
    /** Uploaded from a computer with the Tool Manager (files/shared/billette). */
    COMPUTER,
}

/**
 * One ticket on the phone: always the original file (PDF, or an image of the
 * code), plus what the tool knows about when it is valid.
 */
data class Billett(
    val quelle: Quelle,
    /** File name inside its folder; together with [quelle] the identity. */
    val datei: String,
    val art: FileKind,
    val titel: String,
    /** First and last day of validity; null until the traveller has said when they travel. */
    val von: LocalDate?,
    val bis: LocalDate?,
    val geaendert: Long,
) {
    val schluessel: String get() = "${quelle.name}/$datei"
}

enum class Lage { HEUTE, KOMMT, OHNE_TAG, VORBEI }

/** The tickets sorted the way the Tickets tab shows them. */
class Regal(
    val heute: List<Billett>,
    val kommend: List<Billett>,
    val ohneTag: List<Billett>,
    val vorbei: List<Billett>,
) {
    val leer: Boolean get() = heute.isEmpty() && kommend.isEmpty() && ohneTag.isEmpty() && vorbei.isEmpty()

    companion object {
        fun lage(b: Billett, heute: LocalDate): Lage {
            val von = b.von ?: return Lage.OHNE_TAG
            val bis = b.bis ?: von
            return when {
                bis.isBefore(heute) -> Lage.VORBEI
                von.isAfter(heute) -> Lage.KOMMT
                else -> Lage.HEUTE
            }
        }

        fun ordne(alle: List<Billett>, heute: LocalDate): Regal {
            val nach = alle.groupBy { lage(it, heute) }
            return Regal(
                heute = nach[Lage.HEUTE].orEmpty().sortedWith(compareBy<Billett> { it.bis ?: it.von }.thenBy { it.titel }),
                kommend = nach[Lage.KOMMT].orEmpty().sortedWith(compareBy<Billett> { it.von }.thenBy { it.titel }),
                ohneTag = nach[Lage.OHNE_TAG].orEmpty().sortedByDescending { it.geaendert },
                vorbei = nach[Lage.VORBEI].orEmpty().sortedByDescending { it.bis ?: it.von },
            )
        }

        /** One line under the title: «Heute gültig», «Gültig Fr 18.12.2026 (in 2 Tagen)», … */
        fun gueltig(b: Billett, heute: LocalDate): String {
            val von = b.von ?: return "Reisetag fehlt"
            val bis = b.bis ?: von
            val spanne = if (bis == von) Datum.zeige(von) else "${Datum.kurz(von)} bis ${Datum.zeige(bis)}"
            return when (lage(b, heute)) {
                Lage.HEUTE -> if (bis == von) "Heute gültig" else "Heute gültig (bis ${Datum.zeige(bis)})"
                Lage.KOMMT -> "Gültig $spanne (${Datum.abstand(von, heute)})"
                Lage.VORBEI -> "Abgelaufen ($spanne)"
                Lage.OHNE_TAG -> "Reisetag fehlt"
            }
        }
    }
}
