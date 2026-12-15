# Perron – Portal (perron.okura.ch)

Stand: 08.12.2026. Prototyp für **Variante A plus Konto** aus
[PR #10](https://github.com/brunokuratli/lightTicket/pull/10) (Auftrag OKA-227).
**Nicht deployt.** Keine Zahlung, keine Live-Schlüssel, kein SwissPass-Login.

**Name und Adresse (Entscheid Inhaber 14.12.2026, OKA-949):** Das Produkt heisst
**Perron**. Keine eigene Domain: Portal und Weiterleitungsadressen laufen über
die Unterdomain **`perron.okura.ch`** (`src/config.js`). Der DNS-Eintrag dafür
fehlt noch; bis dahin ist die Adresse nicht erreichbar.
Absender von Kundenmails ist nie ein persönliches okura.ch-Postfach.

## Was es tut

1. **Konto:** Mailadresse und Passwort im Portal. Das Portal vergibt eine
   **persönliche Weiterleitungsadresse**, z. B. `k49vnmg2pc@perron.okura.ch`.
2. **Weiterleiten:** Die Person leitet die Kaufbestätigung an diese Adresse
   weiter (von Hand oder per Mailregel). Das Portal nimmt nur das
   **Billett-PDF** heraus, nie den Mailtext, verschlüsselt es und hält es
   höchstens 72 Stunden bereit.
3. **Abholen:** Im Light-Tool «Perron» unter «Tickets» einmal mit dem Perron-Login
   anmelden. Das Tool holt die PDFs beim Öffnen des Tabs, prüft sie (`%PDF`),
   legt sie im privaten Speicher ab und löscht sie danach im Portal. Gezeigt
   werden sie wie Tool-Manager-Billette (QR gross, ganze Seite).
4. **Mini-Abo:** Status im Konto (`test`, `aktiv`, `keins`). Die Bezahlung ist
   ein **Platzhalter** (`POST /api/abo/checkout` → 501). Mit
   `ABO_REQUIRED=true` wäre die Abholung ohne Abo gesperrt (402); Standard
   ist frei.

## Aufbau

| Datei | Zweck |
|---|---|
| `src/worker.js` | Cloudflare-Worker-Einstieg: `fetch` (Portal und API), `email` (Email Routing), `scheduled` (Aufräumen) |
| `src/app.js` | Portal-Logik: Konto, Sitzungen, Adresse, Absenderprüfung, Billette, Abo-Platzhalter |
| `src/mime.js` | kleiner MIME-Leser ohne Abhängigkeiten (multipart, `message/rfc822`, base64, quoted-printable, RFC 2047/2231) |
| `src/extract.js` | Billett finden: PDF-Anhang, sonst Link auf erlaubten Host (nur `sbb.ch`), nur echtes PDF bis 5 MB |
| `src/crypto.js` | PBKDF2 für Passwörter, Tokens, AES-256-GCM für die PDFs |
| `src/store.js` | Speicher: `MemoryStore` (Tests, lokal) und `CloudflareStore` (KV + R2) |
| `src/config.js` | Name «Perron» und Adresse `perron.okura.ch` an einer Stelle |
| `src/page.js` | Portal-Seite (HTML, schwarz-weiss, ohne fremde Skripte) |
| `dev.js` | lokaler Probebetrieb ohne Cloudflare |
| `tools/analyse-mail.js` | Aufbau einer echten Mail (.eml) ansehen, ohne Inhalte auszugeben |
| `test/` | 28 Tests (`npm test`), davon 5 zu Name und Adresse (`config.test.js`), laufen in CI (`.github/workflows/portal-tests.yml`) |

### API (Kurzfassung)

| Methode und Pfad | Wer | Was |
|---|---|---|
| `POST /api/register`, `POST /api/login` | Browser | Konto eröffnen, anmelden (Cookie `HttpOnly; Secure; SameSite=Strict`) |
| `POST /api/device/login` | Light-Tool | Portal-Login → Geräte-Token (Bearer); Passwort bleibt nicht auf dem Gerät |
| `GET /api/me` | beide | Adresse, freigegebene Absender, Abo, Anzahl wartender Billette |
| `POST /api/address/renew` | Browser | neue Adresse, alte nimmt nichts mehr an |
| `PUT /api/senders` | Browser | bis 3 zusätzliche Absenderadressen |
| `GET /api/devices`, `DELETE /api/devices/{id}` | Browser | angemeldete Geräte sehen und abmelden |
| `GET /api/tickets`, `GET/DELETE /api/tickets/{id}` | beide | Liste, PDF holen, löschen |
| `GET /api/abo`, `POST /api/abo/checkout` | beide | Abo-Status; Bezahlung = Platzhalter (501) |
| `DELETE /api/account` | beide | Konto, Adresse, Geräte und Billette löschen |

### Wer darf liefern?

Eine Mail an die persönliche Adresse wird nur angenommen, wenn

- die Adresse existiert (10 Zeichen, rund 49 Bit Zufall),
- **kein** `dmarc=fail` im `Authentication-Results` steht, und
- der Absender (Umschlag oder `From:`) die Kontoadresse oder ein freigegebener
  Zusatzabsender ist, **oder** die Mail direkt von `sbb.ch` stammt und
  `dmarc=pass header.from=sbb.ch` trägt (Fall Mailregel mit Umschreibung des
  Umschlags, SRS).

Sonst weist der Worker die Mail mit Begründung ab (`setReject`). Höchstens
20 Billette warten pro Konto, höchstens 5 pro Mail.

## Lokal ausprobieren (Mac, Chrome)

```bash
cd portal
node dev.js                 # Node 20 oder neuer; keine Installation nötig
# Chrome: http://localhost:8787 → Konto eröffnen → Adresse …@perron.okura.ch erscheint
```

Eine Mail nachspielen (z. B. eine echte Kaufbestätigung, in Apple Mail über
«Ablage → Sichern als … → Rohformat» oder in Gmail «Original anzeigen →
Original herunterladen» als `.eml` gespeichert):

```bash
node tools/analyse-mail.js ~/Downloads/bestaetigung.eml        # nur Aufbau, kein Inhalt
curl --data-binary @$HOME/Downloads/bestaetigung.eml \
  "http://localhost:8787/dev/mail?from=<deine-mail>&to=<adresse-aus-dem-portal>"
```

Danach erscheint das Billett im Portal unter «Wartende Billette». Alles liegt
nur im Arbeitsspeicher und ist nach dem Beenden weg.

## Vor dem ersten echten Test (macht der Inhaber)

1. Cloudflare-Konto, Workers Paid (rund USD 5 pro Monat laut PR #10,
   **Preis ungeprüft**), KV-Namespace und R2-Bucket anlegen;
   `wrangler.toml.example` → `wrangler.toml` (Name, Bucket und
   `MAIL_DOMAIN = "perron.okura.ch"` stehen schon drin).
2. **DNS für `perron.okura.ch`** (keine Domain kaufen): Liegt die Zone
   `okura.ch` bei Cloudflare, legt Cloudflare die Einträge selbst an –
   Custom Domain des Workers (Webseite) und MX/SPF von Email Routing für die
   Unterdomain (Catch-all → Worker `perron`). Liegt sie woanders, braucht es
   dort einen Eintrag oder eine Delegation der Unterdomain an Cloudflare.
   **Wo die Zone liegt, ist ungeprüft.**
3. `DATA_KEY` als Secret setzen (nie ins Repo).
4. `PortalApi.BASE_URL` im Light-Tool steht schon auf `https://perron.okura.ch`.
5. Datenschutzerklärung (revDSG Art. 19), Auftragsbearbeitung mit Cloudflare,
   R2-Speicherort; siehe PR #10, Abschnitt Datenschutz.

## Datenschutz und Sicherheit

- PDFs liegen **ruhend verschlüsselt** (AES-256-GCM, Schlüssel als Worker-Secret,
  an Konto und Billett gebunden). **Kein Ende-zu-Ende:** Der Worker sieht die Mail
  und das PDF kurz im Speicher. Ende-zu-Ende (Schlüsselpaar pro Gerät, PR #10)
  ist bewusst nicht im schlanken Umfang.
- Gelöscht wird nach der Abholung sofort, sonst nach 72 Stunden (Cron stündlich,
  R2-Lifecycle als Rückfall). Mailtext und Rohmail werden nie gespeichert; die
  Logs enthalten nur «ok n» oder «abgewiesen».
- Passwörter mit PBKDF2-SHA-256, 100 000 Runden (Obergrenze in Workers).
  Sperre 15 Minuten nach 8 Fehlversuchen.
- Ändernde Browser-Anfragen nur als JSON (kein Formular von fremden Seiten),
  keine CORS-Freigabe, CSP ohne fremde Quellen.
- Workers KV ist «eventually consistent»: Eine neue Adresse oder ein
  abgemeldetes Gerät kann an anderen Standorten bis rund 60 Sekunden
  nachwirken. Für den Prototyp hingenommen; für den Betrieb wäre D1 oder ein
  Durable Object sauberer.
- Live-Zahlungsschlüssel (`sk_live_…`, `rk_live_…`) lassen den Worker nicht starten.

## Vertriebsweg und Risiko (für die Projektvorstellung)

- **Library nimmt nur quelloffene, nicht kommerzielle Tools** (Befund OKA-286,
  COO 18.11.2026). Das Light-Tool bleibt deshalb quelloffen und gratis; das
  **Mini-Abo läuft nur über das Portal**, nicht über die Library.
- **Risiko:** Ob Light ein gratis Tool aufnimmt, dessen Abholung ein bezahltes
  Portal braucht, ist **ungeprüft**. Darum bleibt der Tool-Manager-Weg
  (Upload vom Computer) im Tool immer frei, und `ABO_REQUIRED` steht auf
  `false`, bis das geklärt ist.
- Weitere Risiken aus PR #10 gelten: Mailformat der SBB kann ändern, Light
  könnte Tools mit Mail-Bezug ablehnen, der Dienst ist ein Angriffsziel,
  Marke «SBB» nicht im Namen oder in der Domain.
