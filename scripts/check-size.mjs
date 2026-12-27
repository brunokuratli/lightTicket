#!/usr/bin/env node
// Sperrklinke für Dateigrössen (siehe CLAUDE.md).
//
// - Jede Code-Datei bleibt unter ihrem Budget (Zeilen). Dateien, die schon zu
//   gross waren, stehen mit ihrem Wert in `baseline` und dürfen nicht wachsen.
// - Keine Datei im Repo über 500 KB, ausser sie steht in `grosseDateien`.
// - Generierte Dateien (`generiert`) haben kein 500-KB-Limit: Ihr Umfang folgt
//   den Quellen, und die sind selbst begrenzt.
// - Ist eine Datei kleiner geworden oder weg, schlägt die Prüfung fehl, bis
//   die Liste gesenkt ist: `node scripts/check-size.mjs --update`.
//   `--update` senkt nur, es erhöht nie und nimmt nichts Neues auf.
//
// Lauf: node scripts/check-size.mjs [--update]
import { execFileSync } from 'node:child_process';
import { readFileSync, realpathSync, statSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

export const MAX_BYTES = 500 * 1024;

/** Zeilen einer Datei, wie `wc -l` sie zählt, plus eine angefangene letzte Zeile. */
export function zeilen(text) {
  if (text.length === 0) return 0;
  const n = text.split('\n').length - 1;
  return text.endsWith('\n') ? n : n + 1;
}

/** Budget einer Datei: erste passende Regel in `budgets`, sonst null (nicht geprüft). */
export function budgetFuer(pfad, config) {
  if ((config.ignorieren ?? []).some((m) => new RegExp(m).test(pfad))) return null;
  const regel = (config.budgets ?? []).find((b) => new RegExp(b.muster).test(pfad));
  return regel ? regel.zeilen : null;
}

/** Generierte Datei: vom 500-KB-Limit ausgenommen. */
export function istGeneriert(pfad, config) {
  return (config.generiert ?? []).some((m) => new RegExp(m).test(pfad));
}

/**
 * Prüft eine Liste von Dateien `{ pfad, zeilen, bytes }` gegen die Konfiguration.
 * Gibt Verstösse, mögliche Senkungen und die gesenkte Konfiguration zurück.
 */
export function pruefe(dateien, config) {
  const baseline = config.baseline ?? {};
  const grosse = config.grosseDateien ?? {};
  const verstoesse = [];
  const senkbar = [];
  const neueBaseline = {};
  const neueGrosse = {};
  const vorhanden = new Map(dateien.map((d) => [d.pfad, d]));

  for (const d of dateien) {
    const budget = budgetFuer(d.pfad, config);
    if (budget !== null) {
      const alt = baseline[d.pfad];
      const grenze = alt ?? budget;
      if (d.zeilen > grenze) {
        verstoesse.push(alt === undefined
          ? `${d.pfad} hat ${d.zeilen} Zeilen, Budget ${budget}. Neues in eine eigene Datei.`
          : `${d.pfad} hat ${d.zeilen} Zeilen und darf nicht über ${alt} wachsen (Ausnahmeliste).`);
      }
      if (alt !== undefined) {
        const ziel = Math.min(alt, d.zeilen);
        if (ziel > budget) neueBaseline[d.pfad] = ziel;
        if (ziel < alt) senkbar.push(`${d.pfad}: ${alt} -> ${ziel > budget ? ziel : 'aus der Liste'}`);
      }
    }
    if (d.bytes > MAX_BYTES && !istGeneriert(d.pfad, config)) {
      const altB = grosse[d.pfad];
      if (altB === undefined || d.bytes > altB) {
        verstoesse.push(`${d.pfad} hat ${Math.round(d.bytes / 1024)} KB, höchstens 500 KB.`);
      }
      if (altB !== undefined) {
        neueGrosse[d.pfad] = Math.min(altB, d.bytes);
        if (d.bytes < altB) senkbar.push(`${d.pfad}: ${altB} -> ${d.bytes} Bytes`);
      }
    } else if (grosse[d.pfad] !== undefined) {
      senkbar.push(`${d.pfad}: unter 500 KB, aus der Liste`);
    }
  }
  for (const p of Object.keys(baseline)) {
    if (!vorhanden.has(p)) senkbar.push(`${p}: gibt es nicht mehr, aus der Liste`);
  }
  for (const p of Object.keys(grosse)) {
    if (!vorhanden.has(p)) senkbar.push(`${p}: gibt es nicht mehr, aus der Liste`);
  }
  return {
    verstoesse,
    senkbar,
    gesenkt: { ...config, baseline: sortiert(neueBaseline), grosseDateien: sortiert(neueGrosse) },
  };
}

function sortiert(obj) {
  return Object.fromEntries(Object.entries(obj).sort(([a], [b]) => a.localeCompare(b)));
}

function dateienImRepo(root) {
  // Auch neue, noch nicht vorgemerkte Dateien; sonst fällt es erst in der CI auf.
  const liste = execFileSync('git', ['ls-files', '-z', '--cached', '--others', '--exclude-standard'], { cwd: root, encoding: 'utf8' })
    .split('\0').filter(Boolean);
  return liste.flatMap((pfad) => {
    const voll = join(root, pfad);
    let bytes;
    try { bytes = statSync(voll).size; } catch { return []; } // gelöscht, noch nicht committet
    const text = bytes <= 4 * MAX_BYTES ? readFileSync(voll, 'utf8') : '';
    return [{ pfad, bytes, zeilen: zeilen(text) }];
  });
}

function main() {
  const root = join(fileURLToPath(import.meta.url), '..', '..');
  const configPfad = join(root, 'scripts', 'size-baseline.json');
  const config = JSON.parse(readFileSync(configPfad, 'utf8'));
  const { verstoesse, senkbar, gesenkt } = pruefe(dateienImRepo(root), config);

  if (process.argv.includes('--update')) {
    writeFileSync(configPfad, `${JSON.stringify(gesenkt, null, 2)}\n`);
    console.log(senkbar.length ? `Gesenkt:\n  ${senkbar.join('\n  ')}` : 'Nichts zu senken.');
  } else if (senkbar.length) {
    verstoesse.push(`Ausnahmeliste kann gesenkt werden (node scripts/check-size.mjs --update):\n  ${senkbar.join('\n  ')}`);
  }
  if (verstoesse.length) {
    console.error(verstoesse.join('\n'));
    process.exit(1);
  }
  console.log('Dateigrössen in Ordnung.');
}

// realpathSync: Sonst liefe die Prüfung über einen Symlink-Pfad stillschweigend nicht.
if (process.argv[1] && realpathSync(process.argv[1]) === fileURLToPath(import.meta.url)) main();
