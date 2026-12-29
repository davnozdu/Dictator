/**
 * Passes clipboard entries between a computer and the keyboard. It never sees what they say: both sides
 * encrypt with a key of their own, and what is kept here is ciphertext.
 *
 * GET /?since=<number>  with `Upgrade: websocket` and `Authorization: Bearer <token>`
 *   client → relay   binary: one sealed entry. Text "ping" is answered with "pong" without waking the object.
 *   relay → clients  binary: 8 bytes number, 8 bytes time (ms), both big-endian, then the sealed entry. First
 *                    everything after `since`, then every new entry as it comes, to its sender as well.
 */
import { DurableObject } from "cloudflare:workers";

const MAX_BYTES = 128 * 1024;
const KEEP_ENTRIES = 200;
const KEEP_MS = 7 * 24 * 60 * 60 * 1000;
const MAX_CLIENTS = 8;

export default {
  async fetch(request, env) {
    if (!(await allowed(request, env))) return new Response("Forbidden", { status: 403 });
    if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") return new Response("ok");
    return env.CLIPBOARD.get(env.CLIPBOARD.idFromName("clipboard")).fetch(request);
  },
};

/** The relay knows only the hash of the token, and the token does not reveal the key. */
async function allowed(request, env) {
  const token = /^Bearer ([A-Za-z0-9_-]{43})$/.exec(request.headers.get("Authorization") ?? "")?.[1];
  if (!token || !/^[0-9a-f]{64}$/.test(env.TOKEN_SHA256 ?? "")) return false;
  const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token));
  const known = Uint8Array.from(env.TOKEN_SHA256.match(/../g), (byte) => parseInt(byte, 16));
  return crypto.subtle.timingSafeEqual(hash, known);
}

export class Clipboard extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec(
      "CREATE TABLE IF NOT EXISTS entries (number INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL, body BLOB NOT NULL)",
    );
    // A new link has a new key: what was sealed with the old one is of no use to anybody.
    this.sql.exec("CREATE TABLE IF NOT EXISTS owner (token TEXT NOT NULL)");
    const owner = this.sql.exec("SELECT token FROM owner").toArray()[0]?.token;
    if (owner !== env.TOKEN_SHA256) {
      this.sql.exec("DELETE FROM entries");
      this.sql.exec("DELETE FROM owner");
      this.sql.exec("INSERT INTO owner (token) VALUES (?)", env.TOKEN_SHA256);
      for (const socket of ctx.getWebSockets()) socket.close(1008, "new link");
    }
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  async fetch(request) {
    // A phone that lost its network leaves its connection behind; the oldest makes room.
    const open = this.ctx.getWebSockets();
    for (const socket of open.slice(0, Math.max(0, open.length + 1 - MAX_CLIENTS))) socket.close(1000, "replaced");

    const { 0: client, 1: server } = new WebSocketPair();
    this.ctx.acceptWebSocket(server);
    const since = Number(new URL(request.url).searchParams.get("since"));
    const missed = this.sql.exec(
      "SELECT number, at, body FROM entries WHERE number > ? AND at > ? ORDER BY number",
      Number.isSafeInteger(since) && since > 0 ? since : 0,
      Date.now() - KEEP_MS,
    );
    for (const { number, at, body } of missed) server.send(framed(number, at, body));
    return new Response(null, { status: 101, webSocket: client });
  }

  webSocketMessage(socket, message) {
    if (typeof message === "string" || message.byteLength === 0) return;
    if (message.byteLength > MAX_BYTES) return socket.close(1009, "too large");
    const at = Date.now();
    const { number } = this.sql
      .exec("INSERT INTO entries (at, body) VALUES (?, ?) RETURNING number", at, message)
      .one();
    this.sql.exec("DELETE FROM entries WHERE number <= ? OR at <= ?", number - KEEP_ENTRIES, at - KEEP_MS);
    const frame = framed(number, at, message);
    for (const client of this.ctx.getWebSockets()) {
      try {
        client.send(frame);
      } catch {
        // Closing already; it asks for what it missed when it is back.
      }
    }
  }

  webSocketClose() {}
  webSocketError() {}
}

function framed(number, at, body) {
  const frame = new Uint8Array(16 + body.byteLength);
  const view = new DataView(frame.buffer);
  view.setBigUint64(0, BigInt(number));
  view.setBigUint64(8, BigInt(at));
  frame.set(new Uint8Array(body), 16);
  return frame;
}
