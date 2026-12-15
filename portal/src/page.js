// Die Portal-Seite: eine HTML-Datei, schwarz-weiss, ohne fremde Skripte.
// Name «Perron», Adresse perron.okura.ch (Entscheid 14.12.2026, siehe config.js).

// Die Seite ist statisch; alle Kontodaten kommen per /api/me und werden mit
// textContent gesetzt (kein innerHTML).
export function portalPage() {
  return `<!doctype html>
<html lang="de-CH">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Perron</title>
<style>
  :root { --fg:#000; --bg:#fff; --muted:#555; --line:#000; }
  @media (prefers-color-scheme: dark) { :root { --fg:#fff; --bg:#000; --muted:#aaa; --line:#fff; } }
  * { box-sizing: border-box; }
  body { margin:0; background:var(--bg); color:var(--fg); font:17px/1.45 system-ui, -apple-system, "Segoe UI", sans-serif; }
  main { max-width:560px; margin:0 auto; padding:24px 16px 64px; }
  h1 { font-size:26px; margin:0 0 4px; } h2 { font-size:19px; margin:28px 0 8px; }
  p { margin:8px 0; } .muted { color:var(--muted); font-size:15px; }
  section { border:2px solid var(--line); border-radius:4px; padding:14px; margin:14px 0; }
  label { display:block; font-weight:600; margin:10px 0 4px; }
  input { width:100%; font:inherit; padding:10px; border:2px solid var(--line); border-radius:4px; background:var(--bg); color:var(--fg); }
  button { font:inherit; font-weight:700; padding:10px 14px; border:2px solid var(--line); border-radius:4px; background:var(--fg); color:var(--bg); cursor:pointer; margin:10px 8px 0 0; }
  button.ghost { background:var(--bg); color:var(--fg); }
  .addr { font:600 19px/1.3 ui-monospace, Menlo, monospace; word-break:break-all; }
  ul { padding-left:18px; } li { margin:6px 0; }
  .msg { font-weight:700; min-height:1.4em; } [hidden] { display:none !important; }
  ol li { margin:4px 0; }
</style>
</head>
<body>
<main>
  <h1>Perron</h1>
  <p class="muted">Kaufbestätigung an deine Adresse @perron.okura.ch weiterleiten, Billett auf dem Light Phone abholen. Prototyp.</p>
  <p class="msg" id="msg" role="status"></p>

  <div id="out">
    <section>
      <h2 style="margin-top:0">Anmelden</h2>
      <form id="f-login">
        <label for="l-email">Mailadresse</label><input id="l-email" type="email" autocomplete="username" required>
        <label for="l-pw">Passwort</label><input id="l-pw" type="password" autocomplete="current-password" required>
        <button type="submit">Anmelden</button>
      </form>
    </section>
    <section>
      <h2 style="margin-top:0">Konto eröffnen</h2>
      <form id="f-reg">
        <label for="r-email">Deine Mailadresse (von hier leitest du weiter)</label><input id="r-email" type="email" autocomplete="username" required>
        <label for="r-pw">Passwort (mindestens 10 Zeichen)</label><input id="r-pw" type="password" autocomplete="new-password" minlength="10" required>
        <button type="submit">Konto eröffnen</button>
      </form>
      <p class="muted">Wir speichern Mailadresse, Passwort-Hash und weitergeleitete Billette. Billette werden verschlüsselt abgelegt und nach der Abholung, spätestens nach 72 Stunden, gelöscht. Den Mailtext speichern wir nie.</p>
    </section>
  </div>

  <div id="in" hidden>
    <section>
      <h2 style="margin-top:0">Deine Weiterleitungsadresse</h2>
      <p class="addr" id="addr"></p>
      <button id="b-copy">Kopieren</button><button class="ghost" id="b-renew">Neue Adresse</button>
      <ol class="muted">
        <li>Die Kaufbestätigung mit dem Billett-PDF an diese Adresse weiterleiten.</li>
        <li>Am besten einmal eine Mailregel einrichten: Absender der Kaufbestätigung → weiterleiten an diese Adresse.</li>
        <li>Auf dem Light Phone im Tool unter «Tickets» → «Billette abholen».</li>
      </ol>
      <p class="muted">Nur diese Absender dürfen liefern: <span id="senders"></span></p>
    </section>

    <section>
      <h2 style="margin-top:0">Wartende Billette</h2>
      <ul id="tix"></ul>
      <p class="muted">Das Light Phone holt sie ab und löscht sie hier.</p>
    </section>

    <section>
      <h2 style="margin-top:0">Mini-Abo</h2>
      <p id="abo"></p>
      <button id="b-abo">Mini-Abo lösen</button>
      <p class="muted">Bezahlung folgt; im Test ist die Abholung frei.</p>
    </section>

    <section>
      <h2 style="margin-top:0">Angemeldete Geräte</h2>
      <ul id="devs"></ul>
    </section>

    <button class="ghost" id="b-out">Abmelden</button>
    <button class="ghost" id="b-del">Konto löschen</button>
  </div>
  <p class="muted">Kein Angebot der SBB. Billette gelten nur mit Ausweis, wie in den Bedingungen der SBB.</p>
</main>
<script>
const $ = (id) => document.getElementById(id);
const say = (t) => { $('msg').textContent = t || ''; };
async function api(method, path, body) {
  const r = await fetch(path, { method, credentials: 'same-origin',
    headers: body ? { 'content-type': 'application/json' } : {}, body: body ? JSON.stringify(body) : undefined });
  const ct = r.headers.get('content-type') || '';
  const data = ct.includes('json') ? await r.json() : null;
  if (!r.ok) throw Object.assign(new Error((data && data.fehler) || ('Fehler ' + r.status)), { status: r.status });
  return data;
}
const fmt = (ms) => new Date(ms).toLocaleString('de-CH', { dateStyle: 'short', timeStyle: 'short' });
function li(text, buttons) {
  const el = document.createElement('li'); el.textContent = text + ' ';
  (buttons || []).forEach(([label, fn]) => { const b = document.createElement('button'); b.className = 'ghost'; b.textContent = label; b.onclick = fn; el.append(b); });
  return el;
}
async function show() {
  let me;
  try { me = await api('GET', '/api/me'); } catch (e) { $('in').hidden = true; $('out').hidden = false; return; }
  $('out').hidden = true; $('in').hidden = false;
  $('addr').textContent = me.adresse;
  $('senders').textContent = me.absender.join(', ');
  $('abo').textContent = me.abo.status === 'aktiv' ? 'Aktiv.' : me.abo.status === 'test' ? 'Testphase.' : 'Kein Abo.';
  const tix = $('tix'); tix.replaceChildren();
  try {
    const t = await api('GET', '/api/tickets');
    if (!t.billette.length) tix.append(li('Keine.'));
    t.billette.forEach((x) => tix.append(li(x.name + ' (' + fmt(x.eingang) + ')', [
      ['Löschen', async () => { await api('DELETE', '/api/tickets/' + x.id); show(); }],
    ])));
  } catch (e) { tix.append(li(e.message)); }
  const d = await api('GET', '/api/devices'); const devs = $('devs'); devs.replaceChildren();
  d.geraete.forEach((g) => devs.append(li((g.art === 'device' ? 'Gerät: ' : 'Browser: ') + g.name + ', seit ' + fmt(g.seit) + (g.dieses ? ' (dieses)' : ''),
    g.dieses ? [] : [['Abmelden', async () => { await api('DELETE', '/api/devices/' + g.id); show(); }]])));
}
$('f-login').onsubmit = async (e) => { e.preventDefault(); say('');
  try { await api('POST', '/api/login', { email: $('l-email').value, password: $('l-pw').value }); $('l-pw').value = ''; show(); } catch (err) { say(err.message); } };
$('f-reg').onsubmit = async (e) => { e.preventDefault(); say('');
  try { await api('POST', '/api/register', { email: $('r-email').value, password: $('r-pw').value }); $('r-pw').value = ''; say('Konto eröffnet.'); show(); } catch (err) { say(err.message); } };
$('b-copy').onclick = async () => { try { await navigator.clipboard.writeText($('addr').textContent); say('Adresse kopiert.'); } catch { say('Bitte von Hand kopieren.'); } };
$('b-renew').onclick = async () => { if (!confirm('Neue Adresse erstellen? Die alte nimmt dann nichts mehr an; Mailregeln anpassen.')) return; await api('POST', '/api/address/renew', {}); say('Neue Adresse aktiv.'); show(); };
$('b-abo').onclick = async () => { try { await api('POST', '/api/abo/checkout', {}); } catch (err) { say(err.message); } };
$('b-out').onclick = async () => { await api('POST', '/api/logout', {}); say('Abgemeldet.'); show(); };
$('b-del').onclick = async () => { if (!confirm('Konto, Adresse und wartende Billette endgültig löschen?')) return; await api('DELETE', '/api/account'); say('Konto gelöscht.'); show(); };
show();
</script>
</body>
</html>`;
}
