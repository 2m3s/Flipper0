"use strict";
const test = require("node:test");
const assert = require("node:assert");
const nbt = require("../src/nbt");
const { ahFees, itemInfo, judge, median } = require("../src/pricing");

const item = (extra, name = "§6Hyperion", count = 1) =>
  nbt.encode({ i: [{ id: 1, Count: count, tag: { display: { Name: name }, ExtraAttributes: extra } }] });

test("NBT round trip", () => {
  const back = nbt.decode(nbt.encode({ a: "x", b: 5, c: [{ d: 1 }] }));
  assert.deepStrictEqual(back, { a: "x", b: 5, c: [{ d: 1 }] });
});

test("auction house fees by price band", () => {
  assert.strictEqual(ahFees(500_000), 5_000);
  assert.strictEqual(ahFees(5_000_000), 100_000);
  assert.strictEqual(ahFees(50_000_000), 1_500_000);
  assert.strictEqual(ahFees(200_000_000), 7_000_000);
});

test("item keys", () => {
  assert.strictEqual(itemInfo(item({ id: "HYPERION", rarity_upgrades: 1 })).key, "HYPERION");
  assert.deepStrictEqual(itemInfo(item({ id: "HYPERION", rarity_upgrades: 1 })).details, ["Recombobulated"]);
  assert.strictEqual(itemInfo(item({ id: "ENCHANTED_BOOK", enchantments: { ultimate_chimera: 5 } }, "Book")).key, "BOOK:ULTIMATE_CHIMERA:5");
  assert.strictEqual(itemInfo(item({ id: "ENCHANTED_BOOK", enchantments: { sharpness: 5, smite: 5 } })), null);
  assert.strictEqual(itemInfo(item({ id: "PET", petInfo: JSON.stringify({ type: "ENDER_DRAGON", tier: "LEGENDARY" }) }, "[Lvl 100] Ender Dragon")).key, "PET:ENDER_DRAGON:4+100");
  assert.strictEqual(itemInfo(item({ id: "POTION" })), null);
  assert.strictEqual(itemInfo("not nbt"), null);
});

test("median", () => {
  assert.strictEqual(median([]), null);
  assert.strictEqual(median([3, 1, 2]), 2);
  assert.strictEqual(median([1, 2, 3, 4]), 3);
});

test("judge picks the lower reference and applies fees", () => {
  const limits = { minProfit: 100_000, minPercent: 2 };
  const flip = judge({ cost: 10_000_000, lowestBin: 12_000_000, medianPrice: 13_000_000 }, limits);
  assert.strictEqual(flip.source, "LBIN");
  assert.strictEqual(flip.profit, 12_000_000 - 360_000 - 10_000_000);
  assert.strictEqual(judge({ cost: 10_000_000, lowestBin: 10_100_000, medianPrice: null }, limits), null);
  assert.strictEqual(judge({ cost: 10_000_000, lowestBin: null, medianPrice: null }, limits), null);
});
