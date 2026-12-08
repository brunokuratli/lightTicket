// Speicher-Schnittstelle: Schlüssel/Wert (JSON) plus Dateien (Bytes).
//
//  get(key) → Objekt | null      put(key, obj, { ttl })      delete(key)
//  list(prefix) → [key]           getBlob/putBlob/deleteBlob
//
// MemoryStore für Tests und lokal; CloudflareStore für KV + R2.

export class MemoryStore {
  constructor(now = () => Date.now()) {
    this.now = now;
    this.kv = new Map();
    this.blobs = new Map();
  }

  #alive(key) {
    const e = this.kv.get(key);
    if (!e) return null;
    if (e.expires && e.expires <= this.now()) { this.kv.delete(key); return null; }
    return e;
  }

  async get(key) {
    const e = this.#alive(key);
    return e ? structuredClone(e.value) : null;
  }

  async put(key, value, { ttl } = {}) {
    this.kv.set(key, { value: structuredClone(value), expires: ttl ? this.now() + ttl * 1000 : 0 });
  }

  async delete(key) { this.kv.delete(key); }

  async list(prefix) {
    return [...this.kv.keys()].filter((k) => k.startsWith(prefix) && this.#alive(k)).sort();
  }

  async getBlob(key) { return this.blobs.has(key) ? new Uint8Array(this.blobs.get(key)) : null; }
  async putBlob(key, bytes) { this.blobs.set(key, new Uint8Array(bytes)); }
  async deleteBlob(key) { this.blobs.delete(key); }
}

/** Cloudflare: env.PORTAL_KV (Workers KV) und env.PORTAL_BLOBS (R2). */
export class CloudflareStore {
  constructor(kv, r2) {
    this.kvNs = kv;
    this.r2 = r2;
  }

  async get(key) { return this.kvNs.get(key, 'json'); }

  async put(key, value, { ttl } = {}) {
    // KV verlangt mindestens 60 Sekunden Ablaufzeit.
    const opts = ttl ? { expirationTtl: Math.max(60, Math.ceil(ttl)) } : undefined;
    await this.kvNs.put(key, JSON.stringify(value), opts);
  }

  async delete(key) { await this.kvNs.delete(key); }

  async list(prefix) {
    const keys = [];
    let cursor;
    do {
      const page = await this.kvNs.list({ prefix, cursor });
      keys.push(...page.keys.map((k) => k.name));
      cursor = page.list_complete ? undefined : page.cursor;
    } while (cursor);
    return keys;
  }

  async getBlob(key) {
    const obj = await this.r2.get(key);
    return obj ? new Uint8Array(await obj.arrayBuffer()) : null;
  }

  async putBlob(key, bytes) { await this.r2.put(key, bytes); }
  async deleteBlob(key) { await this.r2.delete(key); }
}
