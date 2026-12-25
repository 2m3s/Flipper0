// Small JSON file helpers for the data folder (never committed).
"use strict";
const fs = require("fs");
const path = require("path");

function read(dir, name, fallback) {
  try { return JSON.parse(fs.readFileSync(path.join(dir, name), "utf8")); } catch { return fallback; }
}

function write(dir, name, value) {
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, name);
  const tmp = `${file}.tmp`;
  fs.writeFileSync(tmp, JSON.stringify(value));
  fs.renameSync(tmp, file);
}

module.exports = { read, write };
