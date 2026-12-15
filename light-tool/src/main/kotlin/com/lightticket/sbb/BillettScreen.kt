package com.lightticket.sbb

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lightticket.sbb.billett.Billett
import com.lightticket.sbb.billett.Datum
import com.lightticket.sbb.billett.Merkzettel
import com.lightticket.sbb.billett.Quelle
import com.lightticket.sbb.billett.Regal
import com.lightticket.sbb.billett.Wegweiser
import com.lightticket.sbb.schleuse.Abholcode
import com.lightticket.sbb.schleuse.SchleuseApi
import com.lightticket.sbb.ticket.FileKind
import com.thelightphone.sdk.LightQrCodeScanner
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import java.time.LocalDate

/*
 * The ticket part of the Tickets tab: what is valid today on top, «Billett
 * holen» (pickup with a code from perron.okura.ch/s), the tickets on the
 * phone sorted by day, and the SwissPass note. The full-screen layers
 * (control view, pickup, guide) are in [BillettEbenen].
 */

/** Emits its rows into the Tickets tab's column. */
@Composable
internal fun BillettBereich(m: BillettModel) {
    val regal by m.regal.collectAsState()
    val tag by m.tag.collectAsState()
    val zettel by m.merkzettel.collectAsState()
    val meldung by m.meldung.collectAsState()
    var tagFuer by remember { mutableStateOf<Billett?>(null) }
    var loeschen by remember { mutableStateOf<Billett?>(null) }
    var alteLoeschen by remember { mutableStateOf(false) }
    var zettelOffen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { m.lade() }

    meldung?.let { text ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = m::meldungGelesen) { Text("OK") }
        }
    }

    if (regal.heute.isEmpty()) {
        val naechstes = regal.kommend.firstOrNull()
        Text(
            when {
                regal.leer -> "Noch kein Billett auf dem Telefon."
                naechstes?.von != null -> "Heute kein Billett. Das nächste: ${naechstes.titel}, ${Datum.abstand(naechstes.von, tag)}."
                else -> "Heute kein Billett."
            },
            style = muted(),
        )
    } else {
        regal.heute.forEach { b ->
            BillettKarte(b, tag, heute = true, onZeigen = { m.zeige(b) }, onTag = { tagFuer = b }, onLoeschen = { loeschen = b })
        }
        if (!zettel.leer) Text("Dazu die SwissPass-Karte: ${zettel.zeile(tag)}.", style = muted())
    }

    PrimaryButton("Billett holen") { m.oeffneHolen() }
    OutlinedButton(
        onClick = { m.zeigeWegweiser(true) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(4.dp),
    ) { Text("Wie komme ich zu einem Billett?") }

    BillettListe("Kommend", regal.kommend, tag, m, onTag = { tagFuer = it }, onLoeschen = { loeschen = it })
    BillettListe("Ohne Reisetag", regal.ohneTag, tag, m, onTag = { tagFuer = it }, onLoeschen = { loeschen = it })
    if (regal.vorbei.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Abgelaufen", Modifier.weight(1f), fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { alteLoeschen = true }) { Text("Alle löschen") }
        }
        BillettListe(null, regal.vorbei, tag, m, onTag = { tagFuer = it }, onLoeschen = { loeschen = it })
    }

    Text("SwissPass-Merkzettel", fontWeight = FontWeight.Bold)
    Card {
        if (zettel.leer) {
            Text(
                "Welches Abo ist auf deiner SwissPass-Karte, und bis wann? Der Merkzettel erinnert dich daran, " +
                    "die Karte mitzunehmen und das Abo rechtzeitig zu erneuern.",
                style = muted(),
            )
        } else {
            Text(zettel.zeile(tag), fontWeight = if (zettel.warnt(tag)) FontWeight.Bold else FontWeight.Normal, fontSize = 18.sp)
            if (zettel.notiz.isNotBlank()) Text(zettel.notiz, style = muted())
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { zettelOffen = true }) { Text(if (zettel.leer) "Merkzettel anlegen" else "Ändern") }
    }

    tagFuer?.let { b ->
        TagDialog(b, tag, onDismiss = { tagFuer = null }) { von, bis ->
            m.setzeTag(b, von, bis)
            tagFuer = null
        }
    }
    loeschen?.let { b ->
        AlertDialog(
            onDismissRequest = { loeschen = null },
            confirmButton = { Button(onClick = { m.loesche(b); loeschen = null }) { Text("Löschen") } },
            dismissButton = { OutlinedButton(onClick = { loeschen = null }) { Text("Abbrechen") } },
            title = { Text("Billett löschen?") },
            text = { Text("«${b.titel}» wird vom Telefon gelöscht.") },
        )
    }
    if (alteLoeschen) {
        AlertDialog(
            onDismissRequest = { alteLoeschen = false },
            confirmButton = { Button(onClick = { m.loescheVorbei(); alteLoeschen = false }) { Text("Löschen") } },
            dismissButton = { OutlinedButton(onClick = { alteLoeschen = false }) { Text("Abbrechen") } },
            title = { Text("Abgelaufene Billette löschen?") },
            text = { Text("${regal.vorbei.size} abgelaufene Billette werden vom Telefon gelöscht.") },
        )
    }
    if (zettelOffen) {
        MerkzettelDialog(zettel, tag, onDismiss = { zettelOffen = false }) {
            m.speichereMerkzettel(it)
            zettelOffen = false
        }
    }
}

/** A titled group of ticket cards; nothing at all if the group is empty. */
@Composable
private fun BillettListe(
    titel: String?,
    billette: List<Billett>,
    tag: LocalDate,
    m: BillettModel,
    onTag: (Billett) -> Unit,
    onLoeschen: (Billett) -> Unit,
) {
    if (billette.isNotEmpty()) {
        if (titel != null) Text(titel, fontWeight = FontWeight.Bold)
        billette.forEach { b ->
            BillettKarte(b, tag, heute = false, onZeigen = { m.zeige(b) }, onTag = { onTag(b) }, onLoeschen = { onLoeschen(b) })
        }
    }
}

@Composable
private fun BillettKarte(
    b: Billett,
    tag: LocalDate,
    heute: Boolean,
    onZeigen: () -> Unit,
    onTag: () -> Unit,
    onLoeschen: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .border(if (heute) 4.dp else 2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (heute) Text("HEUTE GÜLTIG", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(
            b.titel,
            fontWeight = FontWeight.Bold,
            fontSize = if (heute) 22.sp else 18.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val herkunft = when (b.quelle) {
            Quelle.SCHLEUSE -> "per Code geholt"
            Quelle.COMPUTER -> if (b.art == FileKind.PDF) "vom Computer" else "Bild vom Computer"
        }
        Text("${Regal.gueltig(b, tag)} · $herkunft", style = muted())
        if (heute) PrimaryButton("Zeigen", onClick = onZeigen)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!heute) PrimaryButton("Zeigen", small = true, onClick = onZeigen)
            OutlinedButton(onClick = onTag) { Text("Reisetag") }
            OutlinedButton(onClick = onLoeschen) { Text("Löschen") }
        }
    }
}

@Composable
private fun TagDialog(b: Billett, tag: LocalDate, onDismiss: () -> Unit, onSave: (LocalDate?, LocalDate?) -> Unit) {
    var von by remember { mutableStateOf(b.von?.let { Datum.eingabe(it) } ?: "") }
    var bis by remember { mutableStateOf(b.bis?.takeIf { it != b.von }?.let { Datum.eingabe(it) } ?: "") }
    var fehler by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = {
                val start = Datum.lies(von, tag)
                val ende = if (bis.isBlank()) null else Datum.lies(bis, tag)
                when {
                    von.isBlank() && bis.isBlank() -> onSave(null, null)
                    start == null -> fehler = "Reisetag nicht verstanden. Beispiel: 18.12. oder 18.12.2026"
                    bis.isNotBlank() && ende == null -> fehler = "«Gültig bis» nicht verstanden. Beispiel: 20.12."
                    ende != null && ende.isBefore(start) -> fehler = "«Gültig bis» liegt vor dem Reisetag."
                    else -> onSave(start, ende)
                }
            }) { Text("Speichern") }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("Abbrechen") } },
        title = { Text("Wann reist du?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(b.titel, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { von = Datum.eingabe(tag); fehler = null }) { Text("Heute") }
                    OutlinedButton(onClick = { von = Datum.eingabe(tag.plusDays(1)); fehler = null }) { Text("Morgen") }
                }
                Field("Reisetag (TT.MM.)", von) { von = it; fehler = null }
                Field("Gültig bis (nur wenn länger)", bis) { bis = it; fehler = null }
                fehler?.let { Text(it, fontWeight = FontWeight.Bold) }
            }
        },
    )
}

@Composable
private fun MerkzettelDialog(zettel: Merkzettel, tag: LocalDate, onDismiss: () -> Unit, onSave: (Merkzettel) -> Unit) {
    var abo by remember { mutableStateOf(zettel.abo) }
    var bis by remember { mutableStateOf(zettel.bis?.let { Datum.eingabe(it) } ?: "") }
    var notiz by remember { mutableStateOf(zettel.notiz) }
    var fehler by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = {
                val ende = if (bis.isBlank()) null else Datum.lies(bis, tag)
                if (bis.isNotBlank() && ende == null) {
                    fehler = "Datum nicht verstanden. Beispiel: 31.03.2027"
                } else {
                    onSave(Merkzettel(abo.trim(), ende, notiz.trim()))
                }
            }) { Text("Speichern") }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("Abbrechen") } },
        title = { Text("SwissPass-Merkzettel") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Nur eine Notiz für dich. Bei der Kontrolle zählt die SwissPass-Karte selbst.", style = muted())
                Field("Abo (z. B. Halbtax, GA)", abo) { abo = it }
                Field("Gültig bis (TT.MM.JJJJ)", bis) { bis = it; fehler = null }
                Field("Notiz", notiz) { notiz = it }
                fehler?.let { Text(it, fontWeight = FontWeight.Bold) }
            }
        },
    )
}

/* ------------------------- full-screen layers ------------------------- */

/** Drawn over the whole tool: guide, pickup, control view (topmost last). */
@Composable
internal fun BillettEbenen(m: BillettModel) {
    val wegweiser by m.wegweiser.collectAsState()
    val holen by m.holen.collectAsState()
    val kontrolle by m.kontrolle.collectAsState()
    if (wegweiser) WegweiserAnsicht { m.zeigeWegweiser(false) }
    holen?.let { HolenAnsicht(it, m) }
    kontrolle?.let { Kontrollansicht(it, m) }
}

@Composable
private fun Kopfzeile(titel: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(titel, Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = onClose) { Text("Schliessen") }
    }
}

@Composable
private fun WegweiserAnsicht(onClose: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Kopfzeile("Wie komme ich zu einem Billett?", onClose)
            Wegweiser.lagen.forEach { lage ->
                Card {
                    Text(lage.titel, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    lage.schritte.forEachIndexed { i, schritt ->
                        Text("${i + 1}. $schritt", Modifier.padding(top = 6.dp))
                    }
                    if (lage.hinweis.isNotBlank()) Text(lage.hinweis, Modifier.padding(top = 8.dp), style = muted())
                }
            }
            Text(Wegweiser.STAND, style = muted())
        }
    }
}

/** «Billett holen»: scan or type the pickup code, then the ticket is fetched and decrypted. */
@Composable
private fun HolenAnsicht(stand: Holen, m: BillettModel) {
    var scannt by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf(TextFieldValue("")) }
    val tag by m.tag.collectAsState()

    if (scannt) {
        CodeScanner(
            onCode = { scannt = false; m.hole(it, gescannt = true) },
            onBack = { scannt = false },
        )
    } else {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Kopfzeile("Billett holen", m::schliesseHolen)
                when (stand) {
                    is Holen.Da -> {
                        Text("Das Billett ist auf dem Telefon.", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Card {
                            Text(stand.billett.titel, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(Regal.gueltig(stand.billett, tag), style = muted())
                        }
                        if (stand.billett.von == null) {
                            Text("Der Reisetag fehlt noch. In der Liste auf «Reisetag» tippen.", style = muted())
                        }
                        PrimaryButton("Zeigen") {
                            m.schliesseHolen()
                            m.zeige(stand.billett)
                        }
                        OutlinedButton(
                            onClick = { code = TextFieldValue(""); m.oeffneHolen() },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(4.dp),
                        ) { Text("Noch eines holen") }
                    }
                    is Holen.Laeuft -> Text(stand.schritt, fontSize = 18.sp)
                    is Holen.Bereit, is Holen.Fehler -> {
                        Text("1. Am Computer oder auf einem Handy ${SchleuseApi.SEITE} öffnen.")
                        Text("2. Dort das Billett-PDF wählen. Es erscheint ein Code.")
                        Text("3. Den Code hier scannen oder tippen.")
                        if (stand is Holen.Fehler) Text(stand.text, fontWeight = FontWeight.Bold)
                        PrimaryButton("Code scannen") { scannt = true }
                        OutlinedTextField(
                            value = code,
                            onValueChange = { neu ->
                                // regroup while typing and keep the cursor at the end
                                val text = Abholcode.beimTippen(neu.text)
                                code = TextFieldValue(text, TextRange(text.length))
                            },
                            label = { Text("Code tippen") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 20.sp),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                keyboardType = KeyboardType.Ascii,
                            ),
                        )
                        PrimaryButton("Holen") { m.hole(code.text) }
                        Text(
                            "Nur ein Billett, das auf dich lautet. Es wird auf diesem Telefon entschlüsselt und bleibt nur hier.",
                            style = muted(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The SDK's camera scanner for the pickup slip. It reports one code per
 * opening; the result is handed on from a LaunchedEffect, as the SDK asks,
 * because the caller then takes the scanner off the screen.
 */
@Composable
private fun CodeScanner(onCode: (String) -> Unit, onBack: () -> Unit) {
    val farben by LightThemeController.colors.collectAsState()
    var gelesen by remember { mutableStateOf<String?>(null) }
    LightTheme(colors = farben) {
        LightQrCodeScanner(
            onScanned = { gelesen = it },
            onBack = onBack,
            modifier = Modifier.background(LightThemeTokens.colors.background),
            title = "Abholschein scannen",
        )
    }
    LaunchedEffect(gelesen) { gelesen?.let(onCode) }
}

/**
 * Full-screen view for the control: «QR gross» shows the cut-out of the
 * original pixels (scaled without smoothing), «Ganze Seite» the rendered
 * pages. Always black on white and the screen stays on. Brightness cannot be
 * set without an Activity window, hence the hint.
 */
@Composable
private fun Kontrollansicht(k: Kontrolle, m: BillettModel) {
    val schwarz = Color.Black
    val grau = Color(0xFF333333)
    val regal by m.regal.collectAsState()
    val tag by m.tag.collectAsState()
    val zettel by m.merkzettel.collectAsState()
    val bereit = k as? Kontrolle.Bereit
    var qrGross by remember(k) { mutableStateOf(bereit?.qr != null) }
    val mehrere = regal.heute.size > 1 && regal.heute.any { it.schluessel == k.billett.schluessel }

    Surface(color = Color.White, modifier = Modifier.fillMaxSize().keepScreenOn()) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        k.billett.titel,
                        color = schwarz,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(Regal.gueltig(k.billett, tag), color = grau, fontSize = 14.sp)
                }
                Wahlknopf("Schliessen", aktiv = false, Modifier, m::schliesseKontrolle)
            }
            when (k) {
                is Kontrolle.Laedt -> Text("Billett wird geladen…", color = schwarz)
                is Kontrolle.Fehler -> Text(k.text, color = schwarz)
                is Kontrolle.Bereit -> {
                    if (k.qr != null || mehrere) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (k.qr != null) {
                                Wahlknopf("QR gross", qrGross, Modifier.weight(1f)) { qrGross = true }
                                Wahlknopf("Ganze Seite", !qrGross, Modifier.weight(1f)) { qrGross = false }
                            }
                            if (mehrere) Wahlknopf("Nächstes", aktiv = false, Modifier.weight(1f), m::zeigeNaechstes)
                        }
                    }
                    Text(
                        "Bildschirm hell stellen. " +
                            if (zettel.leer) "Ausweis bereithalten." else "Ausweis und SwissPass (${zettel.abo.ifBlank { "Karte" }}) bereithalten.",
                        color = grau,
                        fontSize = 14.sp,
                    )
                    if (qrGross && k.qr != null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Image(
                                k.qr,
                                contentDescription = "QR-Code des Billetts",
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                contentScale = ContentScale.Fit,
                                // image: enlarge its own pixels without smoothing;
                                // PDF: already rendered at screen size from the PDF
                                filterQuality = if (k.qrIsCutOut) FilterQuality.None else FilterQuality.Low,
                            )
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            k.pages.forEachIndexed { i, page ->
                                Image(
                                    page,
                                    contentDescription = "Billett, Seite ${i + 1}",
                                    modifier = Modifier.fillMaxWidth().border(1.dp, schwarz),
                                    contentScale = ContentScale.FillWidth,
                                )
                            }
                            if (k.pageCount > k.pages.size) {
                                Text("Gezeigt: ${k.pages.size} von ${k.pageCount} Seiten.", color = schwarz)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A button with fixed black and white, readable on the white control view in both themes. */
@Composable
private fun Wahlknopf(text: String, aktiv: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val schwarz = Color.Black
    val weiss = Color.White
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (aktiv) schwarz else weiss,
            contentColor = if (aktiv) weiss else schwarz,
        ),
        border = androidx.compose.foundation.BorderStroke(2.dp, schwarz),
    ) { Text(text, fontWeight = if (aktiv) FontWeight.Bold else FontWeight.Normal, maxLines = 1) }
}
