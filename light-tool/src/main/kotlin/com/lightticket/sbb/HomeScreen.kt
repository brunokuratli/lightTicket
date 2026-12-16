package com.lightticket.sbb

import android.Manifest
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lightticket.sbb.data.Connection
import com.lightticket.sbb.data.Departure
import com.lightticket.sbb.data.Section
import com.lightticket.sbb.data.Station
import com.lightticket.sbb.data.Stop
import com.lightticket.sbb.data.Ticket
import com.lightticket.sbb.ticket.FileKind
import com.lightticket.sbb.ticket.SharedTicket
import com.lightticket.sbb.ui.SbbLightTheme
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightMedia
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.checkPermission
import com.thelightphone.sdk.rememberPermissionRequestLauncher
import com.thelightphone.sdk.shared.LightServiceMethod
import com.thelightphone.sdk.shared.asKotlinResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalFocusManager

/**
 * Boot screen of the tool. The light-sdk finds it via @InitialScreen (KSP) and
 * renders [Content]. Three tabs — Fahrplan, Abfahrten, Tickets — plus a
 * fullscreen ticket viewer for showing a barcode.
 */
@InitialScreen
class HomeScreen(sealedActivity: SealedLightActivity) :
    LightScreen<Unit, HomeScreenViewModel>(sealedActivity) {

    override val viewModelClass: Class<HomeScreenViewModel>
        get() = HomeScreenViewModel::class.java

    override fun createViewModel(): HomeScreenViewModel =
        HomeScreenViewModel(lightContext.filesDir, lightContext.media, lightContext.fileShare)

    @Composable
    override fun Content() {
        SbbLightApp(viewModel)
    }
}

@Composable
private fun SbbLightApp(vm: HomeScreenViewModel) {
    SbbLightTheme {
        val tab by vm.tab.collectAsState()
        var viewing by remember { mutableStateOf<Ticket?>(null) }

        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Text(
                    "SBB Light",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(16.dp),
                )
                TabRow(tab, vm::selectTab)
                Box(Modifier.weight(1f)) {
                    when (tab) {
                        Tab.FAHRPLAN -> FahrplanScreen(vm)
                        Tab.ABFAHRTEN -> AbfahrtenScreen(vm)
                        Tab.TICKETS -> TicketsScreen(vm, onShow = { viewing = it })
                    }
                }
                if (tab != Tab.TICKETS) {
                    // Quellenangabe für die Fahrplandaten (Konzept, Abschnitt 6.1).
                    Text(
                        "Fahrplandaten: opentransportdata.swiss",
                        style = muted(),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }

        viewing?.let { TicketViewer(it) { viewing = null } }
        val shown by vm.shown.collectAsState()
        shown?.let { SharedTicketViewer(it, vm::closeShown) }
    }
}

@Composable
private fun TabRow(selected: Tab, onSelect: (Tab) -> Unit) {
    val labels = listOf(Tab.FAHRPLAN to "Fahrplan", Tab.ABFAHRTEN to "Abfahrten", Tab.TICKETS to "Tickets")
    Row(Modifier.fillMaxWidth().height(48.dp)) {
        labels.forEach { (t, label) ->
            val active = t == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background)
                    .border(1.dp, MaterialTheme.colorScheme.outline)
                    .clickableTab { onSelect(t) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onBackground,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

/* ------------------------- Fahrplan ------------------------- */
@Composable
private fun FahrplanScreen(vm: HomeScreenViewModel) {
    var fromText by remember { mutableStateOf("") }
    var toText by remember { mutableStateOf("") }
    var from by remember { mutableStateOf<Station?>(null) }
    var to by remember { mutableStateOf<Station?>(null) }
    var date by remember { mutableStateOf(vm.today()) }
    var time by remember { mutableStateOf(vm.now()) }
    var isArrival by remember { mutableStateOf(false) }
    val result by vm.connections.collectAsState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    // a second tap cancels the first one's station lookup, so it cannot start a stale search
    var resolveJob by remember { mutableStateOf<Job?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // a tapped suggestion cancels a running lookup from the button (as in Abfahrten):
        // it would otherwise overwrite the tapped station with the typed text's match
        fun picked(st: Station?) {
            if (st != null) {
                resolveJob?.cancel()
                vm.abortConnectionSearch()
            }
        }
        StationField("Von", vm, fromText, { fromText = it }, from) { from = it; picked(it) }
        StationField("Nach", vm, toText, { toText = it }, to) { to = it; picked(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) { Field("Datum", date) { date = it } }
            Box(Modifier.weight(1f)) { Field("Zeit", time) { time = it } }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (isArrival) "Ankunft" else "Abfahrt", Modifier.weight(1f))
            Switch(checked = isArrival, onCheckedChange = { isArrival = it })
        }
        PrimaryButton("Verbindungen suchen") {
            focus.clearFocus()
            resolveJob?.cancel()
            // also stops a search the earlier tap already started; if this tab is left
            // while the stations are resolved, the ViewModel takes «Laden …» back
            resolveJob = vm.prepareConnectionSearch(scope) {
                val f = from?.let { Result.success(it) } ?: vm.resolveStation("Von", fromText)
                val t = to?.let { Result.success(it) } ?: vm.resolveStation("Nach", toText)
                val fs = f.getOrNull()
                val ts = t.getOrNull()
                if (fs == null || ts == null) {
                    vm.showConnectionError((f.exceptionOrNull() ?: t.exceptionOrNull())?.message ?: "Ort fehlt.")
                    return@prepareConnectionSearch
                }
                from = fs; fromText = fs.name
                to = ts; toText = ts.name
                vm.searchConnections(fs, ts, date.trim(), time.trim(), isArrival)
            }
        }
        LoadContent(result, empty = "Keine Verbindungen gefunden.") { list ->
            list.firstOrNull()?.let { c ->
                if (c.origin.isNotBlank() && c.destination.isNotBlank()) {
                    Text("${c.origin} → ${c.destination}", fontWeight = FontWeight.Bold)
                }
            }
            list.forEach { ConnectionCard(it) }
        }
    }
}

/**
 * Text field with station suggestions from the timetable. Tapping a suggestion
 * fixes the station by its id; typing again clears that choice.
 */
@Composable
private fun StationField(
    label: String,
    vm: HomeScreenViewModel,
    text: String,
    onText: (String) -> Unit,
    picked: Station?,
    onPick: (Station?) -> Unit,
) {
    var suggestions by remember { mutableStateOf<List<Station>>(emptyList()) }
    val focus = LocalFocusManager.current
    LaunchedEffect(text, picked) {
        if (picked != null || text.trim().length < 2) {
            suggestions = emptyList()
        } else {
            delay(300) // wait until typing pauses
            // a newer text cancels this effect; suggestStations then throws instead of
            // returning an empty list, so old results never overwrite newer ones
            suggestions = vm.suggestStations(text)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Field(if (picked != null) "$label ✓" else label, text) {
            onText(it)
            if (picked != null && it != picked.name) onPick(null)
        }
        if (suggestions.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline)) {
                suggestions.forEach { st ->
                    Text(
                        st.name,
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onPick(st)
                                onText(st.name)
                                suggestions = emptyList()
                                focus.clearFocus()
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        fontSize = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(c: Connection) {
    var open by remember(c) { mutableStateOf(false) }
    Card {
        Column(Modifier.fillMaxWidth().clickable { open = !open }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    buildString {
                        append(c.departure)
                        if (c.depDelay > 0) append(" +${c.depDelay}")
                        append(" → ${c.arrival}")
                    },
                    fontSize = 22.sp, fontWeight = FontWeight.Bold,
                )
                Column(horizontalAlignment = Alignment.End) {
                    Text(formatDur(c.durationMin), style = muted())
                    Text("${c.transfers} Umst.", style = muted())
                }
            }
            if (c.platform.isNotBlank()) {
                // same rule as the details: live platform if known, a change is marked
                Text(
                    (if (c.platformChanged) "! ab Gleis " else "ab Gleis ") + c.platform,
                    style = muted(),
                    fontWeight = if (c.platformChanged) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            FlowChips(c.legs.map { it.label })
            Text(
                if (open) "Details schliessen ▲" else "Details ▼",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (open) ConnectionDetails(c.sections)
    }
}

/** Every ride and walk of a connection: line, direction, stops, platforms, transfer time. */
@Composable
private fun ConnectionDetails(sections: List<Section>) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sections.isEmpty()) Text("Keine Details verfügbar.", style = muted())
        var prev: Stop? = null
        sections.forEach { s ->
            if (s.walk) {
                Text(
                    buildString {
                        append("Fussweg")
                        if (s.walkMin > 0) append(" ${s.walkMin} min")
                        if (s.arrival.name.isNotBlank()) append(" bis ${s.arrival.name}")
                    },
                    style = muted(),
                )
                return@forEach
            }
            prev?.let { p ->
                val m = minutesBetween(p, s.departure)
                if (m != null) {
                    Text(
                        if (m < 0) "Anschluss gefährdet" else "Umsteigen in ${s.departure.name}: $m min" + if (m < 4) " (knapp)" else "",
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            var showPasses by remember(s) { mutableStateOf(false) }
            Column(
                Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(s.line)
                    if (s.direction.isNotBlank()) {
                        Text("Richtung ${s.direction}", style = muted(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                StopRow("ab", s.departure)
                if (s.passes.isNotEmpty()) {
                    Text(
                        "${s.passes.size} ${if (s.passes.size == 1) "Zwischenhalt" else "Zwischenhalte"} " +
                            if (showPasses) "▲" else "▼",
                        style = muted(),
                        modifier = Modifier.clickable { showPasses = !showPasses }.padding(vertical = 4.dp),
                    )
                    if (showPasses) s.passes.forEach { StopRow("", it, small = true) }
                }
                StopRow("an", s.arrival)
            }
            prev = s.arrival
        }
    }
}

@Composable
private fun StopRow(kind: String, st: Stop, small: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            buildString { append(st.time); if (st.delay > 0) append(" +${st.delay}") },
            fontWeight = if (small) FontWeight.Normal else FontWeight.Bold,
            fontSize = if (small) 14.sp else 16.sp,
            modifier = Modifier.width(76.dp),
        )
        Text(
            (if (kind.isNotBlank()) "$kind " else "") + st.name,
            Modifier.weight(1f),
            fontSize = if (small) 14.sp else 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!small && st.platform.isNotBlank()) {
            Text(
                (if (st.platformChanged) "! Gl. " else "Gl. ") + st.platform,
                fontWeight = if (st.platformChanged) FontWeight.Bold else FontWeight.Normal,
                fontSize = 16.sp,
            )
        }
    }
}

/** Minutes between an arrival and the next departure, delays included; null if unknown. */
private fun minutesBetween(arr: Stop, dep: Stop): Int? {
    fun mins(t: String): Int? {
        val p = t.split(":")
        if (p.size != 2) return null
        val h = p[0].toIntOrNull() ?: return null
        val m = p[1].toIntOrNull() ?: return null
        return h * 60 + m
    }
    val a = mins(arr.time)?.plus(arr.delay) ?: return null
    val d = mins(dep.time)?.plus(dep.delay) ?: return null
    var diff = d - a
    if (diff < -12 * 60) diff += 24 * 60 // over midnight
    return diff
}

/* ------------------------- Abfahrten ------------------------- */
@Composable
private fun AbfahrtenScreen(vm: HomeScreenViewModel) {
    var text by remember { mutableStateOf("") }
    var station by remember { mutableStateOf<Station?>(null) }
    val result by vm.board.collectAsState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    var resolveJob by remember { mutableStateOf<Job?>(null) }

    fun load(st: Station) { focus.clearFocus(); vm.loadBoard(st) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StationField("Haltestelle", vm, text, { text = it }, station) { st ->
            station = st
            if (st != null) {
                resolveJob?.cancel() // a slower lookup from the button must not win
                load(st) // a tapped suggestion loads the board at once
            }
        }
        PrimaryButton("Abfahrten anzeigen") {
            resolveJob?.cancel()
            resolveJob = scope.launch {
                val st = station ?: vm.resolveStation("Haltestelle", text).getOrElse {
                    vm.showBoardError(it.message ?: "Haltestelle fehlt.")
                    return@launch
                }
                station = st; text = st.name
                load(st)
            }
        }
        LoadContent(result, empty = "Keine Abfahrten gefunden.") { (name, list) ->
            if (name.isNotBlank()) Text(name, fontWeight = FontWeight.Bold)
            LazyColumn(Modifier.fillMaxWidth()) {
                items(list) { DepartureRow(it) }
            }
        }
    }
}

@Composable
private fun DepartureRow(d: Departure) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            buildString { append(d.time); if (d.delay > 0) append(" +${d.delay}") },
            fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(84.dp),
        )
        Chip(d.line)
        Text(d.destination, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (d.platform.isNotBlank()) Text("Gl. ${d.platform}", style = muted())
    }
    HorizontalDivider()
}

/* ------------------------- Tickets ------------------------- */
@Composable
private fun TicketsScreen(vm: HomeScreenViewModel, onShow: (Ticket) -> Unit) {
    val tickets by vm.tickets.collectAsState()
    val ticketError by vm.ticketError.collectAsState()
    var showAdd by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Tickets bleiben nur auf diesem Gerät. Füge den Barcode deines gekauften " +
                "SBB-Tickets als Bild hinzu und zeige ihn dem Kontrollpersonal.",
            style = muted(),
        )
        ticketError?.let { msg ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(msg, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = vm::clearTicketError) { Text("OK") }
            }
        }
        SharedTicketsSection(vm)
        Text("Barcode-Bilder aus dem Album", fontWeight = FontWeight.Bold)
        PrimaryButton("Ticket hinzufügen") { showAdd = true }
        if (tickets.isEmpty()) {
            Text("Noch keine Tickets gespeichert.", style = muted())
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(tickets) { TicketCard(it, onShow) { vm.deleteTicket(it.id) } }
            }
        }
    }

    if (showAdd) {
        AddTicketDialog(
            vm = vm,
            onDismiss = { showAdd = false },
            onSave = { title, from, to, note, image ->
                vm.addTicket(title, from, to, note, image)
                showAdd = false
            },
        )
    }
}

/** Original ticket files uploaded from a computer with the Tool Manager. */
@Composable
private fun SharedTicketsSection(vm: HomeScreenViewModel) {
    val shared by vm.shared.collectAsState()
    var confirmDelete by remember { mutableStateOf<SharedTicket?>(null) }
    LaunchedEffect(Unit) { vm.refreshShared() }

    Text("Billett-PDF vom Computer", fontWeight = FontWeight.Bold)
    if (shared.isEmpty()) {
        Text(
            "Am Computer im selben WLAN den Tool Manager öffnen, «SBB Light» → «Billette» wählen " +
                "und das Billett-PDF hochladen. Es erscheint dann hier.",
            style = muted(),
        )
    }
    shared.forEach { s ->
        Card {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(s.title, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (s.kind == FileKind.PDF) "PDF" else "Bild", style = muted())
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrimaryButton("Zeigen", small = true) { vm.openShared(s) }
                    OutlinedButton(onClick = { confirmDelete = s }) { Text("Löschen") }
                }
            }
        }
    }
    confirmDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            confirmButton = { Button(onClick = { vm.deleteShared(s); confirmDelete = null }) { Text("Löschen") } },
            dismissButton = { OutlinedButton(onClick = { confirmDelete = null }) { Text("Abbrechen") } },
            title = { Text("Billett löschen?") },
            text = { Text("«${s.title}» wird vom Telefon gelöscht.") },
        )
    }
}

@Composable
private fun TicketCard(t: Ticket, onShow: (Ticket) -> Unit, onDelete: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BarcodeThumb(t.imagePath, size = 64)
            Column(Modifier.weight(1f)) {
                Text(t.title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                val dates = listOf(t.fromDate, t.toDate).filter { it.isNotBlank() }.joinToString(" – ")
                if (dates.isNotBlank()) Text(dates, style = muted())
                if (t.note.isNotBlank()) Text(t.note, style = muted(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PrimaryButton("Zeigen", small = true) { onShow(t) }
                OutlinedButton(onClick = onDelete) { Text("Löschen") }
            }
        }
    }
}

@Composable
private fun AddTicketDialog(
    vm: HomeScreenViewModel,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, LightMedia.Item.Image) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var fromDate by remember { mutableStateOf("") }
    var toDate by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<LightMedia.Item.Image?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    val images by vm.images.collectAsState()

    // Bild-Auswahl über lightContext.media (READ_MEDIA_IMAGES). Der Android
    // Photo Picker (androidx.activity) ist im light-sdk gesperrt.
    val permissionLauncher = rememberPermissionRequestLauncher(Manifest.permission.READ_MEDIA_IMAGES)
    val scope = rememberCoroutineScope()

    var pickedBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(picked) {
        pickedBitmap = picked?.let { runCatching { vm.decodeImage(it) }.getOrNull() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(
                enabled = picked != null && title.isNotBlank(),
                onClick = { picked?.let { onSave(title.trim(), fromDate.trim(), toDate.trim(), note.trim(), it) } },
            ) { Text("Speichern") }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("Abbrechen") } },
        title = { Text("Ticket hinzufügen") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Field("Titel", title) { title = it }
                Field("Gültig ab (JJJJ-MM-TT)", fromDate) { fromDate = it }
                Field("Gültig bis (JJJJ-MM-TT)", toDate) { toDate = it }
                Field("Notiz", note) { note = it }
                OutlinedButton(onClick = {
                    scope.launch {
                        val granted = checkPermission(Manifest.permission.READ_MEDIA_IMAGES).asKotlinResult
                            .map { it.permissionResult == LightServiceMethod.GetPermission.Result.Granted }
                            .getOrDefault(false)
                        if (granted) {
                            hint = null
                            choosing = true
                            vm.loadImages()
                        } else {
                            hint = "Zugriff auf Bilder erlauben, dann erneut tippen."
                            permissionLauncher?.launch()
                        }
                    }
                }) { Text(if (picked == null) "Barcode-Bild wählen" else "Bild gewählt ✓") }
                hint?.let { Text(it, style = muted()) }
                if (choosing) {
                    when (val list = images) {
                        null -> Text("Laden…", style = muted())
                        else -> if (list.isEmpty()) {
                            Text("Keine Bilder gefunden.", style = muted())
                        } else {
                            list.take(30).forEach { img ->
                                Text(
                                    img.name,
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { picked = img; choosing = false }
                                        .padding(vertical = 8.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (picked != null) BarcodeThumb(bitmap = pickedBitmap, size = 120)
            }
        },
    )
}

/* ------------------------- Fullscreen viewer ------------------------- */
@Composable
private fun TicketViewer(t: Ticket, onClose: () -> Unit) {
    // Bildschirm bleibt wach, solange der Barcode gezeigt wird (Compose
    // Modifier.keepScreenOn, kein Activity-Zugriff nötig). Helligkeit lässt
    // sich ohne Activity-Fenster nicht setzen: Hinweis im Text.
    // Always light for scannability, regardless of system theme.
    Surface(color = androidx.compose.ui.graphics.Color.White, modifier = Modifier.keepScreenOn()) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(onClick = onClose) { Text("Schliessen", color = androidx.compose.ui.graphics.Color.Black) }
            }
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(t.title, color = androidx.compose.ui.graphics.Color.Black, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                BarcodeThumb(t.imagePath, size = 300)
                Spacer(Modifier.height(12.dp))
                val meta = listOf(
                    listOf(t.fromDate, t.toDate).filter { it.isNotBlank() }.joinToString(" – "),
                    t.note,
                ).filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, color = androidx.compose.ui.graphics.Color(0xFF333333))
            }
        }
    }
}

/**
 * Fullscreen view of an uploaded ticket: «QR gross» shows the cut-out of the
 * original pixels (scaled without smoothing), «Ganze Seite» the rendered pages.
 */
@Composable
private fun SharedTicketViewer(shown: Shown, onClose: () -> Unit) {
    val black = androidx.compose.ui.graphics.Color.Black
    val ready = shown as? Shown.Ready
    var qrMode by remember(shown) { mutableStateOf(ready?.qr != null) }
    Surface(color = androidx.compose.ui.graphics.Color.White, modifier = Modifier.fillMaxSize().keepScreenOn()) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(shown.title, Modifier.weight(1f), color = black, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                OutlinedButton(onClick = onClose) { Text("Schliessen", color = black) }
            }
            when (shown) {
                is Shown.Loading -> Text("Billett wird geladen…", color = black)
                is Shown.Failed -> Text(shown.message, color = black)
                is Shown.Ready -> {
                    if (shown.qr != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ModeButton("QR gross", qrMode, Modifier.weight(1f)) { qrMode = true }
                            ModeButton("Ganze Seite", !qrMode, Modifier.weight(1f)) { qrMode = false }
                        }
                    }
                    Text("Bildschirm hell stellen. Ausweis bereithalten.", color = androidx.compose.ui.graphics.Color(0xFF333333))
                    if (qrMode && shown.qr != null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Image(
                                shown.qr,
                                contentDescription = "QR-Code des Billetts",
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                contentScale = ContentScale.Fit,
                                // image: enlarge its own pixels without smoothing;
                                // PDF: already rendered at screen size from the PDF
                                filterQuality = if (shown.qrIsCutOut) FilterQuality.None else FilterQuality.Low,
                            )
                        }
                    } else {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            shown.pages.forEachIndexed { i, page ->
                                Image(
                                    page,
                                    contentDescription = "Billett, Seite ${i + 1}",
                                    modifier = Modifier.fillMaxWidth().border(1.dp, black),
                                    contentScale = ContentScale.FillWidth,
                                )
                            }
                            if (shown.pageCount > shown.pages.size) {
                                Text("Gezeigt: ${shown.pages.size} von ${shown.pageCount} Seiten.", color = black)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeButton(text: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val black = androidx.compose.ui.graphics.Color.Black
    val white = androidx.compose.ui.graphics.Color.White
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (active) black else white, contentColor = if (active) white else black),
        border = androidx.compose.foundation.BorderStroke(2.dp, black),
    ) { Text(text, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal) }
}

/* ------------------------- shared bits ------------------------- */
@Composable
private fun BarcodeThumb(path: String, size: Int) {
    val bitmap = remember(path) {
        try { BitmapFactory.decodeFile(path)?.asImageBitmap() } catch (_: Exception) { null }
    }
    BarcodeThumb(bitmap = bitmap, size = size)
}

@Composable
private fun BarcodeThumb(bitmap: ImageBitmap?, size: Int) {
    Box(
        Modifier.size(size.dp).background(androidx.compose.ui.graphics.Color.White)
            .border(1.dp, MaterialTheme.colorScheme.outline),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap, contentDescription = "Ticket-Barcode", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            Text("kein Bild", style = muted())
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
    )
}

@Composable
private fun PrimaryButton(text: String, small: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(4.dp),
        modifier = if (small) Modifier else Modifier.fillMaxWidth(),
    ) { Text(text, fontWeight = FontWeight.Bold) }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp)).padding(12.dp),
        content = content,
    )
}

@Composable
private fun Chip(text: String) {
    Text(
        text,
        Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        fontWeight = FontWeight.Bold, fontSize = 14.sp,
    )
}

@Composable
private fun FlowChips(labels: List<String>) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.take(6).forEach { Chip(it) }
    }
}

@Composable
private fun <T> LoadContent(state: Load<T>, empty: String, content: @Composable (T) -> Unit) {
    when (state) {
        is Load.Idle -> Unit
        is Load.Loading -> Text("Laden…", style = muted())
        is Load.Err -> Text(state.message, fontWeight = FontWeight.Bold)
        is Load.Ok -> {
            val v = state.value
            if (v is List<*> && v.isEmpty()) Text(empty, style = muted()) else content(v)
        }
    }
}

@Composable
private fun muted() = LocalTextStyleColorMuted()

/* Small helpers to keep the code above readable. */
@Composable
private fun LocalTextStyleColorMuted() = androidx.compose.ui.text.TextStyle(
    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
    fontSize = 14.sp,
)

private fun formatDur(min: Int): String {
    val h = min / 60
    val m = min % 60
    return if (h > 0) "${h}h ${m.toString().padStart(2, '0')}" else "$m min"
}

private fun Modifier.clickableTab(onClick: () -> Unit): Modifier = this.clickable { onClick() }
