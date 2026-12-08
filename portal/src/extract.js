// Billett aus einer weitergeleiteten Kaufbestätigung holen.
//
// Drei Fälle (siehe docs/ANALYSE-SBB-MAILS.md):
//  a) PDF-Anhang, auch in einer «als Anhang» weitergeleiteten Mail → übernehmen
//  b) nur ein Link auf einen erlaubten Host → PDF abrufen, nur echtes PDF annehmen
//  c) nur Text oder Bild → ablehnen; der QR-Code wird nie nachgebaut
// Der Mailtext selbst wird nie gespeichert («Die E-Mail-Bestätigung gilt NICHT
// als Fahrausweis», AGB Kauf Webshop).

import { leaves, decodeText } from './mime.js';

export const MAX_PDF_BYTES = 5 * 1024 * 1024;
export const MAX_TICKETS_PER_MAIL = 5;
const MAX_LINK_FETCHES = 4;
const MAX_REDIRECTS = 3;

/** Beginnt mit «%PDF-» (Magic Bytes), unabhängig vom angegebenen Typ. */
export function isPdf(bytes) {
  return bytes && bytes.length > 5 &&
    bytes[0] === 0x25 && bytes[1] === 0x50 && bytes[2] === 0x44 && bytes[3] === 0x46 && bytes[4] === 0x2d;
}

/** Dateiname ohne Pfad und Sonderzeichen, immer mit «.pdf». */
export function safePdfName(name, fallback = 'Billett') {
  let base = String(name || '').split(/[\\/]/).pop().replace(/\.pdf$/i, '');
  base = base.normalize('NFC').replace(/[^\p{L}\p{N} ._-]+/gu, '_').replace(/^[.\s_]+/, '').trim().slice(0, 80);
  return (base || fallback) + '.pdf';
}

/** a) PDF-Anhänge (nach Inhalt geprüft), höchstens MAX_TICKETS_PER_MAIL. */
export function pdfAttachments(root) {
  const found = [];
  for (const leaf of leaves(root)) {
    const looksPdf = leaf.type === 'application/pdf' || /\.pdf$/i.test(leaf.filename) ||
      leaf.type === 'application/octet-stream' || leaf.type === 'application/x-pdf';
    if (!looksPdf || !isPdf(leaf.bytes)) continue;
    if (leaf.bytes.length > MAX_PDF_BYTES) continue;
    found.push({ name: safePdfName(leaf.filename), bytes: leaf.bytes });
    if (found.length >= MAX_TICKETS_PER_MAIL) break;
  }
  return found;
}

export function hostAllowed(host, allowedHosts) {
  const h = String(host || '').toLowerCase().replace(/\.$/, '');
  return allowedHosts.some((a) => h === a || h.endsWith('.' + a));
}

const HINT = /(billett|ticket|download|pdf|bestell|order|fahrausweis|biglietto|billet)/i;
const SKIP = /(abmelden|unsubscribe|datenschutz|privacy|agb|impressum|legal|kontakt|contact|facebook|instagram|twitter|linkedin|youtube|\.(png|jpe?g|gif|svg|css)(\?|$))/i;

/**
 * b) Links auf erlaubte Hosts aus Text- und HTML-Teilen, die nach Billett
 * aussehen; die mit Hinweiswort zuerst.
 */
export function ticketLinks(root, allowedHosts) {
  const urls = [];
  for (const leaf of leaves(root)) {
    if (!/^text\/(html|plain)$/.test(leaf.type)) continue;
    const text = decodeText(leaf.bytes, leaf.params.charset || 'utf-8');
    const re = /https:\/\/[^\s"'<>()]+/g;
    let m;
    while ((m = re.exec(text))) {
      const u = m[0].replace(/&amp;/g, '&').replace(/[.,;:!?\]]+$/, '');
      let url;
      try { url = new URL(u); } catch { continue; }
      if (url.username || url.password) continue;
      if (!hostAllowed(url.hostname, allowedHosts)) continue;
      if (SKIP.test(url.pathname + url.search)) continue;
      urls.push(url.toString());
    }
  }
  const unique = [...new Set(urls)];
  return unique.filter((u) => HINT.test(u)).concat(unique.filter((u) => !HINT.test(u)));
}

/** Liest höchstens limit Bytes; null, wenn grösser. */
async function readLimited(res, limit) {
  const len = Number(res.headers.get('content-length') || 0);
  if (len > limit) return null;
  if (!res.body || !res.body.getReader) {
    const b = new Uint8Array(await res.arrayBuffer());
    return b.length > limit ? null : b;
  }
  const reader = res.body.getReader();
  const chunks = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.length;
    if (total > limit) { try { await reader.cancel(); } catch { /* egal */ } return null; }
    chunks.push(value);
  }
  const out = new Uint8Array(total);
  let off = 0;
  for (const c of chunks) { out.set(c, off); off += c.length; }
  return out;
}

/** Holt ein PDF; folgt Weiterleitungen nur innerhalb der erlaubten Hosts. */
export async function fetchPdf(url, { fetchImpl, allowedHosts }) {
  let current = url;
  for (let hop = 0; hop <= MAX_REDIRECTS; hop++) {
    const u = new URL(current);
    if (u.protocol !== 'https:' || !hostAllowed(u.hostname, allowedHosts)) return null;
    const res = await fetchImpl(current, {
      redirect: 'manual',
      headers: { accept: 'application/pdf' },
    });
    if (res.status >= 300 && res.status < 400) {
      const loc = res.headers.get('location');
      if (!loc) return null;
      current = new URL(loc, current).toString();
      continue;
    }
    if (res.status !== 200) return null;
    const bytes = await readLimited(res, MAX_PDF_BYTES);
    if (!bytes || !isPdf(bytes)) return null;
    const cd = res.headers.get('content-disposition') || '';
    const m = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(cd);
    const name = m ? decodeURIComponent(m[1]) : u.pathname.split('/').pop();
    return { name: safePdfName(name), bytes };
  }
  return null;
}

/**
 * Ganze Auswertung einer Mail. Ergebnis:
 * { tickets: [{name, bytes, source}], reason } – reason nur, wenn nichts gefunden.
 */
export async function extractTickets(root, { fetchImpl, allowedHosts }) {
  const attached = pdfAttachments(root).map((t) => ({ ...t, source: 'anhang' }));
  if (attached.length) return { tickets: attached, reason: null };

  const links = ticketLinks(root, allowedHosts).slice(0, MAX_LINK_FETCHES);
  const tickets = [];
  for (const link of links) {
    try {
      const t = fetchImpl ? await fetchPdf(link, { fetchImpl, allowedHosts }) : null;
      if (t) tickets.push({ ...t, source: 'link' });
    } catch { /* nächster Link */ }
    if (tickets.length >= MAX_TICKETS_PER_MAIL) break;
  }
  if (tickets.length) return { tickets, reason: null };
  return { tickets: [], reason: links.length ? 'link-ohne-pdf' : 'kein-billett' };
}
