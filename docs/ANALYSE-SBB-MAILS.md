# Analyse: Wie kommt das Billett in der SBB-Kaufbestätigung?

Stand: 08.12.2026, Auftrag OKA-227. Zweck: festlegen, was das Portal aus einer
weitergeleiteten Kaufbestätigung herausnehmen muss.

## Ehrlicher Stand: keine echten Mails geprüft

Der Auftrag verlangt die Analyse von zwei bis drei **echten** SBB-Mails. In
dieser Sitzung war keine erreichbar: kein Postfach angebunden, im Drive keine
Kaufbestätigung, das Resend-Postfach leer. Mails selbst erzeugen hiesse ein
Billett kaufen; das ist ausgeschlossen. Darum:

- Unten steht, was aus **öffentlichen Quellen** belegt ist, und wie das Portal
  jeden möglichen Fall behandelt.
- Die Tests (`portal/test/`) laufen mit **künstlichen** Mails im typischen
  Aufbau, nicht mit echten.
- Für die echte Prüfung gibt es `portal/tools/analyse-mail.js`: Es zeigt den
  Aufbau einer `.eml`-Datei (Teile, Typen, Grössen, PDF ja/nein, Links auf
  `sbb.ch`), **ohne** Namen, Reisedaten oder Links mit Token auszugeben. Die
  Tabelle am Schluss ist zum Ausfüllen.

## Was belegt ist

| Aussage | Quelle |
|---|---|
| Jeder Online-Kauf wird per Mail bestätigt. | [SBB Community](https://community.sbb.ch/d/23356-e-mail-bestaetigung-nach-dem-online-ticket-kauf-abschalten) |
| Das Billett wird «in der Regel direkt in der Bestellbestätigungs-E-Mail angezeigt oder Sie erhalten einen Download-Link». | [SBB-Hilfe Billette](https://www.sbb.ch/de/hilfe-und-kontakt/produkte-services/billette/schweiz/billette.html), Zitat aus PR #10 |
| SBB Business empfiehlt, «das PDF aus der Bestätigungs-E-Mail» vor der Reise auf dem Gerät zu speichern. | [SBB Business Hilfe](https://business.sbb.ch/de/hilfe-kontakt/top-themen/billette-angebote.html) |
| Nutzer fragen, warum das Billett **nicht** als PDF-Anhang kommt; auf Anfrage kamen PDFs als Anhang. | [SBB Community 32732](https://community.sbb.ch/d/32732-warum-kein-billettverkauf-als-pdf-datei-im-anhang-der-email) (Forum, nicht offiziell) |
| «Die von der SBB zugestellte E-Mail-Bestätigung gilt NICHT als Fahrausweis.» | [AGB Kauf Webshop](https://www.sbb.ch/de/meta/legallines/agb-kauf-webshop.html), geprüft 15.11.2026 (PR #10) |

**Folgerung (ungeprüft an echten Mails):** Häufigster Fall ist vermutlich
**Link** oder **eingebettete Anzeige**, PDF-Anhang eher die Ausnahme. Der
Absender der SBB-Mails ist aus den Quellen nicht belegt.

## Wie das Portal jeden Fall behandelt

| Fall | Erkennung | Verhalten | Test |
|---|---|---|---|
| a) PDF-Anhang | Teil mit `application/pdf`, `octet-stream` oder `.pdf`, **Inhalt beginnt mit `%PDF-`** | übernommen, Mailtext verworfen | `mime.test.js`, `portal.test.js` |
| a') Mail «als Anhang» weitergeleitet | `message/rfc822` wird rekursiv gelesen | wie a) | «weitergeleitet als Anhang» |
| b) Link auf sbb.ch | `https://`-Links in Text und HTML (auch quoted-printable), nur Host `sbb.ch` und Unterdomains, AGB/Abmelde-Links weg, Billett-Wörter zuerst, höchstens 4 Abrufe | Abruf ohne Cookies; Weiterleitungen nur innerhalb `sbb.ch`; angenommen nur echtes PDF bis 5 MB; Login-Seite (HTML) wird abgelehnt | «fetchPdf …» |
| c) nur Text oder Bild (QR eingebettet) | weder a) noch b) | Mail wird mit Hinweis abgewiesen: «bitte das PDF als Anhang weiterleiten». **Kein Nachbau des QR-Codes** (AGB). | «Mail ohne Billett» |

## Offene Prüfpunkte (nur mit echten Mails zu klären)

1. Kommt das Billett als Anhang, als Link oder nur eingebettet? Je Kaufweg:
   SBB.ch mit Login, SBB.ch als Gast, SBB Mobile.
2. Bei Link: Gilt er ohne Login und ohne Cookies? Wie lange? Liefert er von
   Cloudflare-Adressen ein PDF oder eine Bot-Sperre?
3. Absenderadresse und `Authentication-Results` (DMARC-Politik von `sbb.ch`),
   damit die Mailregel ohne Umweg über die eigene Adresse sicher geht.
4. Bleibt die DKIM-Signatur beim Weiterleiten über Gmail, Outlook und Bluewin?

## Zum Ausfüllen (je Mail eine Zeile)

Prüfen lokal auf dem Mac: `.eml` sichern (Apple Mail: «Ablage → Sichern als …
→ Rohformat»; Gmail: «Original anzeigen → Original herunterladen»), dann
`node portal/tools/analyse-mail.js datei.eml`. Die Ausgabe enthält keine
persönlichen Daten und darf hier eingetragen werden.

| # | Kaufweg | Absender-Domain | DMARC | Fall (a/b/c) | PDF-Grösse | Link-Pfad | Bemerkung |
|---|---|---|---|---|---|---|---|
| 1 | | | | | | | |
| 2 | | | | | | | |
| 3 | | | | | | | |
