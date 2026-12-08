// Kleiner MIME-Leser für eingehende Mails, ohne Abhängigkeiten.
//
// Er deckt ab, was für Billett-Mails nötig ist: verschachtelte multipart-Teile,
// weitergeleitete Mails als Anhang (message/rfc822), base64 und
// quoted-printable, Dateinamen nach RFC 2047 und RFC 2231. Gearbeitet wird auf
// einer «binary string» (ein Zeichen = ein Byte), damit PDF-Bytes heil bleiben.

const MAX_DEPTH = 8;

/** Uint8Array → binary string (1 Zeichen pro Byte). */
export function toBinary(bytes) {
  let s = '';
  for (let i = 0; i < bytes.length; i += 0x8000) {
    s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  }
  return s;
}

/** binary string → Uint8Array. */
export function fromBinary(s) {
  const out = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i) & 0xff;
  return out;
}

function splitHeadBody(raw) {
  const m = /\r?\n\r?\n/.exec(raw);
  if (!m) return [raw, ''];
  return [raw.slice(0, m.index), raw.slice(m.index + m[0].length)];
}

/** Header-Zeilen entfalten; Ergebnis: Map name(lowercase) → [werte]. */
export function parseHeaders(head) {
  const headers = new Map();
  const lines = head.split(/\r?\n/);
  let cur = null;
  const push = () => {
    if (!cur) return;
    const i = cur.indexOf(':');
    if (i > 0) {
      const name = cur.slice(0, i).trim().toLowerCase();
      const value = cur.slice(i + 1).trim();
      if (!headers.has(name)) headers.set(name, []);
      headers.get(name).push(value);
    }
  };
  for (const line of lines) {
    if (/^[ \t]/.test(line) && cur !== null) cur += ' ' + line.trim();
    else { push(); cur = line; }
  }
  push();
  return headers;
}

/** «type/sub; a=b; c="d"» → { value, params }. Unterstützt RFC 2231 (name*=, name*0*=). */
export function parseParams(value = '') {
  const parts = [];
  let buf = '';
  let quoted = false;
  for (const ch of value) {
    if (ch === '"') quoted = !quoted;
    if (ch === ';' && !quoted) { parts.push(buf); buf = ''; } else buf += ch;
  }
  parts.push(buf);
  const params = {};
  const continued = {};
  for (const p of parts.slice(1)) {
    const i = p.indexOf('=');
    if (i < 0) continue;
    let key = p.slice(0, i).trim().toLowerCase();
    let val = p.slice(i + 1).trim();
    if (val.startsWith('"') && val.endsWith('"')) val = val.slice(1, -1).replace(/\\(.)/g, '$1');
    const m = /^([^*]+)\*(\d+)?(\*)?$/.exec(key);
    if (m) {
      const [, base, idx, enc] = m;
      (continued[base] ||= []).push({ idx: Number(idx || 0), val, enc: Boolean(enc) || (!idx && key.endsWith('*')) });
      continue;
    }
    params[key] = val;
  }
  for (const [base, pieces] of Object.entries(continued)) {
    pieces.sort((a, b) => a.idx - b.idx);
    let charset = 'utf-8';
    let joined = '';
    pieces.forEach((pc, n) => {
      let v = pc.val;
      if (pc.enc) {
        if (n === 0) {
          const m2 = /^([^']*)'[^']*'(.*)$/.exec(v);
          if (m2) { charset = m2[1] || charset; v = m2[2]; }
        }
        v = v.replace(/%([0-9a-fA-F]{2})/g, (_, h) => String.fromCharCode(parseInt(h, 16)));
      }
      joined += v;
    });
    params[base] = decodeText(fromBinary(joined), charset);
  }
  return { value: parts[0].trim().toLowerCase(), params };
}

/** Bytes in einem Zeichensatz → string (unbekannt: UTF-8, Fehler: latin1). */
export function decodeText(bytes, charset = 'utf-8') {
  try {
    return new TextDecoder(charset.toLowerCase(), { fatal: false }).decode(bytes);
  } catch {
    return toBinary(bytes);
  }
}

/** RFC 2047: =?UTF-8?B?...?= und =?ISO-8859-1?Q?...?= in Headern. */
export function decodeWords(s = '') {
  return s
    .replace(/\?=\s+=\?/g, '?==?')
    .replace(/=\?([^?]+)\?([bBqQ])\?([^?]*)\?=/g, (_, cs, enc, text) => {
      const bin = enc.toUpperCase() === 'B'
        ? safeAtob(text)
        : text.replace(/_/g, ' ').replace(/=([0-9a-fA-F]{2})/g, (__, h) => String.fromCharCode(parseInt(h, 16)));
      return decodeText(fromBinary(bin), cs);
    });
}

function safeAtob(s) {
  try { return atob(s.replace(/[^A-Za-z0-9+/=]/g, '')); } catch { return ''; }
}

function decodeQuotedPrintable(s) {
  return s
    .replace(/=\r?\n/g, '')
    .replace(/=([0-9a-fA-F]{2})/g, (_, h) => String.fromCharCode(parseInt(h, 16)));
}

function decodeBody(body, encoding) {
  switch ((encoding || '').toLowerCase()) {
    case 'base64': return fromBinary(safeAtob(body));
    case 'quoted-printable': return fromBinary(decodeQuotedPrintable(body));
    default: return fromBinary(body);
  }
}

function splitMultipart(body, boundary) {
  const delim = '--' + boundary;
  const parts = [];
  let pos = body.indexOf(delim);
  if (pos < 0) return parts;
  while (pos >= 0) {
    let start = pos + delim.length;
    if (body.startsWith('--', start)) break; // Schlussgrenze
    start = body.indexOf('\n', start);
    if (start < 0) break;
    start += 1;
    let next = body.indexOf('\n' + delim, start);
    if (next < 0) { parts.push(body.slice(start)); break; }
    let end = next;
    if (body[end - 1] === '\r') end -= 1;
    parts.push(body.slice(start, end));
    pos = next + 1;
  }
  return parts;
}

/**
 * Mail (Uint8Array oder binary string) → Baum aus Teilen:
 * { headers, type, params, filename, disposition, bytes, parts }
 */
export function parseMail(raw, depth = 0) {
  const bin = typeof raw === 'string' ? raw : toBinary(raw);
  const [head, body] = splitHeadBody(bin);
  const headers = parseHeaders(head);
  const get = (n) => (headers.get(n) || [])[0] || '';
  const ct = parseParams(get('content-type') || 'text/plain');
  const cd = parseParams(get('content-disposition'));
  const rawName = cd.params.filename || ct.params.name || '';
  const node = {
    headers,
    type: ct.value || 'text/plain',
    params: ct.params,
    disposition: cd.value,
    filename: decodeWords(rawName),
    bytes: null,
    parts: [],
  };
  if (depth >= MAX_DEPTH) return node;
  if (node.type.startsWith('multipart/') && ct.params.boundary) {
    node.parts = splitMultipart(body, ct.params.boundary).map((p) => parseMail(p, depth + 1));
  } else if (node.type === 'message/rfc822') {
    const inner = toBinary(decodeBody(body, get('content-transfer-encoding')));
    node.parts = [parseMail(inner, depth + 1)];
  } else {
    node.bytes = decodeBody(body, get('content-transfer-encoding'));
  }
  return node;
}

/** Alle Blätter (Teile mit Inhalt) der Reihe nach. */
export function leaves(node, out = []) {
  if (node.parts.length) node.parts.forEach((p) => leaves(p, out));
  else if (node.bytes) out.push(node);
  return out;
}

/** Erster Wert eines Headers, RFC-2047-dekodiert. */
export function header(node, name) {
  return decodeWords((node.headers.get(name.toLowerCase()) || [])[0] || '');
}

/** Reine Mailadresse aus «Name <a@b>» oder «a@b», kleingeschrieben. */
export function addressOf(value = '') {
  const m = /<([^>]+)>/.exec(value);
  return (m ? m[1] : value).trim().toLowerCase();
}
