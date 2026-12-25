// Each player's flip filter, kept on the server under their Minecraft UUID. The mod only shows what passes.
"use strict";

const SOURCES = ["LBIN", "MEDIAN"];

function defaults() {
  return {
    minProfit: 500_000, minPercent: 5, minVolume: 1, maxCost: 0,
    maxSellDays: 0, maxVolatility: 0, minAgeDays: 0, priorityProfit: 0,
    sources: SOURCES.slice(), rules: [], blacklist: [], whitelist: []
  };
}

// 8M+ profit, 8%+, sells daily within 2 days, steady prices, no brand-new items, stricter margins on thin or big flips.
function highMargin() {
  return {
    ...defaults(),
    minProfit: 8_000_000, minPercent: 8, minVolume: 1,
    maxSellDays: 2, maxVolatility: 40, minAgeDays: 7, priorityProfit: 30_000_000,
    rules: [
      { name: "Thin margin: 8-15M profit needs 12%+", profitMin: 8_000_000, profitMax: 15_000_000, costMin: 0, costMax: 0, minPercent: 12 },
      { name: "250M+ buys need 12%+", profitMin: 0, profitMax: 0, costMin: 250_000_000, costMax: 0, minPercent: 12 }
    ]
  };
}

const PRESETS = { default: defaults, highmargin: highMargin };

const num = (v, max, fallback) => { const n = Number(v); return Number.isFinite(n) && n >= 0 ? Math.min(n, max) : fallback; };
const words = v => (Array.isArray(v) ? v : String(v || "").split(/[,\n]/))
  .map(w => String(w).trim().toLowerCase().slice(0, 48)).filter(Boolean).slice(0, 100);

// Whatever the mod sends, keep only known fields with sane values.
function clean(input = {}) {
  const d = defaults();
  const sources = (Array.isArray(input.sources) ? input.sources : d.sources).filter(s => SOURCES.includes(s));
  const rules = (Array.isArray(input.rules) ? input.rules : []).slice(0, 20).map(r => ({
    name: String(r?.name || "").slice(0, 60),
    profitMin: num(r?.profitMin, 1e13, 0), profitMax: num(r?.profitMax, 1e13, 0),
    costMin: num(r?.costMin, 1e13, 0), costMax: num(r?.costMax, 1e13, 0),
    minPercent: num(r?.minPercent, 10_000, 0)
  }));
  return {
    minProfit: Math.round(num(input.minProfit, 1e12, d.minProfit)),
    minPercent: num(input.minPercent, 10_000, d.minPercent),
    minVolume: num(input.minVolume, 1_000, d.minVolume),
    maxCost: Math.round(num(input.maxCost, 1e13, 0)),
    maxSellDays: num(input.maxSellDays, 365, 0),
    maxVolatility: Math.round(num(input.maxVolatility, 1_000, 0)),
    minAgeDays: Math.round(num(input.minAgeDays, 3_650, 0)),
    priorityProfit: Math.round(num(input.priorityProfit, 1e12, 0)),
    sources: sources.length ? sources : SOURCES.slice(),
    rules,
    blacklist: words(input.blacklist),
    whitelist: words(input.whitelist)
  };
}

const inRange = (v, min, max) => (min <= 0 || v >= min) && (max <= 0 || v <= max);

// null if the flip passes, otherwise why it doesn't. Unknown stats (no sales history yet) pass.
function reject(flip, f) {
  if (flip.profit < f.minProfit) return "profit";
  if (flip.percent < f.minPercent) return "percent";
  if (flip.volume < f.minVolume) return "volume";
  if (f.maxCost > 0 && flip.cost > f.maxCost) return "cost";
  if (f.maxSellDays > 0 && flip.sellDays != null && flip.sellDays > f.maxSellDays) return "slow seller";
  if (f.maxVolatility > 0 && flip.volatility != null && flip.volatility > f.maxVolatility) return "volatile";
  if (f.minAgeDays > 0 && flip.ageDays != null && flip.ageDays < f.minAgeDays) return "new item";
  if (f.sources.length && !f.sources.includes(flip.source)) return "finder";
  for (const r of f.rules) {
    if (inRange(flip.profit, r.profitMin, r.profitMax) && inRange(flip.cost, r.costMin, r.costMax) && flip.percent < r.minPercent) {
      return r.name || "rule";
    }
  }
  const text = `${flip.item} ${flip.key}`.toLowerCase();
  if (f.blacklist.some(w => text.includes(w))) return "blacklist";
  if (f.whitelist.length && !f.whitelist.some(w => text.includes(w))) return "whitelist";
  return null;
}

module.exports = { defaults, highMargin, PRESETS, clean, reject, SOURCES };
