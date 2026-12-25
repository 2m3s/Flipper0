"use strict";
const test = require("node:test");
const assert = require("node:assert");
const nbt = require("../src/nbt");
const { Engine } = require("../src/engine");
const { Auth } = require("../src/auth");
const { createServer, readConfig } = require("../src/server");

const bytes = id => nbt.encode({ i: [{ id: 1, Count: 1, tag: { display: { Name: id }, ExtraAttributes: { id } } }] });

// Stands in for Mojang's hasJoined: confirms whoever "joined" a serverId through `join`.
function fakeMojang() {
  const joined = new Map(); // serverId -> { id, name }
  return {
    join: (serverId, name, id) => joined.set(serverId, { id, name }),
    fetch: async url => {
      const u = new URL(url);
      const who = joined.get(u.searchParams.get("serverId"));
      if (!who || who.name.toLowerCase() !== u.searchParams.get("username").toLowerCase()) return { status: 204, ok: true, json: async () => null };
      return { status: 200, ok: true, json: async () => who };
    }
  };
}

test("engine finds a flip under the next lowest BIN", () => {
  const engine = new Engine({ minProfit: 100_000, minPercent: 2 });
  engine.status.ready = true;
  engine.consider({ uuid: "a", bin: true, starting_bid: 20_000_000, item_bytes: bytes("HYPERION"), start: 0 }, 0);
  const flip = engine.consider({ uuid: "b", bin: true, starting_bid: 15_000_000, item_bytes: bytes("HYPERION"), start: 1_000 }, 1_000);
  assert.ok(flip);
  assert.strictEqual(flip.lowestBin, 20_000_000);
  assert.strictEqual(flip.source, "LBIN");
  assert.strictEqual(engine.consider({ uuid: "c", bin: true, starting_bid: 19_900_000, item_bytes: bytes("HYPERION"), start: 2_000 }, 2_000), null);
});

test("auth: only Mojang-confirmed, allowed accounts get a session; challenges are single use", async () => {
  const mojang = fakeMojang();
  const auth = new Auth({ allow: ["Alice", "0000000000000000000000000000000b"], fetch: mojang.fetch });

  const { serverId } = auth.challenge();
  mojang.join(serverId, "Alice", "0000000000000000000000000000000a");
  const ok = await auth.verify({ username: "Alice", serverId });
  assert.strictEqual(ok.name, "Alice");
  assert.ok(auth.session(`Bearer ${ok.token}`));
  assert.strictEqual(auth.session("Bearer wrong"), null);
  await assert.rejects(auth.verify({ username: "Alice", serverId }), e => e.status === 401); // reused

  const second = auth.challenge().serverId; // allowed by UUID, any name
  mojang.join(second, "Bob", "00000000-0000-0000-0000-00000000000b");
  assert.strictEqual((await auth.verify({ username: "Bob", serverId: second })).name, "Bob");

  const notJoined = auth.challenge().serverId; // claims to be Alice but never joined
  await assert.rejects(auth.verify({ username: "Alice", serverId: notJoined }), e => e.status === 401);

  const stranger = auth.challenge().serverId;
  mojang.join(stranger, "Mallory", "0000000000000000000000000000000c");
  await assert.rejects(auth.verify({ username: "Mallory", serverId: stranger }), e => e.status === 403);

  const open = new Auth({ open: true, fetch: mojang.fetch });
  const anyone = open.challenge().serverId;
  mojang.join(anyone, "Mallory", "0000000000000000000000000000000c");
  assert.strictEqual((await open.verify({ username: "Mallory", serverId: anyone })).name, "Mallory");
});

test("auth: sessions expire", async () => {
  let now = 1_000;
  const mojang = fakeMojang();
  const auth = new Auth({ allow: ["Alice"], fetch: mojang.fetch, now: () => now });
  const { serverId } = auth.challenge();
  mojang.join(serverId, "Alice", "a".repeat(32));
  const { token } = await auth.verify({ username: "Alice", serverId });
  now += 13 * 3_600_000;
  assert.strictEqual(auth.session(`Bearer ${token}`), null);
});

test("server: sign in over HTTP, then stream flips", async () => {
  const mojang = fakeMojang();
  const engine = new Engine();
  const auth = new Auth({ allow: ["Alice"], fetch: mojang.fetch });
  const server = createServer(engine, auth, readConfig({}));
  await new Promise(r => server.listen(0, "127.0.0.1", r));
  const base = `http://127.0.0.1:${server.address().port}`;
  try {
    assert.strictEqual((await fetch(`${base}/health`)).status, 200);
    assert.strictEqual((await fetch(`${base}/v1/flips`)).status, 401);

    const { serverId } = await (await fetch(`${base}/v1/auth/challenge`, { method: "POST" })).json();
    mojang.join(serverId, "Alice", "a".repeat(32));
    const verify = await fetch(`${base}/v1/auth/verify`, { method: "POST", body: JSON.stringify({ username: "Alice", serverId }) });
    assert.strictEqual(verify.status, 200);
    const { token } = await verify.json();
    const headers = { authorization: `Bearer ${token}` };
    assert.strictEqual((await fetch(`${base}/v1/flips`, { headers })).status, 200);

    const ctrl = new AbortController();
    const stream = await fetch(`${base}/v1/stream`, { headers, signal: ctrl.signal });
    const reader = stream.body.getReader();
    let text = new TextDecoder().decode((await reader.read()).value);
    assert.match(text, /event: hello/);
    // Alice starts on the high-margin preset: a 2M flip is filtered out, a 40M one gets through as priority.
    const base40 = { item: "Hyperion", key: "HYPERION", cost: 300_000_000, source: "LBIN", volume: 5, volatility: 10, sellDays: 0.2, ageDays: null };
    engine.emit("flip", { ...base40, id: "small", profit: 2_000_000, percent: 20 });
    engine.emit("flip", { ...base40, id: "big", profit: 40_000_000, percent: 13 });
    while (!text.includes("event: flip")) text += new TextDecoder().decode((await reader.read()).value);
    assert.doesNotMatch(text, /"id":"small"/);
    assert.match(text, /"id":"big"/);
    assert.match(text, /"priority":true/);
    ctrl.abort();

    // Settings live on the server, per account.
    const got = await (await fetch(`${base}/v1/settings`, { headers })).json();
    assert.strictEqual(got.filter.minProfit, 8_000_000);
    const put = await fetch(`${base}/v1/settings`, { method: "PUT", headers, body: JSON.stringify({ filter: { ...got.filter, minProfit: 1_000_000, minPercent: -5, junk: 1 } }) });
    const saved = (await put.json()).filter;
    assert.strictEqual(saved.minProfit, 1_000_000);
    assert.strictEqual(saved.minPercent, 5); // bad value falls back to the default
    assert.strictEqual(saved.junk, undefined);
    const preset = await (await fetch(`${base}/v1/settings/preset`, { method: "POST", headers, body: JSON.stringify({ name: "default" }) })).json();
    assert.strictEqual(preset.filter.minProfit, 500_000);
    assert.strictEqual((await fetch(`${base}/v1/settings`, { method: "PUT", body: "{}" })).status, 401);

    const bad = await fetch(`${base}/v1/auth/verify`, { method: "POST", body: "{nope" });
    assert.strictEqual(bad.status, 400);
  } finally {
    server.closeAllConnections?.();
    await new Promise(r => server.close(r));
  }
});
