import test from 'node:test';
import assert from 'node:assert/strict';
import { makePortal, browser, mailWithPdf, mailWithLink, mailForwardedAsAttachment, PDF, DOMAIN } from './helpers.js';
import { assertNoLiveKeys } from '../src/app.js';

const enc = (s) => new TextEncoder().encode(s);

async function withAccount(opts) {
  const ctx = makePortal(opts);
  const web = browser(ctx.portal);
  const r = await web('POST', '/api/register', { email: 'Anna@Example.com', password: 'lang-genug-123' });
  assert.equal(r.status, 201);
  return { ...ctx, web, me: r.data };
}

async function device(portal, password = 'lang-genug-123') {
  const res = await portal.fetch(new Request('https://p/api/device/login', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ email: 'anna@example.com', password, device: 'Light Phone III' }),
  }));
  return { status: res.status, data: await res.json() };
}

const bearer = (portal, token, method, path) =>
  portal.fetch(new Request('https://p' + path, { method, headers: { authorization: `Bearer ${token}` } }));

test('Konto eröffnen gibt persönliche Adresse und Testphase', async () => {
  const { me, web } = await withAccount();
  assert.match(me.adresse, new RegExp(`^[a-z2-9]{10}@${DOMAIN.replace(/\./g, '\\.')}$`));
  assert.equal(me.email, 'anna@example.com');
  assert.equal(me.abo.status, 'test');
  assert.equal(me.abo.aktiv, true);
  const again = await web('POST', '/api/register', { email: 'anna@example.com', password: 'lang-genug-123' });
  assert.equal(again.status, 409);
  const short = await browser((makePortal()).portal)('POST', '/api/register', { email: 'b@example.com', password: 'kurz' });
  assert.equal(short.status, 400);
});

test('Ganzer Weg: Mail weiterleiten → Gerät meldet sich an → holt PDF → löscht', async () => {
  const { portal, me, store } = await withAccount();
  const r = await portal.email({ from: 'anna@example.com', to: me.adresse, raw: enc(mailWithPdf({ to: me.adresse })) });
  assert.deepEqual(r, { ok: true, grund: null, anzahl: 1 });

  // Ruhend verschlüsselt: kein Klartext-PDF im Speicher
  const [blob] = [...store.blobs.values()];
  assert.ok(!new TextDecoder('latin1').decode(blob).includes('%PDF'));

  const d = await device(portal);
  assert.equal(d.status, 200);
  assert.ok(d.data.token.length > 30);

  const list = await (await bearer(portal, d.data.token, 'GET', '/api/tickets')).json();
  assert.equal(list.billette.length, 1);
  assert.equal(list.billette[0].name, 'Billett.pdf');
  assert.equal(list.billette[0].quelle, 'anhang');

  const pdf = await bearer(portal, d.data.token, 'GET', `/api/tickets/${list.billette[0].id}`);
  assert.equal(pdf.headers.get('content-type'), 'application/pdf');
  assert.deepEqual(new Uint8Array(await pdf.arrayBuffer()), PDF);

  assert.equal((await bearer(portal, d.data.token, 'DELETE', `/api/tickets/${list.billette[0].id}`)).status, 200);
  const after = await (await bearer(portal, d.data.token, 'GET', '/api/tickets')).json();
  assert.equal(after.billette.length, 0);
  assert.equal(store.blobs.size, 0);
});

test('Weiterleitung als Anhang und per Link funktionieren', async () => {
  const link = 'https://www.sbb.ch/ticketing/download?id=42';
  const fetchImpl = async (url) => {
    assert.equal(url, link);
    return new Response(PDF, { status: 200, headers: { 'content-type': 'application/pdf', 'content-disposition': 'attachment; filename="Billett-42.pdf"' } });
  };
  const { portal, me, web } = await withAccount({ fetchImpl });
  assert.equal((await portal.email({ from: 'anna@example.com', to: me.adresse, raw: enc(mailForwardedAsAttachment({ to: me.adresse })) })).ok, true);
  assert.equal((await portal.email({ from: 'anna@example.com', to: me.adresse, raw: enc(mailWithLink({ to: me.adresse, link })) })).ok, true);
  const list = (await web('GET', '/api/tickets')).data.billette;
  assert.deepEqual(list.map((t) => t.quelle).sort(), ['anhang', 'link']);
  assert.ok(list.some((t) => t.name === 'Billett-42.pdf'));
});

test('Fremder Absender, DMARC-Fehler, unbekannte Adresse und Mail ohne Billett werden abgewiesen', async () => {
  const { portal, me } = await withAccount();
  const fremd = await portal.email({ from: 'mallory@example.org', to: me.adresse, raw: enc(mailWithPdf({ from: 'mallory@example.org', to: me.adresse })) });
  assert.equal(fremd.ok, false);
  assert.match(fremd.grund, /nicht freigegeben/);

  const dmarc = await portal.email({ from: 'anna@example.com', to: me.adresse, raw: enc(mailWithPdf({ to: me.adresse, auth: 'dmarc=fail header.from=example.com' })) });
  assert.equal(dmarc.ok, false);

  assert.equal((await portal.email({ from: 'anna@example.com', to: `zzzzzzzzzz@${DOMAIN}`, raw: enc(mailWithPdf({})) })).ok, false);
  assert.equal((await portal.email({ from: 'anna@example.com', to: me.adresse.replace(DOMAIN, 'other.test'), raw: enc(mailWithPdf({})) })).ok, false);

  const leer = await portal.email({ from: 'anna@example.com', to: me.adresse, raw: enc('From: anna@example.com\r\nContent-Type: text/plain\r\n\r\nHallo') });
  assert.equal(leer.ok, false);
  assert.match(leer.grund, /kein Billett-PDF/);
});

test('Mailregel: Original direkt von der SBB mit DMARC-pass wird angenommen', async () => {
  const { portal, me } = await withAccount();
  const raw = mailWithPdf({ from: 'noreply@sbb.ch', to: me.adresse, auth: 'dmarc=pass (p=REJECT) header.from=sbb.ch' });
  // Umschlag-Absender ist bei automatischer Weiterleitung oft umgeschrieben (SRS)
  const r = await portal.email({ from: 'SRS0=abcd=xy=sbb.ch=noreply@forwarder.example', to: me.adresse, raw: enc(raw) });
  assert.equal(r.ok, true);
  const gefaelscht = mailWithPdf({ from: 'noreply@sbb.ch', to: me.adresse, auth: 'dmarc=none header.from=sbb.ch' });
  assert.equal((await portal.email({ from: 'x@forwarder.example', to: me.adresse, raw: enc(gefaelscht) })).ok, false);
});

test('Zusätzliche Absender lassen sich freigeben', async () => {
  const { portal, me, web } = await withAccount();
  const put = await web('PUT', '/api/senders', { absender: ['Arbeit@Firma.example'] });
  assert.deepEqual(put.data.absender, ['anna@example.com', 'arbeit@firma.example']);
  const r = await portal.email({ from: 'arbeit@firma.example', to: me.adresse, raw: enc(mailWithPdf({ from: 'arbeit@firma.example', to: me.adresse })) });
  assert.equal(r.ok, true);
  assert.equal((await web('PUT', '/api/senders', { absender: ['a@b.ch', 'c@d.ch', 'e@f.ch', 'g@h.ch'] })).status, 400);
});

test('Neue Adresse: die alte nimmt nichts mehr an', async () => {
  const { portal, me, web } = await withAccount();
  const neu = (await web('POST', '/api/address/renew', {})).data.adresse;
  assert.notEqual(neu, me.adresse);
  assert.equal((await portal.email({ from: 'anna@example.com', to: me.adresse, raw: enc(mailWithPdf({ to: me.adresse })) })).ok, false);
  assert.equal((await portal.email({ from: 'anna@example.com', to: neu, raw: enc(mailWithPdf({ to: neu })) })).ok, true);
});

test('Billette verfallen nach 72 Stunden, Aufräumen löscht die Datei', async () => {
  const { portal, me, web, clock, store } = await withAccount();
  await portal.email({ from: 'anna@example.com', to: me.adresse, raw: enc(mailWithPdf({ to: me.adresse })) });
  clock.advance(71 * 3600e3);
  assert.equal((await web('GET', '/api/tickets')).data.billette.length, 1);
  clock.advance(2 * 3600e3);
  assert.equal(await portal.cleanup(), 1);
  assert.equal(store.blobs.size, 0);
  assert.equal((await web('GET', '/api/tickets')).data.billette.length, 0);
});

test('Anmeldung: falsches Passwort, Sperre nach 8 Fehlversuchen', async () => {
  const { portal } = await withAccount();
  assert.equal((await device(portal, 'falsch-falsch')).status, 401);
  for (let i = 0; i < 7; i++) await device(portal, 'falsch-falsch');
  assert.equal((await device(portal)).status, 429);
});

test('Ohne Anmeldung kein Zugriff; Gerät abmelden sperrt das Token', async () => {
  const { portal, web } = await withAccount();
  assert.equal((await portal.fetch(new Request('https://p/api/tickets'))).status, 401);
  assert.equal((await bearer(portal, 'unsinn', 'GET', '/api/tickets')).status, 401);
  const d = await device(portal);
  const devs = (await web('GET', '/api/devices')).data.geraete;
  const dev = devs.find((g) => g.art === 'device');
  assert.equal(dev.name, 'Light Phone III');
  assert.equal((await web('DELETE', `/api/devices/${dev.id}`)).status, 200);
  assert.equal((await bearer(portal, d.data.token, 'GET', '/api/tickets')).status, 401);
});

test('Browser: ändernde Anfrage ohne JSON wird abgelehnt (CSRF)', async () => {
  const { web } = await withAccount();
  const r = await web('POST', '/api/address/renew', undefined, { 'content-type': 'application/x-www-form-urlencoded' });
  assert.equal(r.status, 415);
});

test('Mini-Abo: Bezahlen ist Platzhalter; mit ABO_REQUIRED ohne Abo keine Abholung', async () => {
  const { web } = await withAccount();
  const co = await web('POST', '/api/abo/checkout', {});
  assert.equal(co.status, 501);
  assert.equal(co.data.platzhalter, true);

  const { web: web2, store } = await withAccount({ aboRequired: true });
  assert.equal((await web2('GET', '/api/tickets')).status, 200); // Testphase
  const acctKey = (await store.list('acct:'))[0];
  const acct = await store.get(acctKey);
  acct.abo = { status: 'keins' };
  await store.put(acctKey, acct);
  assert.equal((await web2('GET', '/api/tickets')).status, 402);
});

test('Live-Zahlungsschlüssel werden verweigert', () => {
  assert.throws(() => assertNoLiveKeys({ PAY_KEY: 'sk_live_abc' }), /Live-Zahlungsschlüssel/);
  assert.doesNotThrow(() => assertNoLiveKeys({ PAY_KEY: 'sk_test_abc', MAIL_DOMAIN: 'x' }));
});

test('Konto löschen entfernt alles', async () => {
  const { portal, me, web, store } = await withAccount();
  await portal.email({ from: 'anna@example.com', to: me.adresse, raw: enc(mailWithPdf({ to: me.adresse })) });
  assert.equal((await web('DELETE', '/api/account')).status, 200);
  assert.deepEqual([...store.kv.keys()].filter((k) => !k.startsWith('fail:')), []);
  assert.equal(store.blobs.size, 0);
});

test('Portal-Seite wird mit strengen Headern ausgeliefert', async () => {
  const { portal } = makePortal();
  const res = await portal.fetch(new Request('https://p/'));
  assert.equal(res.status, 200);
  assert.match(res.headers.get('content-security-policy'), /frame-ancestors 'none'/);
  const html = await res.text();
  assert.match(html, /Weiterleitungsadresse/);
  assert.match(html, /Mini-Abo/);
  assert.doesNotMatch(html, /innerHTML/);
});
