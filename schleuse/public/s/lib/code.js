// Abholcode der Billett-Schleuse: 16 Zeichen, 80 Bit Zufall.
//
// Alphabet nach Crockford (ohne I, L, O, U), damit sich der Code am Telefon
// vorlesen und auf dem Light Phone tippen lässt. Gezeigt in Vierergruppen:
// K7QM-2R9D-XA4T-HP3W. Dieselben Regeln gelten im Light-Tool
// (light-tool/.../schleuse/Abholcode.kt); test/vektor.json hält beide zusammen.

export const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
export const LAENGE = 16;

/** Neuer Code aus 10 Zufallsbytes (80 Bit), je 5 Bit ein Zeichen. */
export function neuerCode(random = (n) => crypto.getRandomValues(new Uint8Array(n))) {
  const bytes = random(10);
  let bits = 0n;
  for (const b of bytes) bits = (bits << 8n) | BigInt(b);
  let out = '';
  for (let i = LAENGE - 1; i >= 0; i--) out += ALPHABET[Number((bits >> BigInt(i * 5)) & 31n)];
  return out;
}

/**
 * Macht aus einer Eingabe den Code: Gross-/Kleinschreibung, Leerzeichen und
 * Striche egal, O gilt als 0, I und L als 1. Aus einem gescannten Abholschein
 * (Adresse mit «#CODE») zählt nur der Teil nach dem letzten «#».
 * Gibt null zurück, wenn es kein gültiger Code ist.
 */
export function leseCode(eingabe) {
  let s = String(eingabe ?? '');
  const hash = s.lastIndexOf('#');
  if (hash >= 0) s = s.slice(hash + 1);
  s = s.toUpperCase().replace(/[\s\-_.]/g, '').replace(/O/g, '0').replace(/[IL]/g, '1');
  if (s.length !== LAENGE) return null;
  for (const c of s) if (!ALPHABET.includes(c)) return null;
  return s;
}

/** K7QM2R9DXA4THP3W → K7QM-2R9D-XA4T-HP3W */
export function zeigeCode(code) {
  return String(code).replace(/(.{4})(?=.)/g, '$1-');
}
