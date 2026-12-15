# Billett-Teil neu: Vorzeigen und Billett-Schleuse

Stand 16.12.2026. Umsetzung der Etappen 1 und 2 aus dem Konzept
«SBB Light: Billett neu gedacht» (https://claude.ai/artifact/PoSCjRmkcouYgA5A3EreMW).
Auslöser war Brunos Rückmeldung nach dem ersten Lauf auf dem Gerät: Der
Ticket-Teil sei «unbrauchbar, wir müssen kreativer werden».

## Was neu ist

**Im Light-Tool (Reiter Tickets, Version 0.3.0)**

- **Heute zuoberst.** Ein Billett, das heute gilt, steht als grosse Karte oben
  mit einem Knopf «Zeigen». Gilt heute eines, öffnet das Tool direkt im Reiter
  Tickets.
- **Billett holen.** Code von `perron.okura.ch/s` scannen oder tippen; das
  Billett wird geholt, auf dem Telefon entschlüsselt und bleibt nur dort.
- **Reisetag.** Jedes Billett kennt seinen Tag (aus der Schleuse, sonst über
  «Reisetag» nachgetragen). Daraus entstehen die Gruppen Kommend, Ohne
  Reisetag und Abgelaufen mit «Alle löschen».
- **Kontrollansicht.** Wie bisher «QR gross» und «Ganze Seite», neu mit
  Gültigkeit im Kopf, Hinweis auf Ausweis und SwissPass und «Nächstes», wenn
  heute mehrere Billette gelten (Hin- und Rückfahrt).
- **SwissPass-Merkzettel.** Von Hand notiert: welches Abo, bis wann. Erinnert
  beim Billett des Tages an die Karte und warnt 30 Tage vor Ablauf.
- **Wegweiser.** «Wie komme ich zu einem Billett?» nach Lage: am Bahnhof, zu
  Hause, unterwegs mit Hilfe, bei der Kontrolle.

**Als Webseite mit Zwischenlager:** `schleuse/` (siehe `schleuse/README.md`).

## Was gleich bleibt

- Tool Manager («Billette») und Barcode-Bild aus dem Album gehen weiter.
- Immer das Original: Seiten und QR-Ausschnitt kommen aus dem PDF
  (`ticket/PdfPages.kt`, `ticket/QrCrop.kt`), nichts wird neu gezeichnet.
- Kein Konto, keine SwissPass-Anmeldung, kein Kauf.

## Aufbau im Tool

| Datei | Inhalt |
|---|---|
| `BillettScreen.kt` | Oberfläche: Bereich im Reiter Tickets und die Vollbild-Ebenen |
| `BillettModel.kt` | Zustand: Liste, Abholen, Kontrollansicht, Merkzettel |
| `schleuse/Abholcode.kt` | Code lesen und anzeigen |
| `schleuse/SchleusePaket.kt` | Ableiten und entschlüsseln (`javax.crypto`) |
| `schleuse/SchleuseApi.kt` | Paket holen und Empfang bestätigen |
| `billett/BillettAblage.kt` | Geholte Billette und Reisetage im privaten Speicher |
| `billett/Billett.kt` | Billett, Einordnung nach Tag (`Regal`) |
| `billett/Datum.kt`, `Zeilen.kt` | Datum lesen und zeigen, kleines Textformat |
| `billett/Merkzettel.kt` | SwissPass-Merkzettel |
| `billett/Wegweiser.kt` | Texte des Wegweisers |

Alles ausser Oberfläche und Zustand ist ohne Android geschrieben und hat
Unit-Tests (`src/test/kotlin/.../schleuse`, `.../billett`).

## Ungeprüft (braucht das Gerät)

- Kamera-Scanner des SDK auf LightOS (`LightQrCodeScanner`, Berechtigung CAMERA).
- PBKDF2 und AES-GCM auf LightOS (auf der JVM geprüft, dort gleich wie im Browser).
- `PdfRenderer` und Lesbarkeit des Codes am Kontrollgerät (wie bisher, `docs/FELDTEST.md`).
- Tippen des 16-stelligen Codes auf der Light-Phone-Tastatur.

## Quellen des Wegweisers

Die Aussagen zu «auf SwissPass laden» (nur am SBB-Automaten, seit 15.9.2025),
zur ZVV-App und zu öV Plus (Billett auf den SwissPass einer anderen Person)
stammen aus der Recherche vom 14.12.2026; die Belege stehen im Abschnitt
«Quellen» des Konzepts. Sie können sich ändern, darum trägt der Wegweiser
einen Stand.

## Bewusst nicht in diesem Schritt

- Reisemodus mit Erinnerung vor der Abfahrt (Etappe 3, SDK-Mitteilungen).
- Weiterleitungsadresse und Konto (PR 13); deren Billette würden in derselben
  Ablage landen.
- Name und Kopfzeile «Perron» im Tool: kommt mit PR 13, hier nicht doppelt.
