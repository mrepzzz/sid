// SID relay: a mailbox between a parent's computer and a child's phone. It only
// stores sealed messages it can't read: they're encrypted on the parent's
// computer and the child's phone with a key the relay never sees. Each mailbox
// is a 32-character name only that key gives.
//
// SID (checked about once a minute, kept in KV):
//   PUT /v1/<box>/<rules|status>    store a sealed message (up to 64 KB)
//   GET /v1/<box>/<rules|status>    read it (404 if there is none)
//
// Sofie (delivered at once, kept in a Durable Object per mailbox):
//   PUT /v1/<box>/message           the computer's message for the phone
//   PUT /v1/<box>/report            what the phone did with it
//   GET /v1/<box>/live/<phone|mac>  a WebSocket that gets the other side's
//                                   last message now and each new one as it comes

import { DurableObject } from "cloudflare:workers";

const PATH = /^\/v1\/([0-9a-f]{32})\/(rules|status|message|report|live\/phone|live\/mac)$/;
const MAX = 64 * 1024;
const DAYS = 60;
/** Who each kind of message is for. */
const READER = { message: "phone", report: "mac" };

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/") return new Response("SID relay\n", { headers: { "content-type": "text/plain" } });
    const m = PATH.exec(url.pathname);
    if (!m) return new Response("Not found\n", { status: 404 });
    const [, box, kind] = m;
    const key = `${box}/${kind}`;

    if (kind.startsWith("live/")) {
      if (request.headers.get("upgrade")?.toLowerCase() !== "websocket") return new Response("", { status: 426 });
      return live(env, box).connect(request);
    }
    if (request.method === "PUT") {
      const body = await request.text();
      if (body.length > MAX) return new Response("Too big\n", { status: 413 });
      if (!/^[A-Za-z0-9+/=]+$/.test(body)) return new Response("Not a sealed message\n", { status: 400 });
      if (READER[kind]) await live(env, box).store(kind, body);
      else await env.BOXES.put(key, body, { expirationTtl: DAYS * 86400 });
      return new Response(null, { status: 204 });
    }
    if (request.method === "GET" && !READER[kind]) {
      const value = await env.BOXES.get(key);
      if (value === null) return new Response("", { status: 404 });
      return new Response(value, { headers: { "content-type": "text/plain", "cache-control": "no-store" } });
    }
    return new Response("", { status: 405, headers: { allow: READER[kind] ? "PUT" : "GET, PUT" } });
  },
};

function live(env, box) {
  const stub = env.LIVE.get(env.LIVE.idFromName(box));
  // A WebSocket has to go through fetch; everything else is a plain call.
  return { connect: (request) => stub.fetch(request), store: (kind, body) => stub.store(kind, body) };
}

/** One Sofie mailbox. It sleeps between messages while the WebSockets stay open. */
export class Live extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    // Answered by Cloudflare without waking the mailbox.
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  async store(kind, body) {
    const message = { body, at: Date.now() };
    await this.ctx.storage.put(kind, message);
    await this.ctx.storage.setAlarm(Date.now() + DAYS * 86400_000);
    this.send(READER[kind], frame(kind, message));
  }

  async fetch(request) {
    const who = new URL(request.url).pathname.endsWith("/phone") ? "phone" : "mac";
    // A phone that comes back on another network replaces its old connection.
    if (who === "phone") for (const old of this.ctx.getWebSockets("phone")) close(old);
    const [client, server] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(server, [who]);
    const kind = who === "phone" ? "message" : "report";
    const last = await this.ctx.storage.get(kind);
    if (last) server.send(frame(kind, last));
    if (who === "phone") this.send("mac", presence(true));
    else server.send(presence(this.phones().length > 0));
    return new Response(null, { status: 101, webSocket: client });
  }

  webSocketMessage() {}

  webSocketClose(ws) {
    close(ws);
    if (this.ctx.getTags(ws).includes("phone")) this.send("mac", presence(this.phones(ws).length > 0));
  }

  webSocketError(ws) {
    this.webSocketClose(ws);
  }

  async alarm() {
    await this.ctx.storage.deleteAll();
  }

  phones(except) {
    return this.ctx.getWebSockets("phone").filter((ws) => ws !== except && ws.readyState === WebSocket.OPEN);
  }

  send(who, text) {
    for (const ws of this.ctx.getWebSockets(who)) {
      try {
        ws.send(text);
      } catch {
        // It just closed; it gets the last message when it comes back.
      }
    }
  }
}

/** The age is by the relay's clock, so a changed clock on the phone doesn't matter. */
const frame = (kind, m) => JSON.stringify({ kind, age: Math.max(0, Date.now() - m.at), body: m.body });
const presence = (on) => JSON.stringify({ kind: "phone", on });

function close(ws) {
  try {
    ws.close(1000);
  } catch {
    // Already closed.
  }
}
