// Seite der Billett-Schleuse: PDF wählen, im Browser verschlüsseln, ablegen,
// Abholschein zeigen. Der Abholcode verlässt den Browser nie in Richtung
// Server; er steht nur im QR-Code, auf dem Bildschirm und in der SMS.

import { neuerCode, leseCode, zeigeCode } from './lib/code.js';
import { ableiten, verpacken, istPdf, MAX_PDF } from './lib/paket.js';
import qrcode from './vendor/qrcode-generator.js';

const $ = (id) => document.getElementById(id);
const API = new URL('api/b/', location.href);
const TAG = 24 * 3600 * 1000;

let pdf = null;        // Uint8Array der gewählten Datei
let dateiname = '';
let waechter = null;   // Abfrage, ob das Paket noch liegt

/** Heute als JJJJ-MM-TT in der Zeit des Geräts (nicht UTC). */
function heute(d = new Date()) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

function melde(text) {
  $('meldung').textContent = text || '';
  $('meldung').hidden = !text;
}

async function waehle(file) {
  melde('');
  pdf = null;
  $('angaben').hidden = true;
  if (!file) return;
  if (file.size > MAX_PDF) return melde('Die Datei ist grösser als 5 MB. Billette sind viel kleiner; ist es die richtige Datei?');
  const bytes = new Uint8Array(await file.arrayBuffer());
  if (!istPdf(bytes)) return melde('Das ist kein PDF. Bitte das Original-PDF des Billetts wählen, kein Bildschirmfoto.');
  pdf = bytes;
  dateiname = file.name;
  $('ablage-text').textContent = `${file.name} (${Math.max(1, Math.round(file.size / 1024))} KB)`;
  if (!$('von').value) $('von').value = heute();
  if (!$('strecke').value) {
    $('strecke').value = file.name.replace(/\.pdf$/i, '').replace(/[_]+/g, ' ').trim().slice(0, 80);
  }
  $('angaben').hidden = false;
}

function zeichneQr(text) {
  const qr = qrcode(0, 'M');
  qr.addData(text);
  qr.make();
  // Als SVG, damit der Schein auf jedem Bildschirm scharf bleibt.
  $('qr').innerHTML = qr.createSvgTag({ cellSize: 8, margin: 16, scalable: true });
}

function fristText(bis) {
  return new Intl.DateTimeFormat('de-CH', { weekday: 'long', day: 'numeric', month: 'long', hour: '2-digit', minute: '2-digit' }).format(bis);
}

function beobachte(id, bis) {
  clearInterval(waechter);
  const status = $('status');
  status.className = 'status';
  status.textContent = 'Wartet auf das Light Phone …';
  waechter = setInterval(async () => {
    let da;
    try {
      da = (await (await fetch(new URL(`api/da/${id}`, location.href), { cache: 'no-store' })).json()).da;
    } catch {
      return; // kurz offline: beim nächsten Mal wieder
    }
    if (da) return;
    clearInterval(waechter);
    if (Date.now() < bis.getTime()) {
      status.className = 'status gut';
      status.textContent = 'Abgeholt. Das Billett ist auf dem Light Phone und vom Server gelöscht.';
    } else {
      status.className = 'status weg';
      status.textContent = 'Nicht abgeholt. Die Frist ist vorbei, das Billett ist vom Server gelöscht.';
    }
  }, 4000);
}

async function bereitlegen(event) {
  event.preventDefault();
  melde('');
  if (!pdf) return melde('Bitte zuerst das Billett-PDF wählen.');
  const von = $('von').value;
  const bis = $('bis').value || von;
  if (!von) return melde('Bitte den Reisetag angeben.');
  if (bis < von) return melde('«Gültig bis» liegt vor dem Reisetag.');
  if (!$('eigen').checked) return melde('Bitte bestätigen, dass das Billett auf die reisende Person lautet.');

  const knopf = $('los');
  knopf.disabled = true;
  knopf.textContent = 'Wird verschlüsselt …';
  try {
    const code = neuerCode();
    const { id, key } = await ableiten(code);
    const strecke = $('strecke').value.trim();
    const paket = await verpacken(key, { name: dateiname, von, bis, strecke }, pdf);
    const antwort = await fetch(new URL(id, API), {
      method: 'PUT',
      headers: { 'Content-Type': 'application/octet-stream' },
      body: paket,
    });
    if (!antwort.ok) {
      const text = await antwort.json().then((j) => j.fehler).catch(() => '');
      throw new Error(text || `Der Server antwortet mit ${antwort.status}.`);
    }
    const frist = new Date((await antwort.json()).bis || Date.now() + 2 * TAG);
    zeigeSchein(code, id, frist);
  } catch (e) {
    melde(e instanceof TypeError
      ? 'Keine Verbindung. Das Billett wurde nicht abgelegt.'
      : `Das hat nicht geklappt: ${e.message}`);
  } finally {
    knopf.disabled = false;
    knopf.textContent = 'Verschlüsseln und bereitlegen';
  }
}

function zeigeSchein(code, id, frist) {
  const schoen = zeigeCode(code);
  zeichneQr(`${location.origin}${location.pathname}#${code}`);
  $('code').textContent = schoen;
  $('frist').textContent = `Liegt bereit bis ${fristText(frist)}.`;
  const sms = `Dein Billett liegt bereit. Light Phone: Tickets, Billett holen, Code ${schoen}. Gilt bis ${fristText(frist)}.`;
  $('sms').href = `sms:?&body=${encodeURIComponent(sms)}`;
  $('kopieren').onclick = async () => {
    try {
      await navigator.clipboard.writeText(schoen);
      $('kopieren').textContent = 'Kopiert';
    } catch {
      $('kopieren').textContent = 'Bitte von Hand kopieren';
    }
  };
  $('schritt-wahl').hidden = true;
  $('schritt-schein').hidden = false;
  $('schritt-schein').scrollIntoView({ block: 'start' });
  // Das PDF braucht der Browser jetzt nicht mehr.
  pdf = null;
  beobachte(id, frist);
}

function zurueck() {
  clearInterval(waechter);
  $('datei').value = '';
  $('ablage-text').textContent = 'Billett-PDF wählen oder hierher ziehen';
  $('strecke').value = '';
  $('bis').value = '';
  $('eigen').checked = false;
  $('angaben').hidden = true;
  $('kopieren').textContent = 'Code kopieren';
  $('qr').innerHTML = '';
  $('code').textContent = '';
  $('schritt-schein').hidden = true;
  $('schritt-wahl').hidden = false;
}

$('datei').addEventListener('change', (e) => waehle(e.target.files[0]));
$('angaben').addEventListener('submit', bereitlegen);
$('neu').addEventListener('click', zurueck);

const ablage = $('ablage');
for (const typ of ['dragenter', 'dragover']) {
  ablage.addEventListener(typ, (e) => { e.preventDefault(); ablage.classList.add('drueber'); });
}
for (const typ of ['dragleave', 'drop']) {
  ablage.addEventListener(typ, (e) => { e.preventDefault(); ablage.classList.remove('drueber'); });
}
ablage.addEventListener('drop', (e) => waehle(e.dataTransfer.files[0]));

// Wer den Abholschein mit einem gewöhnlichen Handy scannt, landet hier mit
// «#CODE»: Dann nur erklären, wohin der Code gehört.
const fremd = leseCode(location.hash);
if (location.hash.length > 1 && fremd) {
  $('code-fremd').textContent = zeigeCode(fremd);
  $('fuer-light-phone').hidden = false;
  history.replaceState(null, '', location.pathname);
}
