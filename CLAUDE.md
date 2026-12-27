# Regeln für jede Session

Fahrplan mit Billett-Ablage im Geist des Light Phone: PWA ohne Build in der
Wurzel (`index.html`, `app.js`, `ticket-render.js`, `sw.js`, `styles.css`) und
natives Tool fürs Light Phone III in Kotlin (`light-tool/`). Überblick:
`README.md`, Konzept: `docs/KONZEPT.md`. Deutsch mit Schweizer Schreibweise,
nie «ß».

- **Dieses Repo ist öffentlich.** Keine Schlüssel, keine echten Billette, keine
  Personendaten, nichts Internes, weder im Code noch in Commits und PRs.
- **Ein Merge nach `main` veröffentlicht die PWA** auf GitHub Pages
  (`.github/workflows/deploy-pages.yml`).

# Code-Qualität

- **Sperrklinke:** Nichts wird schlechter. Dateien über ihrem Grössenbudget
  wachsen nicht; kopierte Stellen sinken oder bleiben gleich. Wer eine Datei
  anfasst, hinterlässt sie mindestens so gut.
- **Erst suchen, dann bauen:** Vor jedem neuen Helfer die vorhandenen Dateien
  der PWA bzw. `light-tool/src/main/kotlin/` (`data/`, `ticket/`, `ui/`)
  durchsuchen. Gibt es ihn schon, wird er genutzt.
- **Kein kopierter Code:** keine Kopien von 10 oder mehr gleichen Zeilen
  (jscpd in der CI, `.jscpd.json`; heute null).
- **Grössenbudget:** 600 Zeilen je Code-Datei (JS, HTML, CSS, Kotlin, Shell;
  ohne Tests und `vendor/`). Neues in eine eigene Datei. Ausnahmen mit ihrem
  heutigen Wert stehen in `scripts/size-baseline.json` (`app.js`,
  `HomeScreen.kt`): zuerst herauslösen, dann ergänzen. Eine neue Datei der PWA
  gehört auch in die Liste in `sw.js` und in `deploy-pages.yml`, sonst fehlt
  sie offline und auf der Seite.
- **Schichten:** Im Light-Tool orchestrieren die Screens, Logik liegt in
  `data/`, `ticket/` und `SearchState.kt` und ist ohne Gerät testbar;
  Netzaufrufe nur in `data/`.
- **Fehlermeldungen:** Neue Meldungen zeigen nie den Text eines Systems, einer
  Bibliothek oder der Fahrplan-Schnittstelle, sondern einen bewusst
  formulierten Satz. Die bestehenden Stellen, die `err.message` bzw.
  `e.message` anhängen, werden weniger, nicht mehr.
- **Tests:** jeder Bugfix mit Regressionstest, neue Logik mit Test (`tests/`
  mit Playwright, `light-tool/src/test/`), vor dem Umbau ungetesteten Codes
  zuerst Golden-Tests. Umbau und Verhaltensänderung nie im selben Commit. Kein
  `.only`/`.skip`.
- **Vor dem Push:** lokal grün:
  `node --test scripts/test/*.test.mjs && node scripts/check-size.mjs && npx jscpd@4.0.5 --config .jscpd.json .`,
  dazu `npm test`, wenn die PWA berührt ist, bzw. die Unit-Tests des
  Light-Tools (`light-tool/README.md`).
- **Blockiert ein Prüfer: umbauen, nie umgehen.** Kein `--no-verify`, kein
  `commit -n`, keine Erhöhung einer Ausnahme. Die Grenzwerte
  (`scripts/size-baseline.json`, `threshold` in `.jscpd.json`) werden nur
  gesenkt (`node scripts/check-size.mjs --update`), nie erhöht, und die Prüfer
  nicht gelockert. Ausnahmen gibt nur der Inhaber des Repos frei.
- **Keine Binärdateien > 500 KB** ausser den Bibliotheken in `vendor/`, keine
  Archive, keine Videos ins Repo.
