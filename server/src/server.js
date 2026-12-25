// Flipper0 server: runs the scanner and serves its flips to the mod.
//   GET /health            no auth, just { ok }
//   GET /v1/status         scanner status
//   GET /v1/flips?after=t  recent flips newer than t (ms)
//   GET /v1/stream         Server-Sent Events, one "flip" event per flip
// Auth: "Authorization: Bearer <token>", tokens from FLIPPER0_TOKENS. FLIPPER0_PUBLIC=1 serves without tokens.
"use strict";
const http = require("http");
const path = require("path");
const crypto = require("crypto");
const { Engine } = require("./engine");
const { loadEnv } = require("./env");

loadEnv(path.join(__dirname, "..", ".env"));

const num = (v, d) => { const n = Number(v); return Number.isFinite(n) && n >= 0 ? n : d; };
const config = {
  host: process.env.HOST || "127.0.0.1",
  port: num(process.env.PORT, 3010),
  tokens: String(process.env.FLIPPER0_TOKENS || "").split(",").map(t => t.trim()).filter(Boolean),
  public: process.env.FLIPPER0_PUBLIC === "1",
  dataDir: process.env.FLIPPER0_DATA_DIR || path.join(__dirname, "..", "data"),
  maxStreamsPerIp: num(process.env.FLIPPER0_MAX_STREAMS_PER_IP, 3),
  maxStreams: num(process.env.FLIPPER0_MAX_STREAMS, 300),
  trustProxy: process.env.FLIPPER0_TRUST_PROXY === "1"
};

function authorized(req) {
  if (config.public) return true;
  const header = String(req.headers.authorization || "");
  const given = header.startsWith("Bearer ") ? header.slice(7).trim() : "";
  if (!given) return false;
  const a = crypto.createHash("sha256").update(given).digest();
  return config.tokens.some(t => crypto.timingSafeEqual(a, crypto.createHash("sha256").update(t).digest()));
}

function clientIp(req) {
  if (config.trustProxy) {
    const fwd = String(req.headers["x-forwarded-for"] || "").split(",")[0].trim();
    if (fwd) return fwd;
  }
  return req.socket.remoteAddress || "?";
}

function send(res, code, body) {
  res.writeHead(code, { "content-type": "application/json", "cache-control": "no-store" });
  res.end(JSON.stringify(body));
}

function createServer(engine) {
  const streams = new Set();
  const perIp = new Map();

  engine.on("flip", flip => {
    const line = `event: flip\ndata: ${JSON.stringify(flip)}\n\n`;
    for (const s of streams) s.write(line);
  });
  const heartbeat = setInterval(() => { for (const s of streams) s.write(": ping\n\n"); }, 20_000);
  heartbeat.unref();

  const server = http.createServer((req, res) => {
    const url = new URL(req.url, "http://x");
    if (req.method !== "GET") return send(res, 405, { ok: false, error: "GET only" });
    if (url.pathname === "/health") return send(res, 200, { ok: true });
    if (!authorized(req)) return send(res, 401, { ok: false, error: "Missing or wrong token" });

    if (url.pathname === "/v1/status") return send(res, 200, { ok: true, status: engine.statusView() });
    if (url.pathname === "/v1/flips") {
      const after = num(url.searchParams.get("after"), 0);
      return send(res, 200, { ok: true, flips: engine.feed.filter(f => f.at > after).slice(0, 200) });
    }
    if (url.pathname === "/v1/stream") {
      const ip = clientIp(req);
      if (streams.size >= config.maxStreams || (perIp.get(ip) || 0) >= config.maxStreamsPerIp) {
        return send(res, 429, { ok: false, error: "Too many open streams" });
      }
      res.writeHead(200, { "content-type": "text/event-stream", "cache-control": "no-store", connection: "keep-alive", "x-accel-buffering": "no" });
      res.write(`event: hello\ndata: ${JSON.stringify({ status: engine.statusView() })}\n\n`);
      streams.add(res);
      perIp.set(ip, (perIp.get(ip) || 0) + 1);
      req.on("close", () => {
        streams.delete(res);
        const left = (perIp.get(ip) || 1) - 1;
        if (left > 0) perIp.set(ip, left); else perIp.delete(ip);
      });
      return;
    }
    send(res, 404, { ok: false, error: "Not found" });
  });
  server.on("close", () => clearInterval(heartbeat));
  return server;
}

function main() {
  if (!config.public && !config.tokens.length) {
    console.error("[flipper0] Set FLIPPER0_TOKENS (comma-separated) in server/.env, or FLIPPER0_PUBLIC=1 to serve without tokens.");
    process.exit(1);
  }
  const engine = new Engine({
    dataDir: config.dataDir,
    minProfit: num(process.env.FLIPPER0_MIN_PROFIT, 50_000),
    minPercent: num(process.env.FLIPPER0_MIN_PERCENT, 2),
    fullScanMs: Math.max(3, num(process.env.FLIPPER0_FULL_SCAN_MIN, 10)) * 60_000
  });
  engine.start();
  const server = createServer(engine);
  server.listen(config.port, config.host, () => console.log(`[flipper0] listening on ${config.host}:${config.port}${config.public ? " (public, no tokens)" : ""}`));
  const shutdown = () => { engine.stop(); server.close(); process.exit(0); };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}

if (require.main === module) main();
module.exports = { createServer, authorized, config };
