// The flip scanner. Uses only Hypixel's public SkyBlock auction endpoints (no API key):
//  - auctions?page=0 every few seconds: new BIN listings appear there first.
//  - every page, every few minutes: rebuilds the lowest-BIN index (live BINs per key, cheapest first).
//  - auctions_ended every minute: real sale prices, for medians, volume and volatility.
// A new BIN is a flip when it is under the cheapest other BIN of the same key and (when the item sells often
// enough) under its recent median, by enough after auction house fees.
"use strict";
const { EventEmitter } = require("events");
const { itemInfo, median, judge } = require("./pricing");
const store = require("./store");

const API = "https://api.hypixel.net/v2/skyblock";
const SALES_WINDOW_MS = 3 * 86_400_000;
const MAX_SALES_PER_KEY = 200;
const MIN_SALES_FOR_MEDIAN = 3;
const FEED_MAX = 500;

class Engine extends EventEmitter {
  constructor(options = {}) {
    super();
    this.opts = {
      newPollMs: 8_000,
      endedPollMs: 60_000,
      fullScanMs: 10 * 60_000,
      minProfit: 50_000,
      minPercent: 2,
      dataDir: null,
      fetch: globalThis.fetch,
      ...options
    };
    this.index = new Map();     // key -> [{ uuid, price }] cheapest first
    this.keyOf = new Map();     // auction uuid -> key ("" = not priceable)
    this.names = new Map();     // key -> display name
    this.sales = new Map();     // key -> [[time, price]]
    this.firstSeen = new Map(); // key -> time we first saw it listed or sold
    this.feed = [];
    this.flipped = new Set();
    this.endedSeen = new Set();
    this.salesSince = Date.now();
    this.status = { ready: false, lastScan: 0, lastScanMs: 0, lastNew: 0, lastUpdated: 0, error: "", found: 0, started: Date.now() };
    this.timers = [];
  }

  // ---------- persistence ----------

  load() {
    if (!this.opts.dataDir) return;
    const saved = store.read(this.opts.dataDir, "sales.json", null);
    if (saved) {
      this.salesSince = saved.since || Date.now();
      this.sales = new Map(Object.entries(saved.sales || {}));
      this.firstSeen = new Map(Object.entries(saved.firstSeen || {}));
    }
    this.feed = store.read(this.opts.dataDir, "feed.json", []);
    for (const f of this.feed) this.flipped.add(f.id);
  }

  save() {
    if (!this.opts.dataDir) return;
    store.write(this.opts.dataDir, "sales.json", { since: this.salesSince, sales: Object.fromEntries(this.sales), firstSeen: Object.fromEntries(this.firstSeen) });
    store.write(this.opts.dataDir, "feed.json", this.feed.slice(0, 200));
  }

  // ---------- stats ----------

  stats(key, now = Date.now()) {
    const list = (this.sales.get(key) || []).filter(([t]) => now - t <= SALES_WINDOW_MS);
    const days = Math.max(1, Math.min(SALES_WINDOW_MS, now - this.salesSince) / 86_400_000);
    const prices = list.map(s => s[1]);
    let volatility = null;
    if (prices.length >= MIN_SALES_FOR_MEDIAN) {
      const mean = prices.reduce((a, b) => a + b, 0) / prices.length;
      const sd = Math.sqrt(prices.reduce((a, p) => a + (p - mean) ** 2, 0) / prices.length);
      volatility = Math.round(sd / mean * 100);
    }
    const volume = Math.round(list.length / days * 10) / 10;
    const seen = Number(this.firstSeen.get(key)) || now;
    // Anything already around in the first day of tracking is an established item (age unknown = null).
    const ageDays = seen - this.salesSince < 86_400_000 ? null : Math.floor((now - seen) / 86_400_000);
    return {
      median: prices.length >= MIN_SALES_FOR_MEDIAN ? median(prices) : null,
      volume,
      volatility,
      // Rough: days between sales. null until there is sales history.
      sellDays: volume > 0 ? Math.round(10 / volume) / 10 : null,
      ageDays
    };
  }

  // ---------- index ----------

  insert(map, key, uuid, price) {
    let list = map.get(key);
    if (!list) map.set(key, list = []);
    let lo = 0, hi = list.length;
    while (lo < hi) { const mid = (lo + hi) >> 1; if (list[mid].price <= price) lo = mid + 1; else hi = mid; }
    list.splice(lo, 0, { uuid, price });
  }

  remove(uuid) {
    const key = this.keyOf.get(uuid);
    const list = key && this.index.get(key);
    if (!list) return;
    const at = list.findIndex(l => l.uuid === uuid);
    if (at >= 0) list.splice(at, 1);
    if (!list.length) this.index.delete(key);
  }

  cheapestOther(key, uuid) {
    for (const l of this.index.get(key) || []) if (l.uuid !== uuid) return l.price;
    return null;
  }

  resolve(auction, into = this.keyOf) {
    const known = this.keyOf.get(auction.uuid);
    if (known !== undefined) { into.set(auction.uuid, known); return known ? { key: known } : null; }
    const info = itemInfo(auction.item_bytes);
    const key = info && info.count === 1 ? info.key : "";
    into.set(auction.uuid, key);
    this.keyOf.set(auction.uuid, key);
    if (key) {
      if (!this.names.has(key)) this.names.set(key, info.name);
      if (!this.firstSeen.has(key)) this.firstSeen.set(key, Date.now());
    }
    return key ? { key, info } : null;
  }

  // ---------- Hypixel ----------

  async get(path) {
    const r = await this.opts.fetch(`${API}${path}`, { signal: AbortSignal.timeout(20_000), headers: { "user-agent": "Flipper0" } });
    if (!r.ok) throw new Error(`${path} answered ${r.status}`);
    const body = await r.json();
    if (body.success === false) throw new Error(body.cause || "Hypixel refused the request");
    return body;
  }

  async fullScan() {
    const begin = Date.now();
    const first = await this.get("/auctions?page=0");
    const pages = [first];
    for (let p = 1; p < (first.totalPages || 1); p++) pages.push(await this.get(`/auctions?page=${p}`).catch(() => null));
    const index = new Map();
    const keyOf = new Map();
    for (const body of pages) {
      for (const a of body?.auctions || []) {
        if (!a.bin || a.claimed) continue;
        const found = this.resolve(a, keyOf);
        if (found) this.insert(index, found.key, a.uuid, a.starting_bid);
      }
    }
    this.index = index;
    this.keyOf = keyOf;
    Object.assign(this.status, { ready: true, lastScan: Date.now(), lastScanMs: Date.now() - begin, error: "" });
    if (!this.status.lastUpdated) this.status.lastUpdated = first.lastUpdated || 0;
  }

  async pollNew() {
    const body = await this.get("/auctions?page=0");
    if (body.lastUpdated && body.lastUpdated === this.status.lastUpdated) return;
    const previous = this.status.lastUpdated;
    this.status.lastUpdated = body.lastUpdated || Date.now();
    this.status.lastNew = Date.now();
    for (const a of body.auctions || []) this.consider(a, previous);
  }

  // One page-0 listing. Exposed for tests.
  consider(a, previous) {
    if (!a.bin || a.claimed || this.keyOf.has(a.uuid)) return null;
    const found = this.resolve(a);
    if (!found) return null;
    let flip = null;
    if (this.status.ready && previous && a.start >= previous - 90_000 && !this.flipped.has(a.uuid)) {
      const s = this.stats(found.key);
      const lowestBin = this.cheapestOther(found.key, a.uuid);
      const verdict = judge({ cost: a.starting_bid, lowestBin, medianPrice: s.median }, this.opts);
      if (verdict) flip = this.record(a, found, lowestBin, s, verdict);
    }
    this.insert(this.index, found.key, a.uuid, a.starting_bid);
    return flip;
  }

  async pollEnded() {
    const body = await this.get("/auctions_ended");
    const cutoff = Date.now() - SALES_WINDOW_MS;
    for (const a of body.auctions || []) {
      if (this.endedSeen.has(a.auction_id)) continue;
      this.endedSeen.add(a.auction_id);
      this.remove(a.auction_id);
      let key = this.keyOf.get(a.auction_id);
      if (key === undefined) {
        const info = itemInfo(a.item_bytes);
        key = info && info.count === 1 ? info.key : "";
        if (key && !this.names.has(key)) this.names.set(key, info.name);
      }
      this.keyOf.delete(a.auction_id);
      if (!key || !(a.price > 0) || !a.bin) continue;
      if (!this.firstSeen.has(key)) this.firstSeen.set(key, Date.now());
      let list = this.sales.get(key);
      if (!list) this.sales.set(key, list = []);
      list.push([a.timestamp || Date.now(), a.price]);
      while (list.length && (list[0][0] < cutoff || list.length > MAX_SALES_PER_KEY)) list.shift();
    }
    if (this.endedSeen.size > 20_000) {
      const keep = Array.from(this.endedSeen).slice(-5_000);
      this.endedSeen = new Set(keep);
    }
    this.save();
  }

  record(auction, found, lowestBin, s, verdict) {
    const flip = {
      id: auction.uuid,
      at: Date.now(),
      item: found.info?.name || this.names.get(found.key) || found.key,
      key: found.key,
      tier: String(auction.tier || ""),
      cost: auction.starting_bid,
      target: verdict.target,
      profit: verdict.profit,
      percent: verdict.percent,
      source: verdict.source,
      lowestBin,
      median: s.median,
      volume: s.volume,
      volatility: s.volatility,
      sellDays: s.sellDays,
      ageDays: s.ageDays,
      details: found.info?.details || []
    };
    this.flipped.add(flip.id);
    if (this.flipped.size > 5_000) this.flipped.delete(this.flipped.values().next().value);
    this.feed.unshift(flip);
    if (this.feed.length > FEED_MAX) this.feed.length = FEED_MAX;
    this.status.found++;
    this.emit("flip", flip);
    return flip;
  }

  // ---------- lifecycle ----------

  loop(fn, every) {
    let busy = false;
    const run = async () => {
      if (busy) return;
      busy = true;
      try { await fn.call(this); } catch (e) {
        this.status.error = String(e.message || e).slice(0, 300);
        console.warn(`[flipper0] ${fn.name} failed: ${this.status.error}`);
      } finally { busy = false; }
    };
    run();
    const t = setInterval(run, every);
    t.unref?.();
    this.timers.push(t);
  }

  start() {
    this.load();
    this.loop(this.fullScan, this.opts.fullScanMs);
    this.loop(this.pollNew, this.opts.newPollMs);
    this.loop(this.pollEnded, this.opts.endedPollMs);
  }

  stop() {
    for (const t of this.timers) clearInterval(t);
    this.timers = [];
    this.save();
  }

  statusView() {
    let listings = 0;
    for (const l of this.index.values()) listings += l.length;
    return { ...this.status, listings, items: this.index.size, pricedItems: this.sales.size, salesSince: this.salesSince };
  }
}

module.exports = { Engine };
