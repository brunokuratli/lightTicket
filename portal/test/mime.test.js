import test from 'node:test';
import assert from 'node:assert/strict';
import { parseMail, leaves, parseParams, decodeWords, header, addressOf } from '../src/mime.js';
import { pdfAttachments, ticketLinks, safePdfName, isPdf, fetchPdf } from '../src/extract.js';
import { mailWithPdf, mailForwardedAsAttachment, mailWithLink, PDF } from './helpers.js';

test('PDF-Anhang wird Byte für Byte gelesen', () => {
  const root = parseMail(mailWithPdf({ to: 'x@in.example.test' }));
  const found = pdfAttachments(root);
  assert.equal(found.length, 1);
  assert.equal(found[0].name, 'Billett.pdf');
  assert.deepEqual(found[0].bytes, PDF);
});

test('weitergeleitet als Anhang (message/rfc822), Dateiname nach RFC 2047', () => {
  const root = parseMail(mailForwardedAsAttachment({ to: 'x@in.example.test' }));
  const found = pdfAttachments(root);
  assert.equal(found.length, 1);
  assert.equal(found[0].name, 'Billett Zürich Bern.pdf');
  assert.equal(header(root.parts[1].parts[0], 'from'), 'Anna <noreply@sbb.ch>');
});

test('Anhang mit falschem Typ, aber ohne PDF-Inhalt wird nicht genommen', () => {
  const fake = new TextEncoder().encode('<html>kein pdf</html>');
  const root = parseMail(mailWithPdf({ to: 'x@y', pdf: fake }));
  assert.equal(pdfAttachments(root).length, 0);
});

test('Links: nur erlaubte Hosts, Billett-Links zuerst, AGB und fremde Hosts weg', () => {
  const link = 'https://www.sbb.ch/ticketing/download?order=123&token=a=b';
  const root = parseMail(mailWithLink({ to: 'x@y', link }));
  assert.equal(leaves(root).length, 1);
  assert.deepEqual(ticketLinks(root, ['sbb.ch']), [link]);
});

test('RFC 2231 Dateiname und Parameter', () => {
  const p = parseParams("attachment; filename*=UTF-8''Billett%20Z%C3%BCrich.pdf");
  assert.equal(p.value, 'attachment');
  assert.equal(p.params.filename, 'Billett Zürich.pdf');
  const q = parseParams('application/pdf; name="a;b.pdf"');
  assert.equal(q.params.name, 'a;b.pdf');
});

test('Hilfen: Wörter, Adresse, Dateiname, Magic Bytes', () => {
  assert.equal(decodeWords('=?ISO-8859-1?Q?Gr=FCezi?= Welt'), 'Grüezi Welt');
  assert.equal(addressOf('"Anna B." <Anna@Example.COM>'), 'anna@example.com');
  assert.equal(safePdfName('../../etc/passwd'), 'passwd.pdf');
  assert.equal(safePdfName('.pdf'), 'Billett.pdf');
  assert.equal(safePdfName('Billett <Zürich>.PDF'), 'Billett _Zürich_.pdf');
  assert.ok(isPdf(PDF));
  assert.ok(!isPdf(new Uint8Array([1, 2, 3, 4, 5, 6])));
});

test('fetchPdf folgt Weiterleitungen nur auf erlaubte Hosts', async () => {
  const calls = [];
  const fetchImpl = async (url) => {
    calls.push(url);
    if (url.includes('/a')) return new Response(null, { status: 302, headers: { location: 'https://evil.example/x.pdf' } });
    if (url.includes('/b')) return new Response(null, { status: 302, headers: { location: '/c/Billett.pdf' } });
    return new Response(PDF, { status: 200, headers: { 'content-type': 'application/pdf' } });
  };
  assert.equal(await fetchPdf('https://www.sbb.ch/a', { fetchImpl, allowedHosts: ['sbb.ch'] }), null);
  const ok = await fetchPdf('https://www.sbb.ch/b', { fetchImpl, allowedHosts: ['sbb.ch'] });
  assert.equal(ok.name, 'Billett.pdf');
  assert.deepEqual(calls, ['https://www.sbb.ch/a', 'https://www.sbb.ch/b', 'https://www.sbb.ch/c/Billett.pdf']);
});

test('fetchPdf nimmt HTML (Login-Seite) nicht als Billett', async () => {
  const fetchImpl = async () => new Response('<html>Login</html>', { status: 200, headers: { 'content-type': 'text/html' } });
  assert.equal(await fetchPdf('https://www.sbb.ch/x', { fetchImpl, allowedHosts: ['sbb.ch'] }), null);
});
