// Per-player data, keyed by Minecraft UUID: their name and their filter. No account data, no tokens.
"use strict";
const store = require("./store");
const filter = require("./filter");

class Players {
  constructor(dataDir = null) {
    this.dataDir = dataDir;
    this.byUuid = new Map(Object.entries(dataDir ? store.read(dataDir, "players.json", {}) : {}));
    this.saveTimer = null;
  }

  get(uuid, name) {
    let p = this.byUuid.get(uuid);
    if (!p) {
      p = { name, filter: filter.highMargin(), createdAt: Date.now(), updatedAt: Date.now() };
      this.byUuid.set(uuid, p);
      this.save();
    } else {
      p.filter = filter.clean(p.filter); // keeps old saves valid when fields are added
      if (name && p.name !== name) { p.name = name; this.save(); }
    }
    return p;
  }

  setFilter(uuid, name, input) {
    const p = this.get(uuid, name);
    p.filter = filter.clean(input);
    p.updatedAt = Date.now();
    this.save();
    return p.filter;
  }

  save() {
    if (!this.dataDir || this.saveTimer) return;
    this.saveTimer = setTimeout(() => { this.saveTimer = null; this.flush(); }, 2_000);
    this.saveTimer.unref?.();
  }

  flush() {
    if (this.dataDir) store.write(this.dataDir, "players.json", Object.fromEntries(this.byUuid));
  }
}

module.exports = { Players };
