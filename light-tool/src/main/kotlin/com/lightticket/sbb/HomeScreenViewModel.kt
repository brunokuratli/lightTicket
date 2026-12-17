package com.lightticket.sbb

import androidx.lifecycle.viewModelScope
import com.lightticket.sbb.data.Connection
import com.lightticket.sbb.data.Departure
import com.lightticket.sbb.data.Station
import com.lightticket.sbb.data.Ticket
import com.lightticket.sbb.data.TicketStore
import com.lightticket.sbb.data.TransportApi
import com.lightticket.sbb.data.unlessCancelled
import com.thelightphone.sdk.LightFileShare
import com.thelightphone.sdk.LightMedia
import com.thelightphone.sdk.LightViewModel
import kotlinx.coroutines.CoroutineScope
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

/** Async result wrapper for the two timetable screens. */
sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String) : Load<Nothing>
}

/**
 * Holds the UI state for the tool (three tabs; the ticket part of the Tickets
 * tab lives in [BillettModel]). A light-sdk [LightViewModel];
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

    private val fahrplan = SearchState<List<Connection>>(viewModelScope)
    val connections: StateFlow<Load<List<Connection>>> = fahrplan.state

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

    /** The ticket part of the Tickets tab (pickup, tickets on the phone, control view). */
    val billette = BillettModel(filesDir, fileShare, viewModelScope)

    init {
        refreshTickets()
        // a ticket valid today: open on the Tickets tab, it is what the user came for
        billette.lade { regal -> if (regal.heute.isNotEmpty()) _tab.value = Tab.TICKETS }
        // again after every Tool Manager upload/delete (the first value arrives at once)
        viewModelScope.launch { ToolEntryPoint.updates.collect { billette.lade() } }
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

    private var boardJob: Job? = null

    /** Starts a connection search; a still running older search is cancelled first. */
    fun searchConnections(from: Station, to: Station, date: String, time: String, isArrival: Boolean) =
        fahrplan.search({ e -> "Fehler: ${e.message ?: "unbekannt"}" }) {
            TransportApi.connections(from.id, to.id, date, time, isArrival)
        }

    /**
     * A new tap on «Verbindungen suchen»: «Laden …» at once (no older result can
     * flash up), then [step] resolves the typed stations in the screen's scope
     * [owner]. If the screen goes away meanwhile, «Laden …» is taken back.
     */
    fun prepareConnectionSearch(owner: CoroutineScope, step: suspend () -> Unit): Job =
        fahrplan.prepare(owner, step)

    /**
     * A tapped suggestion changed a station: a running lookup or search is for the
     * old station, so it is cancelled. A result already on screen stays.
     */
    fun abortConnectionSearch() = fahrplan.abort()

    fun showConnectionError(message: String) = fahrplan.showError(message)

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
