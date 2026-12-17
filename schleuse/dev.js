// Lokaler Server für Entwicklung und Tests: die Seite aus public/ und das
// Zwischenlager im Arbeitsspeicher. Nichts verlässt den Rechner.
//
//   node dev.js [port]        → http://127.0.0.1:4180/s/

import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRelay } from './src/relay.js';
import { MemoryStore } from './src/store.js';

const root = join(fileURLToPath(new URL('.', import.meta.url)), 'public');
const TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.svg': 'image/svg+xml' };

export function start(port = 4180) {
  const relay = createRelay({ store: new MemoryStore() });
  const server = createServer(async (req, res) => {
    try {
      const url = new URL(req.url, `http://${req.headers.host}`);
      if (url.pathname.startsWith('/s/api/')) {
        const chunks = [];
        for await (const c of req) chunks.push(c);
        const hasBody = !['GET', 'HEAD'].includes(req.method);
        const response = await relay.fetch(new Request(url, {
          method: req.method,
          headers: req.headers,
          body: hasBody ? Buffer.concat(chunks) : undefined,
        }), { ip: req.socket.remoteAddress });
        res.writeHead(response.status, Object.fromEntries(response.headers));
        res.end(Buffer.from(await response.arrayBuffer()));
        return;
      }
      let path = normalize(url.pathname);
      if (path.endsWith('/')) path += 'index.html';
      const file = join(root, path);
      if (!file.startsWith(root)) throw new Error('ausserhalb');
      const body = await readFile(file);
      res.writeHead(200, { 'Content-Type': TYPES[extname(file)] || 'application/octet-stream', 'Cache-Control': 'no-store' });
      res.end(body);
    } catch {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Nicht gefunden.');
    }
  });
  return new Promise((resolve) => server.listen(port, '127.0.0.1', () => resolve(server)));
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const port = Number(process.argv[2] || 4180);
  await start(port);
  console.log(`Billett-Schleuse lokal: http://127.0.0.1:${port}/s/`);
}
