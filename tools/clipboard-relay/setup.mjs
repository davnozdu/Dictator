#!/usr/bin/env node
// Puts the relay into your Cloudflare account and makes the link that joins your devices.
//   node setup.mjs <file for the link>
// The link holds the key to everything that is copied: keep the file to yourself. Run it again for a new key;
// devices with the old link are locked out then.
import { spawnSync } from "node:child_process";
import { createHash, hkdfSync, randomBytes } from "node:crypto";
import { writeFileSync } from "node:fs";
import { dirname } from "node:path";
import { fileURLToPath } from "node:url";

const file = process.argv[2];
if (!file) throw new Error("usage: node setup.mjs <file for the link>");
const wrangler = (args, input) => {
  const run = spawnSync("npx", ["--yes", "wrangler", ...args], {
    cwd: dirname(fileURLToPath(import.meta.url)), input, encoding: "utf8", stdio: ["pipe", "pipe", "inherit"],
  });
  if (run.status !== 0) throw new Error(`wrangler ${args[0]} failed\n${run.stdout}`);
  return run.stdout;
};

const key = randomBytes(32);
const token = Buffer.from(hkdfSync("sha256", key, "", "dictator clipboard token", 32)).toString("base64url");
const host = /https:\/\/([a-z0-9.-]+\.workers\.dev)/.exec(wrangler(["deploy"]))?.[1];
if (!host) throw new Error("wrangler did not say where the relay is");
wrangler(["secret", "put", "TOKEN_SHA256"], createHash("sha256").update(token).digest("hex"));
writeFileSync(file, `dictator://clipboard/${host}#${key.toString("base64url")}\n`, { mode: 0o600 });
console.log(`The relay runs. The link is in ${file}`);
