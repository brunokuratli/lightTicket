// Portal: Konto, persönliche Weiterleitungsadresse, Billett-Abholung, Mini-Abo (Platzhalter).
//
// createPortal(config) liefert drei Einstiege, die worker.js an Cloudflare hängt:
//   fetch(request)          HTTP: Portal-Seite und /api/*
//   email({from,to,raw})    eingehende Mail an <adresse>@MAIL_DOMAIN
//   cleanup()               abgelaufene Billette löschen (Cron)

import { parseMail, header, addressOf } from './mime.js';
import { extractTickets } from './extract.js';
import { hashPassword, verifyPassword, newToken, sha256Hex, randomString, seal, open } from './crypto.js';
import { portalPage } from './page.js';

const DAY = 24 * 3600;
const WEB_SESSION_TTL = 30 * DAY;
const DEVICE_SESSION_TTL = 365 * DAY;
const LOCK_AFTER = 8;
const LOCK_SECONDS = 15 * 60;
const MAX_PENDING = 20;
const MAX_SENDERS = 3;
const MAX_BODY = 16 * 1024;
const EMAIL_RE = /^[^\s@<>()",;:]+@[^\s@<>()",;:]+\.[a-z]{2,}$/i;

export function createPortal(cfg) {
  const {
    store,
    dataKey,
    mailDomain,
    allowedLinkHosts = ['sbb.ch'],
    trustedSenderDomains = ['sbb.ch'],
    aboRequired = false,
    ticketTtlHours = 72,
    now = () => Date.now(),
    fetchImpl = null,
    secureCookie = true,
  } = cfg;
  if (!store || !mailDomain) throw new Error('store und mailDomain sind nötig');

  /* ---------------- Hilfen ---------------- */

  const json = (status, body, headers = {}) => new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store', ...headers },
  });
  const fail = (status, fehler) => json(status, { fehler });

  const cookie = (token, maxAge) =>
    `sid=${token}; Path=/; HttpOnly; SameSite=Strict; Max-Age=${maxAge}${secureCookie ? '; Secure' : ''}`;

  async function readJson(request) {
    if (!/^application\/json\b/i.test(request.headers.get('content-type') || '')) return null;
    const text = await request.text();
    if (text.length > MAX_BODY) return null;
    try { return JSON.parse(text); } catch { return null; }
  }

  const normEmail = (e) => String(e || '').trim().toLowerCase();

  async function account(id) { return id ? store.get(`acct:${id}`) : null; }

  async function newAddress() {
    for (let i = 0; i < 5; i++) {
      const local = randomString(10);
      if (!(await store.get(`addr:${local}`))) return local;
    }
    throw new Error('keine freie Adresse');
  }

  async function startSession(acct, kind, label) {
    const token = newToken();
    const hash = await sha256Hex(token);
    const ttl = kind === 'web' ? WEB_SESSION_TTL : DEVICE_SESSION_TTL;
    const rec = { accountId: acct.id, kind, label: String(label || '').slice(0, 40), created: now() };
    await store.put(`sess:${hash}`, rec, { ttl });
    await store.put(`acctsess:${acct.id}:${hash}`, rec, { ttl });
    return { token, ttl };
  }

  /** Konto aus Cookie (Browser) oder «Authorization: Bearer» (App). */
  async function auth(request) {
    let token = null;
    const h = request.headers.get('authorization') || '';
    if (/^Bearer\s+/i.test(h)) token = h.replace(/^Bearer\s+/i, '').trim();
    else {
      const m = /(?:^|;\s*)sid=([A-Za-z0-9_-]+)/.exec(request.headers.get('cookie') || '');
      if (m) token = m[1];
    }
    if (!token) return null;
    const hash = await sha256Hex(token);
    const sess = await store.get(`sess:${hash}`);
    if (!sess) return null;
    const acct = await account(sess.accountId);
    return acct ? { acct, sess, hash, viaCookie: !/^Bearer/i.test(h) } : null;
  }

  async function checkPassword(email, password) {
    const failKey = `fail:${email}`;
    const f = (await store.get(failKey)) || { n: 0 };
    if (f.n >= LOCK_AFTER) return { locked: true };
    const ref = await store.get(`email:${email}`);
    const acct = ref && (await account(ref.id));
    // Auch ohne Konto rechnen, damit die Antwortzeit nichts verrät.
    const ok = await verifyPassword(String(password || ''), acct ? acct.pw : 'pbkdf2$100000$AAAAAAAAAAAAAAAAAAAAAA==$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=');
    if (!acct || !ok) {
      await store.put(failKey, { n: f.n + 1 }, { ttl: LOCK_SECONDS });
      return { acct: null };
    }
    await store.delete(failKey);
    return { acct };
  }

  function aboActive(acct) {
    if (!aboRequired) return true;
    const a = acct.abo || {};
    return (a.status === 'aktiv' || a.status === 'test') && (!a.bis || a.bis > now());
  }

  async function pendingTickets(acctId) {
    const keys = await store.list(`tix:${acctId}:`);
    const out = [];
    for (const k of keys) {
      const t = await store.get(k);
      if (!t) continue;
      if (t.expires <= now()) { await dropTicket(acctId, t.id); continue; }
      out.push(t);
    }
    return out.sort((a, b) => b.received - a.received);
  }

  async function dropTicket(acctId, id) {
    await store.deleteBlob(`tix/${acctId}/${id}`);
    await store.delete(`tix:${acctId}:${id}`);
  }

  function publicAccount(acct, pending) {
    return {
      email: acct.email,
      adresse: `${acct.address}@${mailDomain}`,
      absender: [acct.email, ...(acct.senders || [])],
      abo: { ...(acct.abo || { status: 'keins' }), noetig: aboRequired, aktiv: aboActive(acct) },
      billette: pending.length,
    };
  }

  /* ---------------- HTTP ---------------- */

  async function handle(request) {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, '') || '/';
    const method = request.method;

    if (method === 'GET' && path === '/') {
      return new Response(portalPage(), {
        headers: {
          'content-type': 'text/html; charset=utf-8',
          'cache-control': 'no-store',
          'content-security-policy': "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'",
          'x-content-type-options': 'nosniff',
          'referrer-policy': 'no-referrer',
        },
      });
    }
    if (method === 'GET' && path === '/healthz') return json(200, { ok: true });
    if (!path.startsWith('/api/')) return fail(404, 'Nicht gefunden.');

    // Konto anlegen und anmelden (Browser)
    if (method === 'POST' && path === '/api/register') {
      const body = await readJson(request);
      if (!body) return fail(415, 'JSON erwartet.');
      const email = normEmail(body.email);
      const password = String(body.password || '');
      if (!EMAIL_RE.test(email) || email.length > 120) return fail(400, 'Bitte eine gültige Mailadresse angeben.');
      if (password.length < 10 || password.length > 200) return fail(400, 'Das Passwort braucht mindestens 10 Zeichen.');
      if (email.endsWith('@' + mailDomain)) return fail(400, 'Bitte die eigene Mailadresse angeben.');
      if (await store.get(`email:${email}`)) return fail(409, 'Zu dieser Mailadresse gibt es schon ein Konto.');
      const acct = {
        id: randomString(16),
        email,
        pw: await hashPassword(password),
        address: await newAddress(),
        senders: [],
        created: now(),
        abo: { status: 'test' },
      };
      await store.put(`acct:${acct.id}`, acct);
      await store.put(`email:${email}`, { id: acct.id });
      await store.put(`addr:${acct.address}`, { id: acct.id });
      const s = await startSession(acct, 'web', 'Browser');
      return json(201, publicAccount(acct, []), { 'set-cookie': cookie(s.token, s.ttl) });
    }

    if (method === 'POST' && (path === '/api/login' || path === '/api/device/login')) {
      const body = await readJson(request);
      if (!body) return fail(415, 'JSON erwartet.');
      const res = await checkPassword(normEmail(body.email), body.password);
      if (res.locked) return fail(429, 'Zu viele Versuche. Bitte in 15 Minuten wieder.');
      if (!res.acct) return fail(401, 'Mailadresse oder Passwort falsch.');
      if (path === '/api/device/login') {
        const s = await startSession(res.acct, 'device', body.device || 'Light Phone');
        return json(200, { token: s.token, adresse: `${res.acct.address}@${mailDomain}` });
      }
      const s = await startSession(res.acct, 'web', 'Browser');
      return json(200, publicAccount(res.acct, await pendingTickets(res.acct.id)), { 'set-cookie': cookie(s.token, s.ttl) });
    }

    const who = await auth(request);
    if (!who) return fail(401, 'Bitte anmelden.');
    const { acct } = who;
    // Ändernde Anfragen aus dem Browser nur als JSON (kein Formular von fremden Seiten).
    if (who.viaCookie && method !== 'GET' && method !== 'DELETE' &&
        !/^application\/json\b/i.test(request.headers.get('content-type') || '')) {
      return fail(415, 'JSON erwartet.');
    }

    if (method === 'POST' && path === '/api/logout') {
      await store.delete(`sess:${who.hash}`);
      await store.delete(`acctsess:${acct.id}:${who.hash}`);
      return json(200, { ok: true }, who.viaCookie ? { 'set-cookie': cookie('x', 0) } : {});
    }

    if (method === 'GET' && path === '/api/me') {
      return json(200, publicAccount(acct, await pendingTickets(acct.id)));
    }

    if (method === 'POST' && path === '/api/address/renew') {
      const old = acct.address;
      acct.address = await newAddress();
      await store.put(`addr:${acct.address}`, { id: acct.id });
      await store.put(`acct:${acct.id}`, acct);
      await store.delete(`addr:${old}`);
      return json(200, publicAccount(acct, await pendingTickets(acct.id)));
    }

    if (method === 'PUT' && path === '/api/senders') {
      const body = await readJson(request);
      const list = Array.isArray(body?.absender) ? body.absender.map(normEmail).filter(Boolean) : null;
      if (!list || list.length > MAX_SENDERS || !list.every((e) => EMAIL_RE.test(e))) {
        return fail(400, `Höchstens ${MAX_SENDERS} gültige Mailadressen.`);
      }
      acct.senders = [...new Set(list.filter((e) => e !== acct.email))];
      await store.put(`acct:${acct.id}`, acct);
      return json(200, publicAccount(acct, await pendingTickets(acct.id)));
    }

    if (method === 'GET' && path === '/api/devices') {
      const keys = await store.list(`acctsess:${acct.id}:`);
      const list = [];
      for (const k of keys) {
        const s = await store.get(k);
        const hash = k.split(':').pop();
        if (s) list.push({ id: hash.slice(0, 16), art: s.kind, name: s.label, seit: s.created, dieses: hash === who.hash });
      }
      return json(200, { geraete: list });
    }

    let m = /^\/api\/devices\/([0-9a-f]{16})$/.exec(path);
    if (method === 'DELETE' && m) {
      const keys = await store.list(`acctsess:${acct.id}:${m[1]}`);
      for (const k of keys) {
        const hash = k.split(':').pop();
        await store.delete(`sess:${hash}`);
        await store.delete(k);
      }
      return json(200, { ok: keys.length > 0 });
    }

    if (method === 'GET' && path === '/api/tickets') {
      if (!aboActive(acct)) return fail(402, 'Für die Abholung braucht es das Mini-Abo.');
      const list = await pendingTickets(acct.id);
      return json(200, {
        billette: list.map((t) => ({ id: t.id, name: t.name, groesse: t.size, quelle: t.source, eingang: t.received, ablauf: t.expires })),
      });
    }

    m = /^\/api\/tickets\/([a-z0-9]{12})$/.exec(path);
    if (m && method === 'GET') {
      if (!aboActive(acct)) return fail(402, 'Für die Abholung braucht es das Mini-Abo.');
      const t = await store.get(`tix:${acct.id}:${m[1]}`);
      if (!t || t.expires <= now()) return fail(404, 'Billett nicht gefunden.');
      const sealed = await store.getBlob(`tix/${acct.id}/${t.id}`);
      if (!sealed) return fail(404, 'Billett nicht gefunden.');
      const pdf = await open(dataKey, sealed, `${acct.id}/${t.id}`);
      return new Response(pdf, {
        headers: {
          'content-type': 'application/pdf',
          'content-disposition': `attachment; filename*=UTF-8''${encodeURIComponent(t.name)}`,
          'cache-control': 'no-store',
          'x-content-type-options': 'nosniff',
        },
      });
    }
    if (m && method === 'DELETE') {
      await dropTicket(acct.id, m[1]);
      return json(200, { ok: true });
    }

    if (method === 'GET' && path === '/api/abo') {
      return json(200, { abo: publicAccount(acct, []).abo, zahlung: 'platzhalter' });
    }
    if (method === 'POST' && path === '/api/abo/checkout') {
      // Platzhalter: kein Zahlungsanbieter, kein Schlüssel, keine Zahlung.
      return json(501, {
        platzhalter: true,
        fehler: 'Bezahlen ist noch nicht angeschlossen. In der Testphase ist die Abholung frei.',
      });
    }

    if (method === 'DELETE' && path === '/api/account') {
      for (const t of await pendingTickets(acct.id)) await dropTicket(acct.id, t.id);
      for (const k of await store.list(`acctsess:${acct.id}:`)) {
        await store.delete(`sess:${k.split(':').pop()}`);
        await store.delete(k);
      }
      await store.delete(`addr:${acct.address}`);
      await store.delete(`email:${acct.email}`);
      await store.delete(`acct:${acct.id}`);
      return json(200, { ok: true }, who.viaCookie ? { 'set-cookie': cookie('x', 0) } : {});
    }

    return fail(404, 'Nicht gefunden.');
  }

  async function fetch(request) {
    try {
      return await handle(request);
    } catch (e) {
      console.error('portal', e && e.message);
      return fail(500, 'Interner Fehler.');
    }
  }

  /* ---------------- Mail ---------------- */

  /** Ergebnis: { ok, grund, anzahl }. Bei ok=false weist der Worker die Mail ab. */
  async function email({ from, to, raw }) {
    const [local, domain] = String(to || '').toLowerCase().split('@');
    if (domain !== mailDomain || !/^[a-z0-9]{6,20}$/.test(local || '')) return { ok: false, grund: 'Unbekannte Adresse.' };
    const ref = await store.get(`addr:${local}`);
    const acct = ref && (await account(ref.id));
    if (!acct) return { ok: false, grund: 'Unbekannte Adresse.' };

    const root = parseMail(raw);
    const authResults = (root.headers.get('authentication-results') || []).join(' ');
    if (/\bdmarc=fail\b/i.test(authResults)) return { ok: false, grund: 'Absender nicht bestätigt (DMARC).' };

    const allowed = new Set([acct.email, ...(acct.senders || [])]);
    const envFrom = addressOf(from);
    const headerFrom = addressOf(header(root, 'from'));
    const headerDomain = headerFrom.split('@')[1] || '';
    const trusted = trustedSenderDomains.some((d) => headerDomain === d || headerDomain.endsWith('.' + d)) &&
      new RegExp(`\\bdmarc=pass\\b[^;]*header\\.from=${headerDomain.replace(/\./g, '\\.')}`, 'i').test(authResults);
    if (!allowed.has(envFrom) && !allowed.has(headerFrom) && !trusted) {
      return { ok: false, grund: 'Dieser Absender ist für die Adresse nicht freigegeben.' };
    }

    const pending = await pendingTickets(acct.id);
    if (pending.length >= MAX_PENDING) return { ok: false, grund: 'Zu viele Billette warten auf Abholung.' };

    const { tickets, reason } = await extractTickets(root, { fetchImpl, allowedHosts: allowedLinkHosts });
    if (!tickets.length) {
      return {
        ok: false,
        grund: reason === 'link-ohne-pdf'
          ? 'Der Link in der Mail lieferte kein Billett-PDF. Bitte das PDF als Anhang weiterleiten.'
          : 'In der Mail ist kein Billett-PDF. Bitte die Kaufbestätigung mit PDF weiterleiten.',
      };
    }
    const room = MAX_PENDING - pending.length;
    let n = 0;
    for (const t of tickets.slice(0, room)) {
      const id = randomString(12);
      const sealed = await seal(dataKey, t.bytes, `${acct.id}/${id}`);
      await store.putBlob(`tix/${acct.id}/${id}`, sealed);
      await store.put(`tix:${acct.id}:${id}`, {
        id, name: t.name, size: t.bytes.length, source: t.source,
        received: now(), expires: now() + ticketTtlHours * 3600 * 1000,
      });
      n++;
    }
    return { ok: true, grund: null, anzahl: n };
  }

  /** Abgelaufene Billette löschen; gibt die Anzahl zurück. */
  async function cleanup() {
    let n = 0;
    for (const k of await store.list('tix:')) {
      const t = await store.get(k);
      const acctId = k.split(':')[1];
      if (!t || t.expires <= now()) { await dropTicket(acctId, t ? t.id : k.split(':')[2]); n++; }
    }
    return n;
  }

  return { fetch, email, cleanup };
}

/** Bricht ab, wenn ein Live-Zahlungsschlüssel gesetzt ist (Prototyp: nur Platzhalter). */
export function assertNoLiveKeys(env) {
  for (const [k, v] of Object.entries(env || {})) {
    if (typeof v === 'string' && /^(sk|rk)_live_/.test(v)) {
      throw new Error(`Live-Zahlungsschlüssel in ${k} ist im Prototyp nicht erlaubt`);
    }
  }
}
