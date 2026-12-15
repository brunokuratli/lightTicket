// Das verschlüsselte Paket der Billett-Schleuse.
//
// Aus dem Abholcode entstehen mit PBKDF2 (SHA-256, 100 000 Runden) 48 Byte:
// die ersten 16 sind die Ablage-Nummer auf dem Server, die übrigen 32 der
// AES-256-Schlüssel. Der Server sieht nur die Nummer und Unlesbares; den Code
// und damit den Schlüssel kennen nur der Browser und das Light Phone.
//
// Klartext:  «perron-billett 1\n», Zeilen «name=wert\n», Leerzeile, PDF-Bytes
// Paket:     12 Byte IV, dann AES-GCM (Zusatzdaten = SALZ) mit 16 Byte Prüfwert
//
// Gegenstück im Light-Tool: light-tool/.../schleuse/SchleusePaket.kt.

export const SALZ = 'perron-schleuse-v1';
export const RUNDEN = 100_000;
export const KOPFZEILE = 'perron-billett 1';
export const MAX_PDF = 5 * 1024 * 1024;
/** Obergrenze für ein Paket auf dem Server: PDF, Kopf, IV und Prüfwert. */
export const MAX_PAKET = MAX_PDF + 8 * 1024;
/** Felder, die im Kopf mitreisen dürfen. */
export const FELDER = ['name', 'von', 'bis', 'strecke'];

const enc = new TextEncoder();
const dec = new TextDecoder();

const hex = (bytes) => [...bytes].map((b) => b.toString(16).padStart(2, '0')).join('');

/** Abholcode → { id (32 Hex-Zeichen), key (CryptoKey für AES-GCM) }. */
export async function ableiten(code, subtle = crypto.subtle) {
  const basis = await subtle.importKey('raw', enc.encode(code), 'PBKDF2', false, ['deriveBits']);
  const bits = new Uint8Array(await subtle.deriveBits(
    { name: 'PBKDF2', hash: 'SHA-256', salt: enc.encode(SALZ), iterations: RUNDEN }, basis, 48 * 8,
  ));
  const key = await subtle.importKey('raw', bits.slice(16), 'AES-GCM', false, ['encrypt', 'decrypt']);
  return { id: hex(bits.slice(0, 16)), key };
}

/** Ein Wert im Kopf: eine Zeile, ohne Steuerzeichen, höchstens 120 Zeichen. */
export function sauber(wert) {
  return String(wert ?? '').replace(/[\u0000-\u001f\u007f]+/g, ' ').trim().slice(0, 120);
}

export function istPdf(bytes) {
  return bytes.length > 5 && dec.decode(bytes.slice(0, 5)) === '%PDF-';
}

export function klartext(kopf, pdf) {
  const zeilen = [KOPFZEILE];
  for (const feld of FELDER) {
    const wert = sauber(kopf[feld]);
    if (wert) zeilen.push(`${feld}=${wert}`);
  }
  const head = enc.encode(zeilen.join('\n') + '\n\n');
  const out = new Uint8Array(head.length + pdf.length);
  out.set(head);
  out.set(pdf, head.length);
  return out;
}

/** Verschlüsselt Kopf und PDF zu einem Paket. */
export async function verpacken(key, kopf, pdf, iv = crypto.getRandomValues(new Uint8Array(12)), subtle = crypto.subtle) {
  if (!istPdf(pdf)) throw new Error('kein-pdf');
  if (pdf.length > MAX_PDF) throw new Error('zu-gross');
  const geheim = new Uint8Array(await subtle.encrypt(
    { name: 'AES-GCM', iv, additionalData: enc.encode(SALZ) }, key, klartext(kopf, pdf),
  ));
  const out = new Uint8Array(12 + geheim.length);
  out.set(iv);
  out.set(geheim, 12);
  return out;
}

/** Gegenrichtung (Tests und Kontrolle im Browser): Paket → { kopf, pdf }. */
export async function auspacken(key, paket, subtle = crypto.subtle) {
  const klar = new Uint8Array(await subtle.decrypt(
    { name: 'AES-GCM', iv: paket.slice(0, 12), additionalData: enc.encode(SALZ) }, key, paket.slice(12),
  ));
  let ende = -1;
  for (let i = 0; i < Math.min(klar.length - 1, 4096); i++) {
    if (klar[i] === 10 && klar[i + 1] === 10) { ende = i; break; }
  }
  if (ende < 0) throw new Error('kein-kopf');
  const zeilen = dec.decode(klar.slice(0, ende)).split('\n');
  if (zeilen[0] !== KOPFZEILE) throw new Error('kein-kopf');
  const kopf = {};
  for (const z of zeilen.slice(1)) {
    const i = z.indexOf('=');
    if (i > 0 && FELDER.includes(z.slice(0, i))) kopf[z.slice(0, i)] = z.slice(i + 1);
  }
  return { kopf, pdf: klar.slice(ende + 2) };
}
