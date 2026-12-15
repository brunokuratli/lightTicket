// Cloudflare-Worker-Einstieg. Nicht deployt; siehe portal/README.md.
//
// Bindings (wrangler.toml.example):
//   PORTAL_KV     Workers KV   Konten, Sitzungen, Billett-Index
//   PORTAL_BLOBS  R2           verschlüsselte Billett-PDFs
//   DATA_KEY      Secret       32 Byte base64, Schlüssel für die PDFs
//   MAIL_DOMAIN   Variable     Domain der Weiterleitungsadressen (Standard: perron.okura.ch)
//   ABO_REQUIRED  Variable     "true" sperrt die Abholung ohne Abo (Standard: frei)

import { createPortal, assertNoLiveKeys } from './app.js';
import { CloudflareStore } from './store.js';
import { PERRON_HOST } from './config.js';

function portal(env) {
  assertNoLiveKeys(env);
  return createPortal({
    store: new CloudflareStore(env.PORTAL_KV, env.PORTAL_BLOBS),
    dataKey: env.DATA_KEY,
    mailDomain: String(env.MAIL_DOMAIN || PERRON_HOST).toLowerCase(),
    aboRequired: env.ABO_REQUIRED === 'true',
    fetchImpl: (url, init) => fetch(url, init),
  });
}

async function readAll(stream, limit) {
  const reader = stream.getReader();
  const chunks = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.length;
    if (total > limit) throw new Error('Mail zu gross');
    chunks.push(value);
  }
  const out = new Uint8Array(total);
  let off = 0;
  for (const c of chunks) { out.set(c, off); off += c.length; }
  return out;
}

export default {
  async fetch(request, env) {
    return portal(env).fetch(request);
  },

  async email(message, env) {
    let raw;
    try {
      raw = await readAll(message.raw, 25 * 1024 * 1024);
    } catch {
      message.setReject('Mail zu gross.');
      return;
    }
    const res = await portal(env).email({ from: message.from, to: message.to, raw });
    // Kein Inhalt ins Log, nur das Ergebnis.
    console.log('mail', res.ok ? `ok ${res.anzahl}` : 'abgewiesen');
    if (!res.ok) message.setReject(res.grund);
  },

  async scheduled(_event, env) {
    const n = await portal(env).cleanup();
    console.log('cleanup', n);
  },
};
