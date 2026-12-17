// Cloudflare-Worker-Einstieg der Billett-Schleuse. Nicht deployt; siehe README.md.
//
// Bindings (wrangler.toml.example):
//   SCHLEUSE  R2-Bucket     verschlüsselte Pakete, höchstens 48 Stunden
//   BREMSE    Rate Limit    Ablegen je Absender-IP (fehlt sie, gilt keine Bremse)
//   ASSETS    Static Assets die Seite unter public/ (perron.okura.ch/s/)

import { createRelay, TTL_SEKUNDEN } from './relay.js';
import { R2Store } from './store.js';

const relay = (env) => createRelay({
  store: new R2Store(env.SCHLEUSE, TTL_SEKUNDEN),
  limiter: env.BREMSE || null,
});

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname.startsWith('/s/api/')) {
      return relay(env).fetch(request, { ip: request.headers.get('CF-Connecting-IP') || '' });
    }
    return env.ASSETS.fetch(request);
  },

  async scheduled(_event, env) {
    // Kein Inhalt ins Log, nur die Anzahl.
    console.log('schleuse aufgeräumt', await relay(env).cleanup());
  },
};
