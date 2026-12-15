// Lokaler Probebetrieb ohne Cloudflare: node dev.js → http://localhost:8787
// Speicher im Arbeitsspeicher (weg nach dem Beenden), Schlüssel zufällig.
// Eingehende Mail nachspielen:
//   curl --data-binary @mail.eml 'http://localhost:8787/dev/mail?from=du@example.com&to=<adresse>'
import http from 'node:http';
import { createPortal } from './src/app.js';
import { MemoryStore } from './src/store.js';
import { b64 } from './src/crypto.js';

const key = new Uint8Array(32);
crypto.getRandomValues(key);
const portal = createPortal({
  store: new MemoryStore(),
  dataKey: b64(key),
  mailDomain: 'in.localhost',
  secureCookie: false,
  fetchImpl: (url, init) => fetch(url, init),
});

const port = Number(process.env.PORT || 8787);
http.createServer(async (req, res) => {
  const chunks = [];
  for await (const c of req) chunks.push(c);
  const body = Buffer.concat(chunks);
  const url = new URL(req.url, `http://localhost:${port}`);
  if (req.method === 'POST' && url.pathname === '/dev/mail') {
    const r = await portal.email({ from: url.searchParams.get('from'), to: url.searchParams.get('to'), raw: new Uint8Array(body) });
    res.writeHead(r.ok ? 200 : 422, { 'content-type': 'application/json' });
    res.end(JSON.stringify(r));
    return;
  }
  const request = new Request(url, {
    method: req.method,
    headers: Object.entries(req.headers).filter(([, v]) => typeof v === 'string'),
    body: ['GET', 'HEAD'].includes(req.method) ? undefined : body,
  });
  const out = await portal.fetch(request);
  res.writeHead(out.status, Object.fromEntries(out.headers));
  res.end(Buffer.from(await out.arrayBuffer()));
}).listen(port, '127.0.0.1', () => console.log(`Portal lokal: http://localhost:${port}`));
