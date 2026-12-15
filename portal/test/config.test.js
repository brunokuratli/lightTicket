// Perron: Name und Adresse stimmen in Portal, Vorlage und Light-Tool überein.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { PERRON_HOST, PORTAL_URL, PRODUCT_NAME } from '../src/config.js';
import { portalPage } from '../src/page.js';
import { makePortal, browser } from './helpers.js';

const repo = new URL('../../', import.meta.url);
const read = (p) => readFileSync(new URL(p, repo), 'utf8');

test('Adresse ist perron.okura.ch', () => {
  assert.equal(PERRON_HOST, 'perron.okura.ch');
  assert.equal(PORTAL_URL, 'https://perron.okura.ch');
});

test('wrangler-Vorlage nutzt perron.okura.ch für die Weiterleitungsadressen', () => {
  assert.match(read('portal/wrangler.toml.example'), /^MAIL_DOMAIN = "perron\.okura\.ch"/m);
});

test('Light-Tool holt bei perron.okura.ch ab und heisst Perron', () => {
  const api = read('light-tool/src/main/kotlin/com/lightticket/sbb/data/PortalApi.kt');
  assert.match(api, /const val BASE_URL = "https:\/\/perron\.okura\.ch"/);
  assert.match(read('light-tool/lighttool.toml'), /^label = "Perron"$/m);
});

test('Portal-Seite heisst Perron', () => {
  const html = portalPage();
  assert.match(html, new RegExp(`<title>${PRODUCT_NAME}</title>`));
  assert.match(html, /<h1>Perron<\/h1>/);
  assert.doesNotMatch(html, /Billett-Portal|Arbeitsname/);
});

test('Weiterleitungsadresse endet auf @perron.okura.ch, Konto mit Perron-Adresse abgewiesen', async () => {
  const { portal } = makePortal();
  const web = browser(portal);
  const r = await web('POST', '/api/register', { email: 'anna@example.com', password: 'lang-genug-123' });
  assert.equal(r.status, 201);
  const me = r.data;
  assert.match(me.adresse, /^[a-z0-9]{6,20}@perron\.okura\.ch$/);
  const own = await browser(makePortal().portal)('POST', '/api/register', { email: me.adresse, password: 'lang-genug-123' });
  assert.equal(own.status, 400);
});
