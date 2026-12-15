import test from 'node:test';
import assert from 'node:assert/strict';
import { ALPHABET, neuerCode, leseCode, zeigeCode } from '../public/s/lib/code.js';

test('neuer Code: 16 Zeichen aus dem Alphabet, jedes Mal anders', () => {
  const a = neuerCode();
  const b = neuerCode();
  assert.equal(a.length, 16);
  assert.ok([...a].every((c) => ALPHABET.includes(c)));
  assert.notEqual(a, b);
});

test('neuer Code nutzt alle 80 Bit', () => {
  assert.equal(neuerCode(() => new Uint8Array(10).fill(0)), '0000000000000000');
  assert.equal(neuerCode(() => new Uint8Array(10).fill(255)), 'ZZZZZZZZZZZZZZZZ');
  // 0x08 0x42 0x10 0x84 0x21 … = lauter Fünfergruppen 00001
  assert.equal(neuerCode(() => new Uint8Array([8, 66, 16, 132, 33, 8, 66, 16, 132, 33])), '1111111111111111');
});

test('Eingabe: Striche, Leerzeichen und Kleinschreibung egal', () => {
  assert.equal(leseCode('k7qm-2r9d xa4t_hp3w'), 'K7QM2R9DXA4THP3W');
  assert.equal(leseCode(' K7QM 2R9D XA4T HP3W '), 'K7QM2R9DXA4THP3W');
});

test('Eingabe: O gilt als 0, I und L als 1', () => {
  assert.equal(leseCode('OOOO-IIII-LLLL-oilO'), '0000111111110110');
});

test('Eingabe: aus dem gescannten Abholschein zählt der Teil nach #', () => {
  assert.equal(leseCode('https://perron.okura.ch/s/#K7QM2R9DXA4THP3W'), 'K7QM2R9DXA4THP3W');
});

test('Eingabe: zu kurz, zu lang oder fremde Zeichen → null', () => {
  assert.equal(leseCode('K7QM-2R9D-XA4T'), null);
  assert.equal(leseCode('K7QM-2R9D-XA4T-HP3W-A'), null);
  assert.equal(leseCode('K7QM-2R9D-XA4T-HP3U'), null); // U gibt es nicht
  assert.equal(leseCode(''), null);
  assert.equal(leseCode(null), null);
});

test('Anzeige in Vierergruppen', () => {
  assert.equal(zeigeCode('K7QM2R9DXA4THP3W'), 'K7QM-2R9D-XA4T-HP3W');
  assert.equal(leseCode(zeigeCode('K7QM2R9DXA4THP3W')), 'K7QM2R9DXA4THP3W');
});
