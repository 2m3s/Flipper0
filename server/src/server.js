// Flipper0 server: runs the scanner and serves its flips to the mod.
//   GET  /health              no sign-in, just { ok }
//   POST /v1/auth/challenge   start a Minecraft-account sign-in (see auth.js)
//   POST /v1/auth/verify      finish it, get a session token
//   GET  /v1/settings         your filter (kept on the server under your Minecraft UUID)
//   PUT  /v1/settings         save it: { filter }
//   POST /v1/settings/preset  load a preset: { name }
//   GET  /v1/status           scanner status
//   GET  /v1/flips?after=t    recent flips newer than t (ms) that pass your filter
//   GET  /v1/stream           Server-Sent Events, one "flip" event per flip that passes your filter
// Everything under /v1 except auth needs "Authorization: Bearer <session token>".
// Who may sign in: FLIPPER0_ALLOW (usernames or UUIDs), or FLIPPER0_OPEN=1 for any Minecraft account.
"use strict";
const http = require("http");
const path = require("path");
const { Engine } = require("./engine");
const { Auth } = require("./auth");
const { Players } = require("./players");
const filters = require("./filter");
const { loadEnv } = require("./env");

loadEnv(path.join(__dirname, "..", ".env"));

const num = (v, d) => { const n = Number(v); return Number.isFinite(n) && n >= 0 ? n : d; };
const list = v => String(v || "").split(/[,\s]+/).map(s => s.trim()).filter(Boolean);

function readConfig(env = process.env) {
  return {
    host: env.HOST || "127.0.0.1",
    port: num(env.PORT, 3012),
    allow: list(env.FLIPPER0_ALLOW),
    open: env.FLIPPER0_OPEN === "1",
    dataDir: env.FLIPPER0_DATA_DIR || path.join(__dirname, "..", "data"),
    maxStreamsPerIp: num(env.FLIPPER0_MAX_STREAMS_PER_IP, 3),
    maxStreams: num(env.FLIPPER0_MAX_STREAMS, 300),
    signInsPerMinute: num(env.FLIPPER0_SIGNINS_PER_MIN, 10),
    trustProxy: env.FLIPPER0_TRUST_PROXY === "1"
  };
}

function send(res, code, body) {
  res.writeHead(code, { "content-type": "application/json", "cache-control": "no-store" });
  res.end(JSON.stringify(body));
}

function readBody(req, limit = 2_048) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on("data", c => {
      size += c.length;
      if (size > limit) { reject(Object.assign(new Error("Body too large"), { status: 413 })); req.destroy(); return; }
      chunks.push(c);
    });
    req.on("end", () => {
      try { resolve(chunks.length ? JSON.parse(Buffer.concat(chunks).toString("utf8")) : {}); }
      catch { reject(Object.assign(new Error("Bad JSON"), { status: 400 })); }
    });
    req.on("error", reject);
  });
}

function createServer(engine, auth, config = readConfig(), players = new Players()) {
  const streams = new Set();
  const perIp = new Map();
  const signIns = new Map(); // ip -> [times]

  const clientIp = req => {
    if (config.trustProxy) {
      const fwd = String(req.headers["x-forwarded-for"] || "").split(",")[0].trim();
      if (fwd) return fwd;
    }
    return req.socket.remoteAddress || "?";
  };

  const tooManySignIns = ip => {
    const now = Date.now();
    const times = (signIns.get(ip) || []).filter(t => now - t < 60_000);
    times.push(now);
    signIns.set(ip, times);
    if (signIns.size > 10_000) signIns.clear();
    return times.length > config.signInsPerMinute;
  };

  // A flip as one player gets it: only if it passes their filter, marked when it's a priority flip for them.
  const forPlayer = (flip, session) => {
    const f = players.get(session.uuid, session.name).filter;
    if (filters.reject(flip, f)) return null;
    return { ...flip, priority: f.priorityProfit > 0 && flip.profit >= f.priorityProfit };
  };

  engine.on("flip", flip => {
    for (const s of streams) {
      const mine = forPlayer(flip, s.session);
      if (mine) s.write(`event: flip\ndata: ${JSON.stringify(mine)}\n\n`);
    }
  });
  const heartbeat = setInterval(() => {
    for (const s of streams) {
      // A session that expired (or was taken off the allow-list) is dropped; the mod signs in again.
      if (!auth.session(s.authHeader)) { s.end(); continue; }
      s.write(": ping\n\n");
    }
  }, 20_000);
  heartbeat.unref();

  const server = http.createServer(async (req, res) => {
    try {
      const url = new URL(req.url, "http://x");
      const route = `${req.method} ${url.pathname}`;
      if (route === "GET /health") return send(res, 200, { ok: true });

      if (route === "POST /v1/auth/challenge" || route === "POST /v1/auth/verify") {
        if (tooManySignIns(clientIp(req))) return send(res, 429, { ok: false, error: "Too many sign-ins, wait a minute" });
        if (route === "POST /v1/auth/challenge") return send(res, 200, { ok: true, ...auth.challenge() });
        const result = await auth.verify(await readBody(req));
        console.log(`[flipper0] ${result.name} signed in`);
        return send(res, 200, { ok: true, ...result });
      }

      const session = auth.session(req.headers.authorization);
      if (!session) return send(res, 401, { ok: false, error: "Sign in first" });

      if (route === "GET /v1/settings") {
        return send(res, 200, { ok: true, you: session.name, filter: players.get(session.uuid, session.name).filter, presets: Object.keys(filters.PRESETS) });
      }
      if (route === "PUT /v1/settings") {
        const body = await readBody(req, 16_384);
        return send(res, 200, { ok: true, filter: players.setFilter(session.uuid, session.name, body.filter) });
      }
      if (route === "POST /v1/settings/preset") {
        const preset = filters.PRESETS[String((await readBody(req)).name || "").toLowerCase()];
        if (!preset) return send(res, 400, { ok: false, error: "Unknown preset" });
        return send(res, 200, { ok: true, filter: players.setFilter(session.uuid, session.name, preset()) });
      }
      if (req.method !== "GET") return send(res, 405, { ok: false, error: "Method not allowed" });

      if (url.pathname === "/v1/status") return send(res, 200, { ok: true, you: session.name, status: engine.statusView() });
      if (url.pathname === "/v1/flips") {
        const after = num(url.searchParams.get("after"), 0);
        const flips = engine.feed.filter(f => f.at > after).map(f => forPlayer(f, session)).filter(Boolean).slice(0, 200);
        return send(res, 200, { ok: true, flips });
      }
      if (url.pathname === "/v1/stream") {
        const ip = clientIp(req);
        if (streams.size >= config.maxStreams || (perIp.get(ip) || 0) >= config.maxStreamsPerIp) {
          return send(res, 429, { ok: false, error: "Too many open streams" });
        }
        res.writeHead(200, { "content-type": "text/event-stream", "cache-control": "no-store", connection: "keep-alive", "x-accel-buffering": "no" });
        res.write(`event: hello\ndata: ${JSON.stringify({ you: session.name, status: engine.statusView() })}\n\n`);
        res.authHeader = req.headers.authorization;
        res.session = session;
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
    } catch (e) {
      if (!res.headersSent) send(res, e.status || 500, { ok: false, error: e.status ? e.message : "Server error" });
      if (!e.status) console.warn("[flipper0] request failed:", e);
    }
  });
  server.on("close", () => clearInterval(heartbeat));
  return server;
}

function main() {
  const config = readConfig();
  if (!config.open && !config.allow.length) {
    console.error("[flipper0] Set FLIPPER0_ALLOW (Minecraft usernames or UUIDs) in server/.env, or FLIPPER0_OPEN=1 to let any Minecraft account in.");
    process.exit(1);
  }
  const engine = new Engine({
    dataDir: config.dataDir,
    minProfit: num(process.env.FLIPPER0_MIN_PROFIT, 50_000),
    minPercent: num(process.env.FLIPPER0_MIN_PERCENT, 2),
    fullScanMs: Math.max(3, num(process.env.FLIPPER0_FULL_SCAN_MIN, 10)) * 60_000
  });
  engine.start();
  const auth = new Auth({ allow: config.allow, open: config.open });
  const players = new Players(config.dataDir);
  const server = createServer(engine, auth, config, players);
  server.listen(config.port, config.host, () => console.log(`[flipper0] listening on ${config.host}:${config.port}`
    + (config.open ? " (any Minecraft account)" : ` (${config.allow.length} allowed account(s))`)));
  const shutdown = () => { engine.stop(); players.flush(); server.close(); process.exit(0); };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}

if (require.main === module) main();
module.exports = { createServer, readConfig };
