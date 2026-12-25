"use strict";
process.env.FLIPPER0_TOKENS = "good-token";
const test = require("node:test");
const assert = require("node:assert");
const nbt = require("../src/nbt");
const { Engine } = require("../src/engine");
const { createServer } = require("../src/server");

const bytes = id => nbt.encode({ i: [{ id: 1, Count: 1, tag: { display: { Name: id }, ExtraAttributes: { id } } }] });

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

test("server needs a token and streams flips", async () => {
  const engine = new Engine();
  const server = createServer(engine);
  await new Promise(r => server.listen(0, "127.0.0.1", r));
  const base = `http://127.0.0.1:${server.address().port}`;
  try {
    assert.strictEqual((await fetch(`${base}/health`)).status, 200);
    assert.strictEqual((await fetch(`${base}/v1/flips`)).status, 401);
    assert.strictEqual((await fetch(`${base}/v1/flips`, { headers: { authorization: "Bearer nope" } })).status, 401);
    const ok = await fetch(`${base}/v1/flips`, { headers: { authorization: "Bearer good-token" } });
    assert.strictEqual(ok.status, 200);

    const ctrl = new AbortController();
    const stream = await fetch(`${base}/v1/stream`, { headers: { authorization: "Bearer good-token" }, signal: ctrl.signal });
    const reader = stream.body.getReader();
    let text = "";
    text += new TextDecoder().decode((await reader.read()).value);
    assert.match(text, /event: hello/);
    engine.emit("flip", { id: "x", item: "Test" });
    while (!text.includes("event: flip")) text += new TextDecoder().decode((await reader.read()).value);
    assert.match(text, /"id":"x"/);
    ctrl.abort();
  } finally {
    server.closeAllConnections?.();
    await new Promise(r => server.close(r));
  }
});
