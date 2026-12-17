import test from 'node:test';
import assert from 'node:assert/strict';
import { createRelay, TTL_SEKUNDEN } from '../src/relay.js';
import { MemoryStore } from '../src/store.js';
import { MAX_PAKET } from '../public/s/lib/paket.js';

const ID = '0123456789abcdef0123456789abcdef';
const PAKET = new Uint8Array(200).map((_, i) => i);

function aufbau({ limiter = null } = {}) {
  let zeit = Date.UTC(2026, 11, 16, 8, 0, 0);
  const store = new MemoryStore();
  const relay = createRelay({ store, now: () => zeit, limiter });
  const ruf = (method, id = ID, body, art = 'b') => relay.fetch(
    new Request(`https://perron.okura.ch/s/api/${art}/${id}`, { method, body }), { ip: '203.0.113.7' },
  );
  const da = async (id = ID) => (await (await ruf('GET', id, undefined, 'da')).json()).da;
  return { relay, store, ruf, da, vor: (sekunden) => { zeit += sekunden * 1000; } };
}

test('ablegen, holen, löschen', async () => {
  const { ruf, da } = aufbau();
  assert.equal(await da(), false);
  const put = await ruf('PUT', ID, PAKET);
  assert.equal(put.status, 201);
  assert.equal((await put.json()).bis, '2026-12-18T08:00:00.000Z');
  assert.equal(await da(), true);
  const get = await ruf('GET');
  assert.equal(get.status, 200);
  assert.equal(get.headers.get('Cache-Control'), 'no-store');
  assert.deepEqual(new Uint8Array(await get.arrayBuffer()), PAKET);
  // Holen allein löscht nicht: erst wenn das Light Phone bestätigt.
  assert.equal((await ruf('GET')).status, 200);
  assert.equal((await ruf('DELETE')).status, 204);
  assert.equal((await ruf('GET')).status, 404);
  assert.equal(await da(), false);
  assert.equal((await ruf('DELETE', ID, undefined, 'da')).status, 405);
  assert.equal((await ruf('DELETE')).status, 204);
});

test('nach 48 Stunden ist das Paket weg', async () => {
  const { ruf, vor, relay, store } = aufbau();
  await ruf('PUT', ID, PAKET);
  vor(TTL_SEKUNDEN - 1);
  assert.equal((await ruf('GET')).status, 200);
  vor(1);
  assert.equal((await ruf('GET')).status, 404);
  await ruf('PUT', ID, PAKET);
  vor(TTL_SEKUNDEN + 5);
  assert.equal(await relay.cleanup(), 1);
  assert.equal(store.map.size, 0);
});

test('eine belegte Nummer wird nicht überschrieben', async () => {
  const { ruf } = aufbau();
  assert.equal((await ruf('PUT', ID, PAKET)).status, 201);
  const zweite = await ruf('PUT', ID, new Uint8Array(300));
  assert.equal(zweite.status, 409);
  assert.deepEqual(new Uint8Array(await (await ruf('GET')).arrayBuffer()), PAKET);
});

test('zu gross, zu klein, falsche Nummer, falsche Methode', async () => {
  const { ruf } = aufbau();
  assert.equal((await ruf('PUT', ID, new Uint8Array(MAX_PAKET + 1))).status, 413);
  assert.equal((await ruf('PUT', ID, new Uint8Array(10))).status, 400);
  assert.equal((await ruf('GET', 'kurz')).status, 404);
  assert.equal((await ruf('GET', ID.toUpperCase())).status, 404);
  assert.equal((await ruf('GET', `${ID}/../x`)).status, 404);
  assert.equal((await ruf('POST', ID, PAKET)).status, 405);
  assert.equal((await ruf('GET')).status, 404);
});

test('Mengenbremse je Absender, nur beim Ablegen', async () => {
  const gesehen = [];
  let frei = 2;
  const limiter = { limit: async ({ key }) => { gesehen.push(key); return { success: frei-- > 0 }; } };
  const { ruf } = aufbau({ limiter });
  assert.equal((await ruf('PUT', ID, PAKET)).status, 201);
  assert.equal((await ruf('PUT', 'f'.repeat(32), PAKET)).status, 201);
  const dritte = await ruf('PUT', 'e'.repeat(32), PAKET);
  assert.equal(dritte.status, 429);
  assert.match((await dritte.json()).fehler, /Zu viele/);
  assert.equal((await ruf('GET')).status, 200);
  assert.deepEqual(gesehen, ['put:203.0.113.7', 'put:203.0.113.7', 'put:203.0.113.7']);
});

test('Antworten tragen keine CORS-Freigabe', async () => {
  const { ruf } = aufbau();
  const put = await ruf('PUT', ID, PAKET);
  assert.equal(put.headers.get('Access-Control-Allow-Origin'), null);
});
