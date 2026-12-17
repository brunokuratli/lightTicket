// Ablage der Pakete: Nummer → verschlüsselte Bytes, mit Ablaufzeit.
//
//  put(id, bytes, expires)   get(id, now) → bytes | null   has(id, now)
//  delete(id)                 sweep(now) → Anzahl gelöschter Pakete
//
// MemoryStore für Tests und lokal, R2Store für Cloudflare. R2 statt KV, weil
// ein Paket sofort nach dem Hochladen überall lesbar sein muss (der Code wird
// Sekunden später gescannt); KV braucht dafür bis zu einer Minute.

export class MemoryStore {
  constructor() { this.map = new Map(); }

  #alive(id, now) {
    const e = this.map.get(id);
    if (!e) return null;
    if (e.expires <= now) { this.map.delete(id); return null; }
    return e;
  }

  async put(id, bytes, expires) { this.map.set(id, { bytes: new Uint8Array(bytes), expires }); }
  async get(id, now) { const e = this.#alive(id, now); return e ? new Uint8Array(e.bytes) : null; }
  async has(id, now) { return this.#alive(id, now) !== null; }
  async delete(id) { this.map.delete(id); }

  async sweep(now) {
    let n = 0;
    for (const [id, e] of this.map) if (e.expires <= now) { this.map.delete(id); n++; }
    return n;
  }
}

/** Cloudflare R2 (env.SCHLEUSE). Die Ablaufzeit ergibt sich aus dem Hochlade-Zeitpunkt. */
export class R2Store {
  constructor(bucket, ttlSeconds) {
    this.bucket = bucket;
    this.ttlMs = ttlSeconds * 1000;
  }

  #key(id) { return `b/${id}`; }
  #alive(obj, now) { return obj && obj.uploaded.getTime() + this.ttlMs > now; }

  async put(id, bytes) { await this.bucket.put(this.#key(id), bytes); }

  async get(id, now) {
    const obj = await this.bucket.get(this.#key(id));
    if (!obj) return null;
    if (!this.#alive(obj, now)) { await this.bucket.delete(this.#key(id)); return null; }
    return new Uint8Array(await obj.arrayBuffer());
  }

  async has(id, now) { return Boolean(this.#alive(await this.bucket.head(this.#key(id)), now)); }
  async delete(id) { await this.bucket.delete(this.#key(id)); }

  async sweep(now) {
    let n = 0;
    let cursor;
    do {
      const page = await this.bucket.list({ prefix: 'b/', cursor });
      const old = page.objects.filter((o) => !this.#alive(o, now)).map((o) => o.key);
      if (old.length) { await this.bucket.delete(old); n += old.length; }
      cursor = page.truncated ? page.cursor : undefined;
    } while (cursor);
    return n;
  }
}
