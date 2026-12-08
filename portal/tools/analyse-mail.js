// Zeigt den Aufbau einer Mail (.eml), ohne persönliche Inhalte auszugeben:
// Teile, Typen, Grössen, ob ein Billett-PDF gefunden wird und welche Links
// auf erlaubte Hosts zeigen (nur Host und Pfad, Abfrage gekürzt).
//
//   node tools/analyse-mail.js pfad/zur/mail.eml [weitere.eml …]
//
// Nichts wird gespeichert oder verschickt; Links werden NICHT abgerufen.
import { readFileSync } from 'node:fs';
import { parseMail, header } from '../src/mime.js';
import { pdfAttachments, ticketLinks } from '../src/extract.js';

const HOSTS = ['sbb.ch'];

function tree(node, depth = 0, out = []) {
  const pad = '  '.repeat(depth);
  const size = node.bytes ? ` ${node.bytes.length} B` : '';
  const name = node.filename ? ` Datei «${node.filename.replace(/[^.]+(?=\.)/, (s) => s.slice(0, 3) + '…')}»` : '';
  out.push(`${pad}- ${node.type}${node.disposition ? ` (${node.disposition})` : ''}${name}${size}`);
  node.parts.forEach((p) => tree(p, depth + 1, out));
  return out;
}

for (const file of process.argv.slice(2)) {
  const root = parseMail(new Uint8Array(readFileSync(file)));
  const from = header(root, 'from').replace(/^.*<|>.*$/g, '');
  console.log(`\n# ${file}`);
  console.log(`Absender-Domain: ${from.split('@')[1] || '?'}`);
  console.log(`Authentication-Results: ${(root.headers.get('authentication-results') || []).map((v) => (v.match(/(spf|dkim|dmarc)=\w+/g) || []).join(' ')).join(' | ') || 'keine'}`);
  console.log('Aufbau:\n' + tree(root).join('\n'));
  const pdfs = pdfAttachments(root);
  console.log(`PDF-Anhänge (geprüft auf %PDF): ${pdfs.length}${pdfs.length ? ' → ' + pdfs.map((p) => `${p.bytes.length} B`).join(', ') : ''}`);
  const links = ticketLinks(root, HOSTS).map((u) => { const x = new URL(u); return x.host + x.pathname + (x.search ? '?…' : ''); });
  console.log(`Links auf ${HOSTS.join(', ')} (Billett-Kandidaten zuerst): ${links.length}`);
  links.slice(0, 8).forEach((l) => console.log('  ' + l));
  console.log(`Fall: ${pdfs.length ? 'a) Anhang' : links.length ? 'b) Link (Abruf ungeprüft)' : 'c) kein Billett gefunden'}`);
}
