// Ablauf im echten Browser: PDF wählen → verschlüsseln → Abholschein. Danach
// spielt der Test das Light Phone (Code lesen, Paket holen, entschlüsseln,
// bestätigen) und prüft, dass die Seite «Abgeholt» meldet.
//
//   node --test test/seite.e2e.js      (braucht Playwright mit Chromium)

import test from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { start } from '../dev.js';
import { leseCode } from '../public/s/lib/code.js';
import { ableiten, auspacken } from '../public/s/lib/paket.js';
import { PDF } from './helfer.js';

const { chromium } = createRequire(import.meta.url)('playwright');
const PORT = 4181;
const SEITE = `http://127.0.0.1:${PORT}/s/`;

test('Billett-Schleuse von der Seite bis zum Light Phone', async (t) => {
  const server = await start(PORT);
  const browser = await chromium.launch(process.env.PW_CHROMIUM_PATH ? { executablePath: process.env.PW_CHROMIUM_PATH } : {});
  t.after(async () => { await browser.close(); server.close(); });

  const dir = mkdtempSync(join(tmpdir(), 'schleuse-'));
  const pdfDatei = join(dir, 'Billett_Zuerich_Bern.pdf');
  writeFileSync(pdfDatei, PDF);
  const textDatei = join(dir, 'notiz.pdf');
  writeFileSync(textDatei, 'kein pdf');

  const page = await browser.newPage({ viewport: { width: 420, height: 900 }, locale: 'de-CH', timezoneId: 'Europe/Zurich' });
  const fehler = [];
  page.on('console', (m) => { if (m.type() === 'error') fehler.push(m.text()); });
  page.on('pageerror', (e) => fehler.push(String(e)));
  const anfragen = [];
  page.on('request', (r) => { if (r.url().includes('/s/api/')) anfragen.push(`${r.method()} ${r.url()}`); });

  await page.goto(SEITE);
  await page.setInputFiles('#datei', textDatei);
  await assert.doesNotReject(page.waitForSelector('#meldung:not([hidden])'));
  assert.match(await page.textContent('#meldung'), /kein PDF/);

  await page.setInputFiles('#datei', pdfDatei);
  await page.waitForSelector('#angaben:not([hidden])');
  assert.equal(await page.inputValue('#strecke'), 'Billett Zuerich Bern');
  await page.fill('#von', '2026-12-18');
  await page.fill('#strecke', 'Zürich HB – Bern');

  // Ohne Haken geht nichts auf den Server.
  await page.click('#los');
  assert.match(await page.textContent('#meldung'), /bestätigen/);
  assert.equal(anfragen.length, 0);

  await page.check('#eigen');
  await page.click('#los');
  await page.waitForSelector('#schritt-schein:not([hidden])');
  const gezeigt = await page.textContent('#code');
  assert.match(gezeigt, /^[0-9A-Z]{4}(-[0-9A-Z]{4}){3}$/);
  assert.ok(await page.locator('#qr svg').count(), 'Abholschein als QR');
  assert.match(await page.textContent('#frist'), /Liegt bereit bis/);
  assert.match(decodeURIComponent(await page.getAttribute('#sms', 'href')), new RegExp(gezeigt));

  // Der Code steht in keiner Anfrage an den Server.
  const code = leseCode(gezeigt);
  assert.equal(anfragen.filter((a) => a.startsWith('PUT')).length, 1);
  assert.ok(anfragen.every((a) => !a.includes(code)));

  // Das Light Phone: aus dem Code Nummer und Schlüssel, holen, öffnen, bestätigen.
  const { id, key } = await ableiten(code);
  const holen = await fetch(`${SEITE}api/b/${id}`);
  assert.equal(holen.status, 200);
  const { kopf, pdf } = await auspacken(key, new Uint8Array(await holen.arrayBuffer()));
  assert.deepEqual(kopf, { name: 'Billett_Zuerich_Bern.pdf', von: '2026-12-18', bis: '2026-12-18', strecke: 'Zürich HB – Bern' });
  assert.deepEqual(pdf, new Uint8Array(PDF));
  assert.equal((await fetch(`${SEITE}api/b/${id}`, { method: 'DELETE' })).status, 204);

  await page.waitForSelector('#status.gut', { timeout: 15_000 });
  assert.match(await page.textContent('#status'), /Abgeholt/);

  if (process.env.SCHLEUSE_BILD) await page.screenshot({ path: process.env.SCHLEUSE_BILD, fullPage: true });

  // «Weiteres Billett» räumt auf.
  await page.click('#neu');
  await page.waitForSelector('#schritt-wahl:not([hidden])');
  assert.equal(await page.locator('#qr svg').count(), 0);

  // Abholschein mit einem gewöhnlichen Handy gescannt: nur der Hinweis.
  const handy = await browser.newPage();
  handy.on('pageerror', (e) => fehler.push(String(e)));
  await handy.goto(`${SEITE}#${code}`);
  await handy.waitForSelector('#fuer-light-phone:not([hidden])');
  assert.equal(await handy.textContent('#code-fremd'), gezeigt);
  assert.equal(new URL(handy.url()).hash, '');

  assert.deepEqual(fehler, []);
});
