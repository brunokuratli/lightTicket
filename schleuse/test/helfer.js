// Testhilfen: ein winziges, künstliches PDF (kein echtes Billett) und der
// gemeinsame Prüfvektor, den auch der Kotlin-Test des Light-Tools liest.

import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

export const PDF = new TextEncoder().encode('%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n');

export const VEKTOR_DATEI = fileURLToPath(new URL('../../light-tool/src/test/resources/schleuse-vektor.txt', import.meta.url));

export const hex = (bytes) => [...bytes].map((b) => b.toString(16).padStart(2, '0')).join('');
export const unhex = (s) => new Uint8Array(s.match(/../g).map((h) => parseInt(h, 16)));

export function leseVektor() {
  const out = {};
  for (const zeile of readFileSync(VEKTOR_DATEI, 'utf8').split('\n')) {
    const i = zeile.indexOf('=');
    if (i > 0 && !zeile.startsWith('#')) out[zeile.slice(0, i)] = zeile.slice(i + 1);
  }
  return out;
}

export function schreibeVektor(werte) {
  const kopf = [
    '# Prüfvektor der Billett-Schleuse. Erzeugt von schleuse/test/paket.test.js',
    '# (SCHREIBE_VEKTOR=1 npm test); gelesen vom JS-Test und von SchleusePaketTest.kt.',
    '# So bleiben Browser und Light-Tool beim Verschlüsseln garantiert gleich.',
  ];
  writeFileSync(VEKTOR_DATEI, [...kopf, ...Object.entries(werte).map(([k, v]) => `${k}=${v}`), ''].join('\n'));
}
