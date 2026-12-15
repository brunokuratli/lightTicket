import test from 'node:test';
import assert from 'node:assert/strict';
import { ableiten, verpacken, auspacken, klartext, sauber, istPdf, MAX_PDF } from '../public/s/lib/paket.js';
import { PDF, hex, unhex, leseVektor, schreibeVektor } from './helfer.js';

const CODE = 'K7QM2R9DXA4THP3W';
const IV = unhex('000102030405060708090a0b');
const KOPF = { name: 'Billett Zürich Bern.pdf', von: '2026-12-16', bis: '2026-12-16', strecke: 'Zürich HB – Bern' };

test('hin und zurück: Kopf und PDF kommen unverändert an', async () => {
  const { key } = await ableiten(CODE);
  const paket = await verpacken(key, KOPF, PDF);
  const { kopf, pdf } = await auspacken(key, paket);
  assert.deepEqual(kopf, KOPF);
  assert.deepEqual(pdf, PDF);
});

test('die Nummer verrät den Code nicht und ist stabil', async () => {
  const a = await ableiten(CODE);
  const b = await ableiten(CODE);
  const c = await ableiten('K7QM2R9DXA4THP3X');
  assert.match(a.id, /^[0-9a-f]{32}$/);
  assert.equal(a.id, b.id);
  assert.notEqual(a.id, c.id);
});

test('falscher Code oder verändertes Paket: Entschlüsseln scheitert', async () => {
  const { key } = await ableiten(CODE);
  const paket = await verpacken(key, KOPF, PDF);
  const fremd = await ableiten('0000000000000000');
  await assert.rejects(auspacken(fremd.key, paket));
  paket[paket.length - 1] ^= 1;
  await assert.rejects(auspacken(key, paket));
});

test('nur PDF, höchstens 5 MB', async () => {
  const { key } = await ableiten(CODE);
  await assert.rejects(verpacken(key, KOPF, new TextEncoder().encode('kein pdf, nur text')), /kein-pdf/);
  const gross = new Uint8Array(MAX_PDF + 1);
  gross.set(PDF);
  await assert.rejects(verpacken(key, KOPF, gross), /zu-gross/);
  assert.equal(istPdf(PDF), true);
});

test('Kopf: Zeilenumbrüche können keinen zweiten Eintrag einschleusen', async () => {
  assert.equal(sauber('Zürich\nvon=1999-01-01'), 'Zürich von=1999-01-01');
  const { key } = await ableiten(CODE);
  const paket = await verpacken(key, { name: 'a.pdf', strecke: 'x\n\n%PDF-falsch', fremd: 'weg' }, PDF);
  const { kopf, pdf } = await auspacken(key, paket);
  assert.deepEqual(kopf, { name: 'a.pdf', strecke: 'x %PDF-falsch' });
  assert.deepEqual(pdf, PDF);
});

test('leere Felder stehen nicht im Kopf', () => {
  const text = new TextDecoder().decode(klartext({ name: 'a.pdf', von: '', strecke: '  ' }, PDF));
  assert.ok(text.startsWith('perron-billett 1\nname=a.pdf\n\n%PDF-'));
});

test('Prüfvektor: derselbe wie im Light-Tool (SchleusePaketTest.kt)', async () => {
  const { id, key } = await ableiten(CODE);
  const paket = await verpacken(key, KOPF, PDF, IV);
  const werte = {
    code: CODE,
    id,
    iv: hex(IV),
    name: KOPF.name,
    von: KOPF.von,
    bis: KOPF.bis,
    strecke: KOPF.strecke,
    pdf: hex(PDF),
    paket: hex(paket),
  };
  if (process.env.SCHREIBE_VEKTOR) schreibeVektor(werte);
  assert.deepEqual(leseVektor(), werte);
});
