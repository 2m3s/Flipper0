"use strict";
const test = require("node:test");
const assert = require("node:assert");
const { reject, highMargin, defaults, clean } = require("../src/filter");

const flip = o => ({ item: "Hyperion", key: "HYPERION", cost: 100_000_000, profit: 20_000_000, percent: 20, source: "LBIN",
  volume: 5, volatility: 10, sellDays: 0.2, ageDays: null, ...o });

test("high margin preset", () => {
  const f = highMargin();
  assert.strictEqual(reject(flip(), f), null);
  assert.strictEqual(reject(flip({ profit: 5_000_000 }), f), "profit");
  assert.strictEqual(reject(flip({ profit: 10_000_000, percent: 10 }), f), "Thin margin: 8-15M profit needs 12%+");
  assert.strictEqual(reject(flip({ cost: 300_000_000, percent: 10 }), f), "250M+ buys need 12%+");
  assert.strictEqual(reject(flip({ sellDays: 3 }), f), "slow seller");
  assert.strictEqual(reject(flip({ volatility: 50 }), f), "volatile");
  assert.strictEqual(reject(flip({ ageDays: 2 }), f), "new item");
  assert.strictEqual(reject(flip({ volatility: null, sellDays: null }), f), null); // no history yet: passes
});

test("words and finders", () => {
  const f = { ...defaults(), blacklist: ["hyper"], sources: ["MEDIAN"] };
  assert.strictEqual(reject(flip({ source: "MEDIAN" }), f), "blacklist");
  assert.strictEqual(reject(flip({ item: "Necron's Blade" }), f), "finder");
  assert.strictEqual(reject(flip({ item: "Valk", key: "VALK", source: "MEDIAN" }), { ...defaults(), whitelist: ["hyperion"] }), "whitelist");
});

test("clean keeps only known, sane fields", () => {
  const c = clean({ minProfit: "abc", maxCost: 5e6, sources: ["NOPE"], blacklist: "a, b ,", evil: true, rules: [{ minPercent: 9, x: 1 }] });
  assert.strictEqual(c.minProfit, defaults().minProfit);
  assert.strictEqual(c.maxCost, 5e6);
  assert.deepStrictEqual(c.sources, ["LBIN", "MEDIAN"]);
  assert.deepStrictEqual(c.blacklist, ["a", "b"]);
  assert.strictEqual(c.evil, undefined);
  assert.deepStrictEqual(Object.keys(c.rules[0]).sort(), ["costMax", "costMin", "minPercent", "name", "profitMax", "profitMin"]);
});
