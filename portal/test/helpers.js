// Testhilfen: künstliche Mails im Aufbau typischer Kaufbestätigungen.
// Keine echten SBB-Mails (siehe docs/ANALYSE-SBB-MAILS.md, «ungeprüft»).

import { createPortal } from '../src/app.js';
import { MemoryStore } from '../src/store.js';
import { b64 } from '../src/crypto.js';
import { PERRON_HOST } from '../src/config.js';

export const DOMAIN = PERRON_HOST;
export const PDF = new TextEncoder().encode('%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n');

export function b64lines(bytes) {
  return b64(bytes).replace(/.{1,76}/g, '$&\r\n');
}

export function mailWithPdf({ from = 'anna@example.com', to, filename = 'Billett.pdf', auth = 'dmarc=pass header.from=example.com', pdf = PDF } = {}) {
  return [
    `Authentication-Results: mx.cloudflare.net; spf=pass; dkim=pass; ${auth}`,
    `From: Anna <${from}>`,
    `To: ${to}`,
    'Subject: Fwd: Ihre Bestellung',
    'MIME-Version: 1.0',
    'Content-Type: multipart/mixed; boundary="aaa"',
    '',
    '--aaa',
    'Content-Type: multipart/alternative; boundary="bbb"',
    '',
    '--bbb',
    'Content-Type: text/plain; charset=utf-8',
    '',
    'Weitergeleitete Nachricht',
    '--bbb',
    'Content-Type: text/html; charset=utf-8',
    '',
    '<p>Weitergeleitete Nachricht</p>',
    '--bbb--',
    '--aaa',
    `Content-Type: application/pdf; name="${filename}"`,
    'Content-Transfer-Encoding: base64',
    `Content-Disposition: attachment; filename="${filename}"`,
    '',
    b64lines(pdf),
    '--aaa--',
    '',
  ].join('\r\n');
}

/** Weiterleitung «als Anhang»: die Originalmail steckt als message/rfc822 drin. */
export function mailForwardedAsAttachment({ from = 'anna@example.com', to }) {
  const inner = mailWithPdf({ from: 'noreply@sbb.ch', to: from, filename: '=?UTF-8?Q?Billett_Z=C3=BCrich_Bern.pdf?=' });
  return [
    `From: ${from}`,
    `To: ${to}`,
    'Subject: Fwd',
    'Content-Type: multipart/mixed; boundary="ccc"',
    '',
    '--ccc',
    'Content-Type: text/plain',
    '',
    'siehe Anhang',
    '--ccc',
    'Content-Type: message/rfc822',
    '',
    inner,
    '--ccc--',
    '',
  ].join('\r\n');
}

/** Nur ein Link, HTML in quoted-printable (wie viele Shop-Mails). */
export function mailWithLink({ from = 'anna@example.com', to, link }) {
  const html = `<p>Ihr Billett:</p><a href=3D"${link.replace(/=/g, '=3D')}">Billett herunter=\r\nladen</a> <a href=3D"https://www.sbb.ch/de/meta/legallines/agb.html">AGB</a> <a href=3D"https://evil.example/billett.pdf">x</a>`;
  return [
    `From: ${from}`,
    `To: ${to}`,
    'Subject: Fwd: Bestellbestaetigung',
    'Content-Type: text/html; charset=utf-8',
    'Content-Transfer-Encoding: quoted-printable',
    '',
    html,
    '',
  ].join('\r\n');
}

export function makePortal(opts = {}) {
  let t = Date.UTC(2026, 11, 7, 12, 0, 0);
  const clock = { now: () => t, advance: (ms) => { t += ms; } };
  const store = new MemoryStore(clock.now);
  const key = new Uint8Array(32);
  crypto.getRandomValues(key);
  const portal = createPortal({
    store,
    dataKey: b64(key),
    mailDomain: DOMAIN,
    now: clock.now,
    secureCookie: false,
    ...opts,
  });
  return { portal, store, clock };
}

/** Kleiner Client: merkt sich das Cookie wie ein Browser. */
export function browser(portal) {
  let cookie = '';
  return async function call(method, path, body, headers = {}) {
    const h = { ...headers };
    if (cookie) h.cookie = cookie;
    if (body !== undefined) h['content-type'] = 'application/json';
    const res = await portal.fetch(new Request('https://' + PERRON_HOST + path, {
      method, headers: h, body: body !== undefined ? JSON.stringify(body) : undefined,
    }));
    const sc = res.headers.get('set-cookie');
    if (sc) cookie = sc.split(';')[0];
    const ct = res.headers.get('content-type') || '';
    const data = ct.includes('json') ? await res.json() : new Uint8Array(await res.arrayBuffer());
    return { status: res.status, data, res };
  };
}
