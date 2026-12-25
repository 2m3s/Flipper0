// Sign-in with the player's Minecraft account, the way a Minecraft server checks a joining player.
// No keys to hand out or leak:
//   1. POST /v1/auth/challenge          -> { serverId }  (random, single use, 60 s)
//   2. the mod calls Mojang's joinServer with its own session and that serverId (its access token only goes to Mojang)
//   3. POST /v1/auth/verify { username, serverId } -> we ask Mojang's hasJoined; if it confirms the account and the
//      account is allowed here, we hand back a random session token that expires.
"use strict";
const crypto = require("crypto");

const HAS_JOINED = "https://sessionserver.mojang.com/session/minecraft/hasJoined";
const CHALLENGE_MS = 60_000;
const SESSION_MS = 12 * 3_600_000;
const MAX_CHALLENGES = 10_000;

class Auth {
  /**
   * @param {object} o
   * @param {string[]} o.allow   usernames or UUIDs (with or without dashes) allowed in; ignored when `open`
   * @param {boolean}  o.open    any genuine Minecraft account may sign in
   * @param {Function} o.fetch   injectable for tests
   */
  constructor({ allow = [], open = false, fetch = globalThis.fetch, now = Date.now } = {}) {
    this.allow = new Set(allow.map(a => normalise(a)).filter(Boolean));
    this.open = open;
    this.fetch = fetch;
    this.now = now;
    this.challenges = new Map(); // serverId -> expires
    this.sessions = new Map();   // sha256(token) -> { uuid, name, expires }
  }

  challenge() {
    this.sweep();
    if (this.challenges.size >= MAX_CHALLENGES) throw Object.assign(new Error("Too many sign-ins right now"), { status: 429 });
    const serverId = crypto.randomBytes(16).toString("hex");
    this.challenges.set(serverId, this.now() + CHALLENGE_MS);
    return { serverId };
  }

  async verify({ username, serverId } = {}) {
    const name = String(username || "");
    const id = String(serverId || "");
    if (!/^[A-Za-z0-9_]{1,16}$/.test(name) || !/^[0-9a-f]{32}$/.test(id)) throw status(400, "Bad sign-in request");
    const expires = this.challenges.get(id);
    this.challenges.delete(id); // single use, even when it fails
    if (!expires || expires < this.now()) throw status(401, "Sign-in expired, try again");

    const url = `${HAS_JOINED}?username=${encodeURIComponent(name)}&serverId=${id}`;
    let res;
    try {
      res = await this.fetch(url, { signal: AbortSignal.timeout(10_000) });
    } catch {
      throw status(502, "Couldn't reach Mojang");
    }
    if (res.status === 204 || res.status === 404) throw status(401, "Mojang didn't confirm this account");
    if (!res.ok) throw status(502, `Mojang answered ${res.status}`);
    const profile = await res.json().catch(() => null);
    if (!profile?.id || !profile?.name) throw status(401, "Mojang didn't confirm this account");

    const uuid = normalise(profile.id);
    if (!this.allowed(uuid, profile.name)) throw status(403, `${profile.name} isn't allowed on this server`);
    const token = crypto.randomBytes(32).toString("base64url");
    const session = { uuid, name: profile.name, expires: this.now() + SESSION_MS };
    this.sessions.set(hash(token), session);
    return { token, name: session.name, expiresAt: session.expires };
  }

  allowed(uuid, name) {
    return this.open || this.allow.has(uuid) || this.allow.has(normalise(name));
  }

  /** The signed-in player for an "Authorization: Bearer" header, or null. */
  session(header) {
    const h = String(header || "");
    if (!h.startsWith("Bearer ")) return null;
    const key = hash(h.slice(7).trim());
    const s = this.sessions.get(key);
    if (!s) return null;
    if (s.expires < this.now() || !this.allowed(s.uuid, s.name)) { this.sessions.delete(key); return null; }
    return s;
  }

  sweep() {
    const now = this.now();
    for (const [k, exp] of this.challenges) if (exp < now) this.challenges.delete(k);
    for (const [k, s] of this.sessions) if (s.expires < now) this.sessions.delete(k);
  }
}

const hash = t => crypto.createHash("sha256").update(t).digest("hex");
const status = (code, message) => Object.assign(new Error(message), { status: code });
// UUIDs lose their dashes; names are matched case-insensitively.
const normalise = v => String(v || "").trim().toLowerCase().replace(/-/g, "");

module.exports = { Auth };
