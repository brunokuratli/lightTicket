// Kryptografie mit Web Crypto (läuft gleich in Cloudflare Workers und Node ≥ 20).

const enc = new TextEncoder();
// Ohne 0/o/1/l/i: gut abzutippen und vorzulesen.
const ALPHABET = 'abcdefghjkmnpqrstuvwxyz23456789';
// Cloudflare Workers erlauben höchstens 100 000 PBKDF2-Runden.
const PBKDF2_ROUNDS = 100_000;

export function randomString(len) {
  const out = [];
  const buf = new Uint8Array(len * 2);
  crypto.getRandomValues(buf);
  for (const b of buf) {
    if (b < 248) out.push(ALPHABET[b % ALPHABET.length]); // 248 = 8 × 31, ohne Verzerrung
    if (out.length === len) break;
  }
  return out.length === len ? out.join('') : randomString(len);
}

export function b64(bytes) {
  let s = '';
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s);
}

export function unb64(s) {
  return Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
}

/** Zufälliges Token (32 Byte, URL-sicher). */
export function newToken() {
  const b = new Uint8Array(32);
  crypto.getRandomValues(b);
  return b64(b).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export async function sha256Hex(text) {
  const d = new Uint8Array(await crypto.subtle.digest('SHA-256', enc.encode(text)));
  return [...d].map((x) => x.toString(16).padStart(2, '0')).join('');
}

function equalBytes(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}

async function pbkdf2(password, salt, rounds) {
  const key = await crypto.subtle.importKey('raw', enc.encode(password), 'PBKDF2', false, ['deriveBits']);
  const bits = await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: rounds }, key, 256);
  return new Uint8Array(bits);
}

/** → «pbkdf2$runden$salz$hash» */
export async function hashPassword(password) {
  const salt = new Uint8Array(16);
  crypto.getRandomValues(salt);
  const hash = await pbkdf2(password, salt, PBKDF2_ROUNDS);
  return `pbkdf2$${PBKDF2_ROUNDS}$${b64(salt)}$${b64(hash)}`;
}

export async function verifyPassword(password, stored) {
  const [kind, rounds, salt, hash] = String(stored || '').split('$');
  if (kind !== 'pbkdf2') return false;
  const got = await pbkdf2(password, unb64(salt), Number(rounds));
  return equalBytes(got, unb64(hash));
}

async function aesKey(keyB64) {
  const raw = unb64(keyB64 || '');
  if (raw.length !== 32) throw new Error('DATA_KEY fehlt oder ist nicht 32 Byte (base64)');
  return crypto.subtle.importKey('raw', raw, 'AES-GCM', false, ['encrypt', 'decrypt']);
}

/**
 * Billett-PDF ruhend verschlüsseln (AES-256-GCM). Der Schlüssel liegt als
 * Secret im Worker, nicht beim Speicher. Kein Ende-zu-Ende (siehe README).
 * aad bindet das Chiffrat an Konto und Billett.
 */
export async function seal(keyB64, bytes, aad) {
  const iv = new Uint8Array(12);
  crypto.getRandomValues(iv);
  const ct = new Uint8Array(await crypto.subtle.encrypt(
    { name: 'AES-GCM', iv, additionalData: enc.encode(aad) }, await aesKey(keyB64), bytes,
  ));
  const out = new Uint8Array(12 + ct.length);
  out.set(iv);
  out.set(ct, 12);
  return out;
}

export async function open(keyB64, sealed, aad) {
  const pt = await crypto.subtle.decrypt(
    { name: 'AES-GCM', iv: sealed.subarray(0, 12), additionalData: enc.encode(aad) },
    await aesKey(keyB64), sealed.subarray(12),
  );
  return new Uint8Array(pt);
}
