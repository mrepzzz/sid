// SID relay: a mailbox for changes from a parent's computer to a child's phone,
// and the phone's status back. It only stores sealed messages it can't read:
// they're encrypted on the parent's computer and the child's phone with a key
// the relay never sees. Each mailbox is a 32-character name only that key gives.
//
//   PUT /v1/<box>/<rules|status>   store a sealed message (up to 64 KB)
//   GET /v1/<box>/<rules|status>   read it (404 if there is none)

const PATH = /^\/v1\/([0-9a-f]{32})\/(rules|status)$/;
const MAX = 64 * 1024;
const DAYS = 60;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/") return new Response("SID relay\n", { headers: { "content-type": "text/plain" } });
    const m = PATH.exec(url.pathname);
    if (!m) return new Response("Not found\n", { status: 404 });
    const key = `${m[1]}/${m[2]}`;

    if (request.method === "GET") {
      const value = await env.BOXES.get(key);
      if (value === null) return new Response("", { status: 404 });
      return new Response(value, { headers: { "content-type": "text/plain", "cache-control": "no-store" } });
    }
    if (request.method === "PUT") {
      const body = await request.text();
      if (body.length > MAX) return new Response("Too big\n", { status: 413 });
      if (!/^[A-Za-z0-9+/=]+$/.test(body)) return new Response("Not a sealed message\n", { status: 400 });
      await env.BOXES.put(key, body, { expirationTtl: DAYS * 86400 });
      return new Response("", { status: 204 });
    }
    return new Response("", { status: 405, headers: { allow: "GET, PUT" } });
  },
};
