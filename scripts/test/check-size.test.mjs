// Lauf: node --test scripts/test/*.test.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync, symlinkSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { budgetFuer, MAX_BYTES, pruefe, zeilen } from '../check-size.mjs';

const config = {
  budgets: [{ muster: '\\.js$', zeilen: 600 }, { muster: '\\.html$', zeilen: 600 }],
  ignorieren: ['/i18n/'],
  baseline: { 'gross.js': 700 },
  grosseDateien: {},
};

test('zählt Zeilen wie wc -l, eine offene letzte Zeile mit', () => {
  assert.equal(zeilen(''), 0);
  assert.equal(zeilen('a\nb\n'), 2);
  assert.equal(zeilen('a\nb'), 2);
});

test('Budget: erste passende Regel, ignorierte Pfade ohne Budget', () => {
  assert.equal(budgetFuer('app/x.js', config), 600);
  assert.equal(budgetFuer('app/i18n/de.js', config), null);
  assert.equal(budgetFuer('README.md', config), null);
});

test('neue Datei über Budget ist ein Verstoss', () => {
  const r = pruefe([{ pfad: 'neu.js', zeilen: 601, bytes: 10 }, { pfad: 'gross.js', zeilen: 700, bytes: 10 }], config);
  assert.equal(r.verstoesse.length, 1);
  assert.match(r.verstoesse[0], /neu\.js/);
});

test('Datei auf der Ausnahmeliste darf nicht wachsen', () => {
  const r = pruefe([{ pfad: 'gross.js', zeilen: 701, bytes: 10 }], config);
  assert.match(r.verstoesse[0], /nicht über 700/);
});

test('geschrumpfte Datei senkt die Liste, nie erhöht', () => {
  const r = pruefe([{ pfad: 'gross.js', zeilen: 650, bytes: 10 }], config);
  assert.deepEqual(r.gesenkt.baseline, { 'gross.js': 650 });
  assert.equal(r.senkbar.length, 1);
  const unter = pruefe([{ pfad: 'gross.js', zeilen: 500, bytes: 10 }], config);
  assert.deepEqual(unter.gesenkt.baseline, {});
  const weg = pruefe([], config);
  assert.deepEqual(weg.gesenkt.baseline, {});
  assert.match(weg.senkbar[0], /gibt es nicht mehr/);
});

test('Datei über 500 KB ist ein Verstoss, ausser sie steht auf der Liste und wächst nicht', () => {
  const gross = { pfad: 'bild.png', zeilen: 0, bytes: MAX_BYTES + 1 };
  assert.equal(pruefe([gross], config).verstoesse.length, 1);
  const erlaubt = { ...config, grosseDateien: { 'bild.png': MAX_BYTES + 1 } };
  assert.equal(pruefe([gross], erlaubt).verstoesse.length, 0);
  assert.equal(pruefe([{ ...gross, bytes: MAX_BYTES + 2 }], erlaubt).verstoesse.length, 1);
});

test('generierte Datei über 500 KB ist kein Verstoss, eine andere schon', () => {
  const mitGeneriert = { ...config, generiert: ['^cockpit/cockpit\\.html$'] };
  const seite = { pfad: 'cockpit/cockpit.html', zeilen: 10, bytes: MAX_BYTES + 1 };
  assert.equal(pruefe([seite], config).verstoesse.length, 1);
  assert.equal(pruefe([seite], mitGeneriert).verstoesse.filter((v) => /cockpit\.html/.test(v)).length, 0);
  assert.equal(pruefe([{ ...seite, pfad: 'x/cockpit/cockpit.html' }], mitGeneriert).verstoesse.length, 1);
});

test('grosse Datei auf der Liste: geschrumpft heisst senken', () => {
  const erlaubt = { ...config, baseline: {}, grosseDateien: { 'bild.png': MAX_BYTES + 100 } };
  const r = pruefe([{ pfad: 'bild.png', zeilen: 0, bytes: MAX_BYTES + 40 }], erlaubt);
  assert.equal(r.verstoesse.length, 0);
  assert.equal(r.senkbar.length, 1);
  assert.deepEqual(r.gesenkt.grosseDateien, { 'bild.png': MAX_BYTES + 40 });
});

test('Aufruf über einen Symlink prüft trotzdem', () => {
  const ordner = mkdtempSync(join(tmpdir(), 'check-size-'));
  try {
    const link = join(ordner, 'repo');
    symlinkSync(fileURLToPath(new URL('../..', import.meta.url)), link);
    const r = spawnSync(process.execPath, [join(link, 'scripts', 'check-size.mjs')], { encoding: 'utf8' });
    // Ob das Repo gerade sauber ist, prüft der eigene CI-Schritt; hier zählt nur, dass etwas läuft.
    assert.notEqual(r.stdout + r.stderr, '');
  } finally {
    rmSync(ordner, { recursive: true, force: true });
  }
});
