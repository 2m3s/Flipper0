// Minimal reader for the gzipped, base64 NBT that Hypixel puts in `item_bytes`.
// Big-endian, named root compound. Returns plain JS objects; lists become arrays, longs become Numbers.
"use strict";
const zlib = require("zlib");

function decode(base64) {
  const buf = zlib.gunzipSync(Buffer.from(String(base64), "base64"));
  const r = { buf, pos: 0 };
  const type = r.buf.readUInt8(r.pos++);
  if (type !== 10) throw new Error("NBT root is not a compound");
  readString(r); // root name
  return readPayload(r, 10, 0);
}

function readString(r) {
  const len = r.buf.readUInt16BE(r.pos);
  r.pos += 2;
  const s = r.buf.toString("utf8", r.pos, r.pos + len);
  r.pos += len;
  return s;
}

function readPayload(r, type, depth) {
  if (depth > 64) throw new Error("NBT nested too deep");
  const b = r.buf;
  switch (type) {
    case 1: return b.readInt8(r.pos++);
    case 2: { const v = b.readInt16BE(r.pos); r.pos += 2; return v; }
    case 3: { const v = b.readInt32BE(r.pos); r.pos += 4; return v; }
    case 4: { const v = Number(b.readBigInt64BE(r.pos)); r.pos += 8; return v; }
    case 5: { const v = b.readFloatBE(r.pos); r.pos += 4; return v; }
    case 6: { const v = b.readDoubleBE(r.pos); r.pos += 8; return v; }
    case 7: { const n = b.readInt32BE(r.pos); r.pos += 4; const v = b.subarray(r.pos, r.pos + n); r.pos += n; return Array.from(v); }
    case 8: return readString(r);
    case 9: {
      const inner = b.readUInt8(r.pos++);
      const n = b.readInt32BE(r.pos); r.pos += 4;
      const out = [];
      for (let i = 0; i < n; i++) out.push(readPayload(r, inner, depth + 1));
      return out;
    }
    case 10: {
      const out = {};
      for (;;) {
        const t = b.readUInt8(r.pos++);
        if (t === 0) return out;
        const name = readString(r);
        out[name] = readPayload(r, t, depth + 1);
      }
    }
    case 11: { const n = b.readInt32BE(r.pos); r.pos += 4; const out = []; for (let i = 0; i < n; i++) { out.push(b.readInt32BE(r.pos)); r.pos += 4; } return out; }
    case 12: { const n = b.readInt32BE(r.pos); r.pos += 4; const out = []; for (let i = 0; i < n; i++) { out.push(Number(b.readBigInt64BE(r.pos))); r.pos += 8; } return out; }
    default: throw new Error(`Unknown NBT tag ${type}`);
  }
}

// Encoder, only used by the tests to build sample items.
function encode(obj) {
  const parts = [];
  const u8 = v => parts.push(Buffer.from([v]));
  const str = s => { const d = Buffer.from(s, "utf8"); const h = Buffer.alloc(2); h.writeUInt16BE(d.length); parts.push(h, d); };
  const typeOf = v => Array.isArray(v) ? 9 : typeof v === "string" ? 8 : typeof v === "object" ? 10 : 3;
  const payload = (v, t) => {
    if (t === 3) { const h = Buffer.alloc(4); h.writeInt32BE(v); parts.push(h); }
    else if (t === 8) str(v);
    else if (t === 9) { const inner = v.length ? typeOf(v[0]) : 10; u8(inner); const h = Buffer.alloc(4); h.writeInt32BE(v.length); parts.push(h); v.forEach(x => payload(x, inner)); }
    else { for (const [k, x] of Object.entries(v)) { const tt = typeOf(x); u8(tt); str(k); payload(x, tt); } u8(0); }
  };
  u8(10); str(""); payload(obj, 10);
  return zlib.gzipSync(Buffer.concat(parts)).toString("base64");
}

module.exports = { decode, encode };
