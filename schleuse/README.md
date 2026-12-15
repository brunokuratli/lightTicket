# Billett-Schleuse (perron.okura.ch/s)

Bringt ein Billett-PDF aufs Light Phone, ohne Konto und ohne Kabel:

1. Am Computer oder auf einem Handy `perron.okura.ch/s` öffnen und das PDF wählen.
2. Der Browser verschlüsselt es und legt es für höchstens 48 Stunden ab.
   Es erscheint ein Abholschein: QR-Code und 16-stelliger Code.
3. Auf dem Light Phone «Tickets → Billett holen»: Code scannen oder tippen.
   Das Tool holt das Paket, entschlüsselt es und zeigt das Original-PDF.

> **Nicht deployt.** Seite und Zwischenlager laufen bisher nur lokal und in den
> Tests. Live gehen sie erst auf Brunos Wort (Schritte unten).

## Was der Server sieht

| | Browser | Server | Light Phone |
|---|---|---|---|
| Abholcode (16 Zeichen, 80 Bit Zufall) | erzeugt ihn | **nie** | gescannt oder getippt |
| Schlüssel (AES-256) | aus dem Code | **nie** | aus dem Code |
| Ablage-Nummer (32 Hex-Zeichen) | aus dem Code | ja | aus dem Code |
| Billett-PDF, Titel, Reisetag | Klartext | nur verschlüsselt | Klartext |

Aus dem Code entstehen mit PBKDF2 (SHA-256, 100 000 Runden) Nummer und
Schlüssel. Das Paket ist AES-256-GCM. Der Server löscht es, sobald das Light
Phone den Empfang bestätigt, sonst nach 48 Stunden (stündlicher Cron, dazu eine
Lifecycle-Regel am Bucket als Rückfall). Er speichert keine IP-Adressen; die
Absender-IP dient nur der Mengenbremse beim Ablegen.

Der Code ist der Schlüssel: Wer ihn hat, kann das Billett einmal abholen. Per
SMS reist er unverschlüsselt. Das ist bewusst so gewählt, weil ein Billett nur
zusammen mit dem Ausweis der Person gilt, auf die es lautet.

## Regeln

- Nur das eigene Billett: Die Seite verlangt die Bestätigung, dass es auf die
  reisende Person lautet.
- Immer das Original-PDF. Der Code des Billetts wird nirgends gelesen oder neu
  gezeichnet. Der QR-Code auf der Seite ist nur der Abholschein.

## Aufbau

| Pfad | Inhalt |
|---|---|
| `public/s/` | Die Seite (statisch): `index.html`, `app.js`, `style.css` |
| `public/s/lib/code.js` | Abholcode: erzeugen, lesen, anzeigen |
| `public/s/lib/paket.js` | Ableiten, verschlüsseln, öffnen (WebCrypto) |
| `public/s/vendor/` | QR-Erzeuger für den Abholschein (MIT) |
| `src/relay.js` | Zwischenlager: `PUT`/`GET`/`DELETE /s/api/b/<nummer>`, `GET /s/api/da/<nummer>` |
| `src/store.js` | Ablage im Speicher (Tests) und in R2 (Cloudflare) |
| `src/worker.js` | Cloudflare-Worker-Einstieg |
| `dev.js` | Lokaler Server mit Ablage im Arbeitsspeicher |

Gegenstück im Light-Tool: `light-tool/src/main/kotlin/com/lightticket/sbb/schleuse/`.
Beide Seiten prüfen gegen denselben Vektor
(`light-tool/src/test/resources/schleuse-vektor.txt`).

## Lokal ausprobieren und testen

```bash
cd schleuse
npm run dev                      # http://127.0.0.1:4180/s/
npm test                         # Code, Paket, Zwischenlager
node --test test/seite.e2e.js    # Ablauf im Browser (braucht Playwright mit Chromium)
```

Ändert sich das Paket-Format: `SCHREIBE_VEKTOR=1 npm test` schreibt den Vektor
neu; danach müssen auch die Kotlin-Tests des Light-Tools grün sein.

## Live schalten (nur auf Brunos Wort)

Voraussetzung: Die Zone `okura.ch` liegt bei Cloudflare (ungeprüft).

1. R2-Bucket `perron-schleuse` anlegen, Lifecycle-Regel «nach 3 Tagen löschen».
2. `wrangler.toml.example` nach `wrangler.toml` kopieren, Route
   `perron.okura.ch/s*` einkommentieren.
3. `npx wrangler deploy`.
4. Prüfen: `https://perron.okura.ch/s/` öffnen, ein Test-PDF bereitlegen, mit
   dem Light Phone abholen (`docs/FELDTEST.md`, Abschnitt «Billett holen»).

Kosten: R2 und Workers bleiben bei dieser Menge im Gratis-Kontingent von
Cloudflare (ungeprüft, Stand der Preisliste nicht nachgesehen).
