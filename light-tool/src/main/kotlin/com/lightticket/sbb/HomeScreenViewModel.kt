package com.lightticket.sbb

import androidx.lifecycle.viewModelScope
import com.lightticket.sbb.data.Connection
import com.lightticket.sbb.data.Departure
import com.lightticket.sbb.data.Station
import com.lightticket.sbb.data.Ticket
import com.lightticket.sbb.data.TicketStore
import com.lightticket.sbb.data.TransportApi
import com.lightticket.sbb.data.unlessCancelled
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.lightticket.sbb.ticket.FileKind
import com.lightticket.sbb.ticket.PdfPages
import com.lightticket.sbb.ticket.SharedTicket
import com.lightticket.sbb.ticket.SharedTickets
import com.thelightphone.sdk.LightFileShare
import com.thelightphone.sdk.LightMedia
import com.thelightphone.sdk.LightViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Tab { FAHRPLAN, ABFAHRTEN, TICKETS }

/** A ticket from the Tool Manager folder, opened for showing. */
sealed interface Shown {
    val title: String
    /** [token] tells two loads apart even if their titles are equal. */
    data class Loading(override val title: String, val token: Long) : Shown
    data class Failed(override val title: String, val message: String) : Shown
    class Ready(
        override val title: String,
        val pages: List<ImageBitmap>,
        val qr: ImageBitmap?,
        val pageCount: Int,
        /** true: [qr] is cut out of an image's own pixels (enlarge without smoothing). */
        val qrIsCutOut: Boolean,
    ) : Shown
}

/** Async result wrapper for the two timetable screens. */
sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String) : Load<Nothing>
}

/**
 * Holds all UI state for the tool (three tabs). A light-sdk [LightViewModel];
 * it gets the private files dir and the media access from the screen's
 * `lightContext` instead of an Android Context (not allowed in tools).
 */
class HomeScreenViewModel(
    private val filesDir: File,
    private val media: LightMedia,
    private val fileShare: LightFileShare,
) : LightViewModel<Unit>() {

    private val store = TicketStore(filesDir)

    private val _tab = MutableStateFlow(Tab.FAHRPLAN)
    val tab: StateFlow<Tab> = _tab.asStateFlow()

    private val _connections = MutableStateFlow<Load<List<Connection>>>(Load.Idle)
    val connections: StateFlow<Load<List<Connection>>> = _connections.asStateFlow()

    private val _board = MutableStateFlow<Load<Pair<String, List<Departure>>>>(Load.Idle)
    val board: StateFlow<Load<Pair<String, List<Departure>>>> = _board.asStateFlow()

    private val _tickets = MutableStateFlow<List<Ticket>>(emptyList())
    val tickets: StateFlow<List<Ticket>> = _tickets.asStateFlow()

    /** Images from the device album (null = not loaded yet). */
    private val _images = MutableStateFlow<List<LightMedia.Item.Image>?>(null)
    val images: StateFlow<List<LightMedia.Item.Image>?> = _images.asStateFlow()

    /** Last ticket error, shown on the Tickets tab until dismissed. */
    private val _ticketError = MutableStateFlow<String?>(null)
    val ticketError: StateFlow<String?> = _ticketError.asStateFlow()
    fun clearTicketError() { _ticketError.value = null }

    /** Tickets uploaded with the Tool Manager into files/shared/billette. */
    private val _shared = MutableStateFlow<List<SharedTicket>>(emptyList())
    val shared: StateFlow<List<SharedTicket>> = _shared.asStateFlow()

    private val _shown = MutableStateFlow<Shown?>(null)
    val shown: StateFlow<Shown?> = _shown.asStateFlow()

    init {
        refreshTickets()
        // first value at once, then again after every Tool Manager upload/delete
        viewModelScope.launch { ToolEntryPoint.updates.collect { refreshShared() } }
    }

    fun refreshShared() {
        viewModelScope.launch {
            _shared.value = withContext(Dispatchers.IO) {
                try {
                    SharedTickets.from(
                        fileShare.list(ToolEntryPoint.TICKET_DIR)
                            .map { Triple(it.name, it.isFile, it.lastModified.toEpochMilliseconds()) },
                    )
                } catch (_: Exception) {
                    emptyList() // folder not created yet
                }
            }
        }
    }

    private var showJob: Job? = null
    private var showToken = 0L

    fun openShared(t: SharedTicket) {
        showJob?.cancel() // an older, slower load must not end up on screen
        val loading = Shown.Loading(t.title, ++showToken)
        _shown.value = loading
        showJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    loadShared(t)
                } catch (e: OutOfMemoryError) {
                    Shown.Failed(t.title, "Das Billett ist zu gross zum Anzeigen.")
                } catch (e: Exception) {
                    Shown.Failed(t.title, "Billett nicht lesbar (${e.message ?: "unbekannter Fehler"}).")
                }
            }
            // only if the user has not closed or switched meanwhile
            if (_shown.value == loading) _shown.value = result
        }
    }

    private fun loadShared(t: SharedTicket): Shown {
        val path = "${ToolEntryPoint.TICKET_DIR}/${t.name}"
        return when (t.kind) {
            FileKind.PDF -> {
                // PdfRenderer needs a seekable file; copy into private storage first
                // (own file per load, so two loads never share one)
                val tmp = File.createTempFile("show", ".pdf", File(filesDir, "render").apply { mkdirs() })
                try {
                    fileShare.readStream(path) { input -> tmp.outputStream().use { input.copyTo(it) } }
                        ?: return Shown.Failed(t.title, "Datei nicht mehr vorhanden.")
                    val r = PdfPages.render(tmp)
                    if (r.pages.isEmpty()) return Shown.Failed(t.title, "PDF ohne Seiten.")
                    Shown.Ready(t.title, r.pages.map { it.asImageBitmap() }, r.qr?.asImageBitmap(), r.pageCount, qrIsCutOut = false)
                } finally {
                    tmp.delete()
                }
            }
            FileKind.IMAGE -> {
                val bmp = PdfPages.decodeImage { read -> fileShare.readStream(path, read) }
                    ?: return Shown.Failed(t.title, "Bild nicht lesbar.")
                val qr = PdfPages.imageQr(bmp)
                Shown.Ready(t.title, listOf(bmp.asImageBitmap()), qr?.asImageBitmap(), 1, qrIsCutOut = true)
            }
        }
    }

    fun closeShown() {
        showJob?.cancel()
        _shown.value = null
    }

    fun deleteShared(t: SharedTicket) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                try { fileShare.delete("${ToolEntryPoint.TICKET_DIR}/${t.name}") } catch (_: Exception) { false }
            }
            refreshShared()
        }
    }

    fun selectTab(t: Tab) { _tab.value = t }

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
    fun now(): String = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date())

    /**
     * Station suggestions for a typed text; empty on error (offline etc.).
     * A cancelled request is rethrown, never turned into an empty list: an older,
     * cancelled lookup must not overwrite newer suggestions.
     */
    suspend fun suggestStations(query: String): List<Station> =
        unlessCancelled({ TransportApi.locations(query) }) { emptyList() }

    /**
     * Turns a typed text into a station when the user did not tap a suggestion:
     * only an exact name match (or a single hit) counts, so «Genova» never
     * silently becomes «Genève». Otherwise returns an error text for the UI.
     */
    suspend fun resolveStation(label: String, text: String): Result<Station> {
        val q = text.trim()
        if (q.isEmpty()) return Result.failure(IllegalArgumentException("«$label» fehlt."))
        // cancelled, not offline: rethrown, no error text
        val hits = unlessCancelled({ TransportApi.locations(q) }) { e ->
            return Result.failure(IllegalStateException("Keine Verbindung zum Fahrplan (${e.message ?: "Fehler"})."))
        }
        val exact = hits.firstOrNull { it.name.equals(q, ignoreCase = true) }
        return when {
            exact != null -> Result.success(exact)
            hits.size == 1 -> Result.success(hits[0])
            hits.isEmpty() -> Result.failure(IllegalArgumentException(
                "«$q» nicht gefunden. Die Fahrplandaten decken die Schweiz und grosse Bahnhöfe " +
                    "im nahen Ausland ab (z. B. Milano Centrale).",
            ))
            else -> Result.failure(IllegalArgumentException("«$q» ist nicht eindeutig. Bitte einen Ort aus der Liste wählen."))
        }
    }

    private var searchJob: Job? = null
    private var boardJob: Job? = null

    /** Starts a connection search; a still running older search is cancelled first. */
    fun searchConnections(from: Station, to: Station, date: String, time: String, isArrival: Boolean) {
        searchJob?.cancel()
        _connections.value = Load.Loading
        searchJob = viewModelScope.launch {
            _connections.value = unlessCancelled<Load<List<Connection>>>(
                { Load.Ok(TransportApi.connections(from.id, to.id, date, time, isArrival)) },
            ) { e -> Load.Err("Fehler: ${e.message ?: "unbekannt"}") }
        }
    }

    /**
     * A new tap on «Verbindungen suchen»: the search already started by an earlier
     * tap is cancelled and «Laden …» shown at once, so its result cannot flash up
     * while the new station lookup is still running.
     */
    fun beginConnectionSearch() {
        searchJob?.cancel()
        _connections.value = Load.Loading
    }

    /**
     * A tapped suggestion changed a station: a running lookup or search is for the
     * old station, so it is cancelled. A result already on screen stays.
     */
    fun abortConnectionSearch() {
        searchJob?.cancel()
        if (_connections.value == Load.Loading) _connections.value = Load.Idle
    }

    fun showConnectionError(message: String) {
        searchJob?.cancel() // an older search must not replace the error
        _connections.value = Load.Err(message)
    }

    fun showBoardError(message: String) {
        boardJob?.cancel()
        _board.value = Load.Err(message)
    }

    /** Loads a departure board; a still running older load is cancelled first. */
    fun loadBoard(station: Station) {
        boardJob?.cancel()
        _board.value = Load.Loading
        boardJob = viewModelScope.launch {
            _board.value = unlessCancelled<Load<Pair<String, List<Departure>>>>(
                { Load.Ok(TransportApi.stationboard(station)) },
            ) { e -> Load.Err("Fehler: ${e.message ?: "unbekannt"}") }
        }
    }

    /** Lists album images. Needs READ_MEDIA_IMAGES (checked by the UI first). */
    fun loadImages() {
        viewModelScope.launch {
            _images.value = try {
                withContext(Dispatchers.IO) { media.loadImages().items }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    suspend fun decodeImage(item: LightMedia.Item.Image) = media.decodeImage(item)

    fun addTicket(title: String, fromDate: String, toDate: String, note: String, image: LightMedia.Item.Image) {
        viewModelScope.launch {
            _ticketError.value = try {
                val saved = media.readItem(image) { input -> store.add(title, fromDate, toDate, note, input) }
                if (saved == null) "Das Bild ist nicht mehr lesbar. Ticket nicht gespeichert." else null
            } catch (e: Exception) {
                // e.g. storage full, or the image permission was revoked meanwhile
                "Ticket nicht gespeichert (${e.message ?: "unbekannter Fehler"})."
            }
            refreshTickets()
        }
    }

    fun deleteTicket(id: String) {
        viewModelScope.launch {
            try { store.delete(id) } catch (e: Exception) { _ticketError.value = "Löschen fehlgeschlagen (${e.message ?: "unbekannter Fehler"})." }
            refreshTickets()
        }
    }

    private fun refreshTickets() {
        viewModelScope.launch { _tickets.value = store.all() }
    }
}
