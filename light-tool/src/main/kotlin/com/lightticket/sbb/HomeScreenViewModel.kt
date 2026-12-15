package com.lightticket.sbb

import androidx.lifecycle.viewModelScope
import com.lightticket.sbb.data.Connection
import com.lightticket.sbb.data.Departure
import com.lightticket.sbb.data.Ticket
import com.lightticket.sbb.data.TicketStore
import com.lightticket.sbb.data.TransportApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.lightticket.sbb.data.PortalApi
import com.lightticket.sbb.data.PortalException
import com.lightticket.sbb.ticket.FileKind
import com.lightticket.sbb.ticket.PortalInbox
import com.lightticket.sbb.ticket.Source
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

/** Portal pickup state for the Tickets tab. */
data class PortalState(
    val signedIn: Boolean = false,
    val busy: Boolean = false,
    /** Last result or error, shown under the portal buttons. */
    val message: String? = null,
)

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
    private val inbox = PortalInbox(filesDir)

    private val _portal = MutableStateFlow(PortalState(signedIn = inbox.token != null))
    val portal: StateFlow<PortalState> = _portal.asStateFlow()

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
        inbox.cleanParts()
        // first value at once, then again after every Tool Manager upload/delete
        viewModelScope.launch { ToolEntryPoint.updates.collect { refreshShared() } }
    }

    fun refreshShared() {
        viewModelScope.launch {
            _shared.value = withContext(Dispatchers.IO) {
                val fromToolManager = try {
                    SharedTickets.from(
                        fileShare.list(ToolEntryPoint.TICKET_DIR)
                            .map { Triple(it.name, it.isFile, it.lastModified.toEpochMilliseconds()) },
                    )
                } catch (_: Exception) {
                    emptyList() // folder not created yet
                }
                (fromToolManager + inbox.list()).sortedByDescending { it.lastModifiedMillis }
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
                    if (t.source == Source.PORTAL) {
                        val f = inbox.file(t.name) ?: return Shown.Failed(t.title, "Datei nicht mehr vorhanden.")
                        f.copyTo(tmp, overwrite = true)
                    } else {
                        fileShare.readStream(path) { input -> tmp.outputStream().use { input.copyTo(it) } }
                            ?: return Shown.Failed(t.title, "Datei nicht mehr vorhanden.")
                    }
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
                try {
                    if (t.source == Source.PORTAL) inbox.delete(t.name)
                    else fileShare.delete("${ToolEntryPoint.TICKET_DIR}/${t.name}")
                } catch (_: Exception) { false }
            }
            refreshShared()
        }
    }

    /* ---------------- Portal ---------------- */

    /** Portal login; only the device token is kept, never the password. */
    fun portalLogin(email: String, password: String) {
        if (email.isBlank() || password.isBlank() || _portal.value.busy) return
        _portal.value = _portal.value.copy(busy = true, message = null)
        viewModelScope.launch {
            _portal.value = try {
                val token = PortalApi.login(email, password, "Light Phone")
                withContext(Dispatchers.IO) { inbox.token = token }
                PortalState(signedIn = true, message = "Angemeldet.")
            } catch (e: Exception) {
                PortalState(signedIn = false, message = e.message ?: "Anmeldung fehlgeschlagen.")
            }
            if (_portal.value.signedIn) fetchFromPortal()
        }
    }

    fun portalLogout() {
        val token = inbox.token
        viewModelScope.launch {
            withContext(Dispatchers.IO) { inbox.token = null }
            _portal.value = PortalState(signedIn = false, message = "Abgemeldet. Abgeholte Billette bleiben auf dem Telefon.")
            if (token != null) try { PortalApi.logout(token) } catch (_: Exception) { /* offline: egal */ }
        }
    }

    /** Fetches all waiting tickets: download → check → store → delete in the portal. */
    fun fetchFromPortal() {
        val token = inbox.token ?: return
        if (_portal.value.busy) return
        _portal.value = _portal.value.copy(busy = true, message = "Billette werden abgeholt …")
        viewModelScope.launch {
            val message = try {
                var n = 0
                for (t in PortalApi.list(token)) {
                    val part = withContext(Dispatchers.IO) { inbox.partFile() }
                    try {
                        PortalApi.download(token, t.id, part)
                    } catch (e: Exception) {
                        withContext(Dispatchers.IO) { part.delete() }
                        throw e
                    }
                    val saved = withContext(Dispatchers.IO) { inbox.accept(part, t.name) }
                    if (saved != null) {
                        PortalApi.delete(token, t.id)
                        n++
                    }
                }
                when (n) {
                    0 -> "Keine neuen Billette."
                    1 -> "1 Billett abgeholt."
                    else -> "$n Billette abgeholt."
                }
            } catch (e: PortalException) {
                if (e.status == 401) {
                    withContext(Dispatchers.IO) { inbox.token = null }
                    _portal.value = PortalState(signedIn = false, message = "Bitte neu anmelden.")
                    refreshShared()
                    return@launch
                }
                e.message ?: "Abholen fehlgeschlagen."
            } catch (e: Exception) {
                "Kein Netz oder perron.okura.ch nicht erreichbar (${e.message ?: "Fehler"})."
            }
            _portal.value = PortalState(signedIn = true, message = message)
            refreshShared()
        }
    }

    fun selectTab(t: Tab) { _tab.value = t }

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
    fun now(): String = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date())

    fun searchConnections(from: String, to: String, date: String, time: String, isArrival: Boolean) {
        if (from.isBlank() || to.isBlank()) return
        _connections.value = Load.Loading
        viewModelScope.launch {
            _connections.value = try {
                Load.Ok(TransportApi.connections(from, to, date, time, isArrival))
            } catch (e: Exception) {
                Load.Err(e.message ?: "Fehler")
            }
        }
    }

    fun loadBoard(station: String) {
        if (station.isBlank()) return
        _board.value = Load.Loading
        viewModelScope.launch {
            _board.value = try {
                Load.Ok(TransportApi.stationboard(station))
            } catch (e: Exception) {
                Load.Err(e.message ?: "Fehler")
            }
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
