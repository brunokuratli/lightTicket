package com.lightticket.sbb

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.lightticket.sbb.billett.Billett
import com.lightticket.sbb.billett.BillettAblage
import com.lightticket.sbb.billett.Merkzettel
import com.lightticket.sbb.billett.MerkzettelAblage
import com.lightticket.sbb.billett.Quelle
import com.lightticket.sbb.billett.Regal
import com.lightticket.sbb.schleuse.Abholcode
import com.lightticket.sbb.schleuse.PaketFehler
import com.lightticket.sbb.schleuse.SchleuseApi
import com.lightticket.sbb.schleuse.SchleuseFehler
import com.lightticket.sbb.schleuse.SchleusePaket
import com.lightticket.sbb.ticket.FileKind
import com.lightticket.sbb.ticket.PdfPages
import com.lightticket.sbb.ticket.SharedTickets
import com.thelightphone.sdk.LightFileShare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** A ticket opened for a control: the original pages, and the code cut out of them. */
sealed interface Kontrolle {
    val billett: Billett
    /** [token] tells two loads apart even if they are of the same ticket. */
    data class Laedt(override val billett: Billett, val token: Long) : Kontrolle
    data class Fehler(override val billett: Billett, val text: String) : Kontrolle
    class Bereit(
        override val billett: Billett,
        val pages: List<ImageBitmap>,
        val qr: ImageBitmap?,
        val pageCount: Int,
        /** true: [qr] is cut out of an image's own pixels (enlarge without smoothing). */
        val qrIsCutOut: Boolean,
    ) : Kontrolle
}

/** The steps of «Billett holen». */
sealed interface Holen {
    /** Waiting for a code (scanned or typed). */
    data object Bereit : Holen
    data class Laeuft(val schritt: String) : Holen
    data class Fehler(val text: String) : Holen
    data class Da(val billett: Billett) : Holen
}

/**
 * State of the ticket part of the Tickets tab: the tickets on the phone
 * (fetched with a pickup code, or uploaded with the Tool Manager), the
 * pickup itself, the control view and the SwissPass note.
 *
 * Kept apart from [HomeScreenViewModel] so the timetable code and the ticket
 * code do not get in each other's way. Lives in the view model's scope.
 */
class BillettModel(
    private val filesDir: File,
    private val fileShare: LightFileShare,
    private val scope: CoroutineScope,
    private val heute: () -> LocalDate = { LocalDate.now() },
) {
    private val ablage = BillettAblage(filesDir)
    private val merkAblage = MerkzettelAblage(filesDir)

    private val _regal = MutableStateFlow(Regal(emptyList(), emptyList(), emptyList(), emptyList()))
    val regal: StateFlow<Regal> = _regal.asStateFlow()

    /** The day [regal] was sorted for. */
    private val _tag = MutableStateFlow(heute())
    val tag: StateFlow<LocalDate> = _tag.asStateFlow()

    private val _merkzettel = MutableStateFlow(Merkzettel())
    val merkzettel: StateFlow<Merkzettel> = _merkzettel.asStateFlow()

    /** null: the pickup screen is closed. */
    private val _holen = MutableStateFlow<Holen?>(null)
    val holen: StateFlow<Holen?> = _holen.asStateFlow()

    private val _kontrolle = MutableStateFlow<Kontrolle?>(null)
    val kontrolle: StateFlow<Kontrolle?> = _kontrolle.asStateFlow()

    private val _meldung = MutableStateFlow<String?>(null)
    /** Last error of a list action (delete, set day), shown until dismissed. */
    val meldung: StateFlow<String?> = _meldung.asStateFlow()
    fun meldungGelesen() { _meldung.value = null }

    private val _wegweiser = MutableStateFlow(false)
    /** «Wie komme ich zu einem Billett?» is open. */
    val wegweiser: StateFlow<Boolean> = _wegweiser.asStateFlow()
    fun zeigeWegweiser(offen: Boolean) { _wegweiser.value = offen }

    /* ---------------- list ---------------- */

    /** Reads the tickets again. [danach] runs once with the fresh list (used at start). */
    fun lade(danach: ((Regal) -> Unit)? = null) {
        scope.launch {
            val tag = heute()
            val (regal, zettel) = withContext(Dispatchers.IO) {
                val shared = try {
                    SharedTickets.from(
                        fileShare.list(ToolEntryPoint.TICKET_DIR)
                            .map { Triple(it.name, it.isFile, it.lastModified.toEpochMilliseconds()) },
                    )
                } catch (_: Exception) {
                    null // folder not created yet, or not readable right now
                }
                try { ablage.raeumeAuf(shared?.map { it.name }) } catch (_: Exception) { /* next time */ }
                Regal.ordne(ablage.liste() + ablage.ausComputer(shared.orEmpty()), tag) to merkAblage.lies()
            }
            _tag.value = tag
            _regal.value = regal
            _merkzettel.value = zettel
            danach?.invoke(regal)
        }
    }

    fun setzeTag(b: Billett, von: LocalDate?, bis: LocalDate?) = aendere("Reisetag nicht gespeichert") {
        ablage.merkeTag(b, von, bis)
    }

    fun loesche(b: Billett) = aendere("Löschen fehlgeschlagen") { entferne(b) }

    fun loescheVorbei() {
        val alte = _regal.value.vorbei
        aendere("Löschen fehlgeschlagen") { alte.forEach { entferne(it) } }
    }

    private fun entferne(b: Billett) {
        if (b.quelle == Quelle.COMPUTER) fileShare.delete("${ToolEntryPoint.TICKET_DIR}/${b.datei}")
        ablage.loesche(b)
    }

    private fun aendere(fehler: String, block: () -> Unit) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: Exception) {
                _meldung.value = "$fehler (${e.message ?: "unbekannter Fehler"})."
            }
            lade()
        }
    }

    fun speichereMerkzettel(m: Merkzettel) {
        _merkzettel.value = m
        scope.launch {
            try {
                withContext(Dispatchers.IO) { merkAblage.schreib(m) }
            } catch (e: Exception) {
                _meldung.value = "Merkzettel nicht gespeichert (${e.message ?: "unbekannter Fehler"})."
            }
        }
    }

    /* ---------------- pickup ---------------- */

    private var holJob: Job? = null

    fun oeffneHolen() { _holen.value = Holen.Bereit }

    fun schliesseHolen() {
        holJob?.cancel()
        _holen.value = null
    }

    /** [gescannt]: the text came from the camera, so the hint talks about the slip, not about typing. */
    fun hole(eingabe: String, gescannt: Boolean = false) {
        val code = Abholcode.lese(eingabe)
        if (code == null) {
            _holen.value = Holen.Fehler(
                if (gescannt) "Das war kein Abholschein. Bitte den Code von ${SchleuseApi.SEITE} scannen."
                else "Der Code hat 16 Zeichen, zum Beispiel K7QM-2R9D-XA4T-HP3W.",
            )
            return
        }
        holJob?.cancel()
        _holen.value = Holen.Laeuft("Schlüssel wird berechnet …")
        holJob = scope.launch {
            _holen.value = try {
                val schluessel = withContext(Dispatchers.Default) { SchleusePaket.ableiten(code) }
                _holen.value = Holen.Laeuft("Billett wird geholt …")
                val roh = SchleuseApi.hole(schluessel.id)
                val billett = withContext(Dispatchers.IO) {
                    ablage.nimm(SchleusePaket.oeffnen(schluessel.key, roh))
                }
                if (billett == null) {
                    Holen.Fehler("Das Paket enthält kein Billett-PDF.")
                } else {
                    // only now: the ticket is safely on the phone
                    SchleuseApi.bestaetige(schluessel.id)
                    lade()
                    Holen.Da(billett)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SchleuseFehler) {
                Holen.Fehler(
                    if (e.art == SchleuseFehler.Art.NICHT_DA) {
                        "Unter diesem Code liegt kein Billett. Ein Code gilt 48 Stunden und nur einmal."
                    } else {
                        e.message ?: "Die Schleuse antwortet nicht."
                    },
                )
            } catch (e: PaketFehler) {
                Holen.Fehler(e.message ?: "Das Paket lässt sich nicht öffnen.")
            } catch (e: OutOfMemoryError) {
                Holen.Fehler("Das Paket ist zu gross für dieses Telefon.")
            } catch (e: Exception) {
                Holen.Fehler("Kein Netz oder ${SchleuseApi.SEITE} nicht erreichbar (${e.message ?: "Fehler"}).")
            }
        }
    }

    /* ---------------- control view ---------------- */

    private var zeigeJob: Job? = null
    private var zeigeToken = 0L

    fun zeige(b: Billett) {
        zeigeJob?.cancel() // an older, slower load must not end up on screen
        val laedt = Kontrolle.Laedt(b, ++zeigeToken)
        _kontrolle.value = laedt
        zeigeJob = scope.launch {
            val ergebnis = withContext(Dispatchers.IO) {
                try {
                    rendere(b)
                } catch (e: OutOfMemoryError) {
                    Kontrolle.Fehler(b, "Das Billett ist zu gross zum Anzeigen.")
                } catch (e: Exception) {
                    Kontrolle.Fehler(b, "Billett nicht lesbar (${e.message ?: "unbekannter Fehler"}).")
                }
            }
            // only if the user has not closed or switched meanwhile
            if (_kontrolle.value == laedt) _kontrolle.value = ergebnis
        }
    }

    /** The next of today's tickets (outward and return, or a connecting ticket). */
    fun zeigeNaechstes() {
        val liste = _regal.value.heute
        val jetzt = _kontrolle.value?.billett ?: return
        if (liste.size < 2) return
        val i = liste.indexOfFirst { it.schluessel == jetzt.schluessel }
        zeige(liste[(i + 1) % liste.size])
    }

    fun schliesseKontrolle() {
        zeigeJob?.cancel()
        _kontrolle.value = null
    }

    private fun rendere(b: Billett): Kontrolle {
        val pfad = "${ToolEntryPoint.TICKET_DIR}/${b.datei}"
        return when (b.art) {
            FileKind.PDF -> when (b.quelle) {
                Quelle.SCHLEUSE -> {
                    val datei = ablage.datei(b) ?: return Kontrolle.Fehler(b, "Datei nicht mehr vorhanden.")
                    seiten(b, datei)
                }
                Quelle.COMPUTER -> {
                    // PdfRenderer needs a seekable file; copy into private storage first
                    // (own file per load, so two loads never share one)
                    val tmp = File.createTempFile("show", ".pdf", File(filesDir, "render").apply { mkdirs() })
                    try {
                        fileShare.readStream(pfad) { input -> tmp.outputStream().use { input.copyTo(it) } }
                            ?: return Kontrolle.Fehler(b, "Datei nicht mehr vorhanden.")
                        seiten(b, tmp)
                    } finally {
                        tmp.delete()
                    }
                }
            }
            FileKind.IMAGE -> {
                val bmp = PdfPages.decodeImage { read -> fileShare.readStream(pfad, read) }
                    ?: return Kontrolle.Fehler(b, "Bild nicht lesbar.")
                val qr = PdfPages.imageQr(bmp)
                Kontrolle.Bereit(b, listOf(bmp.asImageBitmap()), qr?.asImageBitmap(), 1, qrIsCutOut = true)
            }
        }
    }

    private fun seiten(b: Billett, datei: File): Kontrolle {
        val r = PdfPages.render(datei)
        if (r.pages.isEmpty()) return Kontrolle.Fehler(b, "PDF ohne Seiten.")
        return Kontrolle.Bereit(b, r.pages.map { it.asImageBitmap() }, r.qr?.asImageBitmap(), r.pageCount, qrIsCutOut = false)
    }
}
