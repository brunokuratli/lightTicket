// Zwischenlager der Billett-Schleuse. Kennt kein Konto und keinen Inhalt:
// Es nimmt ein verschlüsseltes Paket unter einer Nummer an, gibt es unter
// derselben Nummer heraus und löscht es, sobald das Light Phone es bestätigt
// oder die Frist abläuft.
//
//   PUT    /s/api/b/<nummer>   Paket ablegen (201; 409, wenn die Nummer belegt ist)
//   GET    /s/api/b/<nummer>   Paket holen (200 oder 404)
//   DELETE /s/api/b/<nummer>   löschen (204, auch wenn schon weg)
//   GET    /s/api/da/<nummer>  liegt es noch da? ({ da: true | false })
//
// Die Nummer (32 Hex-Zeichen) entsteht im Browser und im Light Phone aus dem
// Abholcode (public/s/lib/paket.js); wer sie nicht kennt, kann sie nicht raten.

import { MAX_PAKET } from '../public/s/lib/paket.js';

export const TTL_SEKUNDEN = 48 * 3600;
const PFAD = /^\/s\/api\/(b|da)\/([0-9a-f]{32})$/;
/** IV und Prüfwert allein sind 28 Byte; darunter ist es kein Paket. */
const MIN_PAKET = 64;

const KOPF = { 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' };

function json(status, body) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...KOPF, 'Content-Type': 'application/json; charset=utf-8' },
  });
}

const fehler = (status, text) => json(status, { fehler: text });

export function createRelay({ store, now = () => Date.now(), limiter = null, ttl = TTL_SEKUNDEN }) {
  async function ablegen(request, id, ip) {
    if (limiter) {
      const { success } = await limiter.limit({ key: `put:${ip || 'unbekannt'}` });
      if (!success) return fehler(429, 'Zu viele Billette in kurzer Zeit. Bitte in einer Minute nochmals.');
    }
    const angekuendigt = Number(request.headers.get('Content-Length') || 0);
    if (angekuendigt > MAX_PAKET) return fehler(413, 'Das Billett ist grösser als 5 MB.');
    const bytes = new Uint8Array(await request.arrayBuffer());
    if (bytes.length > MAX_PAKET) return fehler(413, 'Das Billett ist grösser als 5 MB.');
    if (bytes.length < MIN_PAKET) return fehler(400, 'Das ist kein Paket der Schleuse.');
    if (await store.has(id, now())) return fehler(409, 'Diese Nummer ist schon belegt.');
    const expires = now() + ttl * 1000;
    await store.put(id, bytes, expires);
    return json(201, { ok: true, bis: new Date(expires).toISOString() });
  }

  return {
    /** [ip] nur für die Mengenbremse; sie wird nicht gespeichert. */
    async fetch(request, { ip = '' } = {}) {
      const treffer = PFAD.exec(new URL(request.url).pathname);
      if (!treffer) return fehler(404, 'Nicht gefunden.');
      const id = treffer[2];
      if (treffer[1] === 'da') {
        if (request.method !== 'GET') return fehler(405, 'Nicht erlaubt.');
        return json(200, { da: await store.has(id, now()) });
      }
      switch (request.method) {
        case 'PUT':
          return ablegen(request, id, ip);
        case 'GET': {
          const bytes = await store.get(id, now());
          if (!bytes) return fehler(404, 'Unter diesem Code liegt kein Billett.');
          return new Response(bytes, { status: 200, headers: { ...KOPF, 'Content-Type': 'application/octet-stream' } });
        }
        case 'DELETE':
          await store.delete(id);
          return new Response(null, { status: 204, headers: KOPF });
        default:
          return fehler(405, 'Nicht erlaubt.');
      }
    },

    /** Abgelaufene Pakete löschen (stündlich per Cron). */
    cleanup: () => store.sweep(now()),
  };
}
