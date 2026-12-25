// Turns an auction item into a price key and decides whether a listing is a flip.
"use strict";
const nbt = require("./nbt");

const TIERS = ["COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE", "SPECIAL", "VERY_SPECIAL"];
// Items whose worth hangs on data a simple key can't carry.
const UNPRICEABLE = new Set(["POTION", "SPLASH_POTION", "DUNGEON_POTION", "NEW_YEAR_CAKE", "ATTRIBUTE_SHARD"]);

const clean = s => String(s ?? "").replace(/\u00a7./g, "").trim();
const titleCase = s => String(s).toLowerCase().split("_").filter(Boolean).map(w => w[0].toUpperCase() + w.slice(1)).join(" ");

// Auction house cut when a flipper relists at `price` as BIN: creation fee (1% / 2% / 2.5% by price band)
// plus the 1% collection tax above 1M.
function ahFees(price) {
  const create = price >= 100e6 ? 0.025 : price >= 10e6 ? 0.02 : 0.01;
  const collect = price > 1e6 ? 0.01 : 0;
  return Math.round(price * (create + collect));
}

// { key, name, count, details } for one auction's item_bytes, or null if it can't be priced by key.
function itemInfo(itemBytes) {
  let root;
  try { root = nbt.decode(itemBytes); } catch { return null; }
  const item = Array.isArray(root?.i) ? root.i[0] : null;
  if (!item) return null;
  const tag = item.tag || {};
  const extra = tag.ExtraAttributes || {};
  const id = String(extra.id || "");
  if (!id || UNPRICEABLE.has(id)) return null;
  const name = clean(tag.display?.Name) || titleCase(id);
  const count = Number(item.Count) || 1;
  const details = [];
  let key = id;

  if (id === "PET") {
    let info;
    try { info = JSON.parse(extra.petInfo || "{}"); } catch { return null; }
    if (!info?.type) return null;
    const tier = Math.max(0, TIERS.indexOf(String(info.tier || "").toUpperCase()));
    const level = Number(/\[Lvl (\d+)\]/.exec(name)?.[1]) || 0;
    const band = level >= 200 ? "+200" : level >= 100 ? "+100" : "";
    key = `PET:${info.type}:${tier}${band}`;
    if (info.heldItem) details.push(titleCase(String(info.heldItem).replace(/^PET_ITEM_/, "")));
  } else if (id === "ENCHANTED_BOOK") {
    const list = Object.entries(extra.enchantments || {});
    if (list.length !== 1) return null;
    key = `BOOK:${list[0][0].toUpperCase()}:${list[0][1]}`;
  } else if (id === "RUNE" || id === "UNIQUE_RUNE") {
    const list = Object.entries(extra.runes || {});
    if (list.length !== 1) return null;
    key = `RUNE:${list[0][0].toUpperCase()}:${list[0][1]}`;
  } else {
    if (extra.rarity_upgrades) details.push("Recombobulated");
    const stars = Number(extra.upgrade_level || extra.dungeon_item_level) || 0;
    if (stars) details.push(`${stars} stars`);
    if (extra.hot_potato_count) details.push(`${extra.hot_potato_count} potato books`);
    if (extra.modifier) details.push(titleCase(extra.modifier));
  }
  return { key, name, count, details };
}

function median(values) {
  if (!values.length) return null;
  const s = values.slice().sort((a, b) => a - b);
  const m = s.length >> 1;
  return s.length % 2 ? s[m] : Math.round((s[m - 1] + s[m]) / 2);
}

// A listing at `cost` against the next-cheapest BIN and the recent median sale. null if it isn't a flip.
function judge({ cost, lowestBin, medianPrice }, { minProfit, minPercent }) {
  const refs = [lowestBin, medianPrice].filter(v => Number.isFinite(v) && v > 0);
  if (!refs.length || !(cost > 0)) return null;
  const target = Math.min(...refs);
  const profit = target - ahFees(target) - cost;
  const percent = Math.round(profit / cost * 1000) / 10;
  if (profit < minProfit || percent < minPercent) return null;
  return { target, profit, percent, source: target === lowestBin ? "LBIN" : "MEDIAN" };
}

module.exports = { ahFees, itemInfo, median, judge, clean, titleCase };
