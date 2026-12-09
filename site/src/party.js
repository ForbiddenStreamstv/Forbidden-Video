// Forbidden Video watch parties.
// Each party is one Durable Object ("PartyRoom"), named by its 6-letter code. Anyone signed in to a
// Forbidden Video account can create or join a party by code, from any account or profile.
//
//   POST /api/party/create        {device_id, display_name, avatar_url, avatar_color, media, playback}
//   POST /api/party/join          {code, device_id, display_name, avatar_url, avatar_color}
//   POST /api/party/preview       {code}
//   POST /api/party/heartbeat     {party_id, device_id}
//   POST /api/party/update        {party_id, device_id, media?, playback?}
//   POST /api/party/leave         {party_id, device_id}
//   POST /api/party/end           {party_id, device_id}
//   POST /api/party/set_host_only {party_id, device_id, host_only}
//   POST /api/party/remove_member {party_id, device_id, member_id}
//   POST /api/party/send_message  {party_id, device_id, body, client_id} -> {message}
//   POST /api/party/list_messages {party_id, device_id, after?}          -> {messages}
//   GET  /api/party/clock         -> server time in ms
//   GET  /api/party/ws?party=CODE&member=ID  (WebSocket; Bearer token or ?token=)
// All party calls answer with a snapshot: {party, members, member_id, server_time_ms} or {error}.
// Live messages over the WebSocket:
//   client -> {t:"broadcast", event, payload} | {t:"track", state}
//   server -> {t:"broadcast", event, payload} | {t:"presence", joins:{id:state}, leaves:{id:state}}

const CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const CODE_LENGTH = 6;
const MAX_MEMBERS = 8;
const MEMBER_TIMEOUT_MS = 6 * 60 * 1000; // heartbeats come every 2 minutes
const PARTY_IDLE_MS = 30 * 60 * 1000;
const CHAT_KEEP = 200;
const CHAT_PAGE = 100;
const CHAT_MAX_LENGTH = 500;
const EVENTS = new Set(["state", "state_request", "status", "control", "member_joined", "member_left", "ended", "media", "stream"]);

export async function handleParty(request, env, url, authUser) {
  const action = url.pathname.slice("/api/party/".length);
  if (action === "clock") return json({ now: Date.now() });
  if (action === "enabled") return json({ enabled: true });
  if (!env.PARTY) return json({ error: "unavailable" });

  if (action === "ws") {
    const token = bearer(request) || url.searchParams.get("token") || "";
    const user = await authUser(withToken(request, token), env);
    if (!user) return new Response("Please sign in again.", { status: 401 });
    const code = normalizeCode(url.searchParams.get("party") || "");
    if (code.length !== CODE_LENGTH) return new Response("Not found", { status: 404 });
    return room(env, code).fetch(new Request(`https://party/ws?member=${encodeURIComponent(url.searchParams.get("member") || "")}`, request));
  }

  if (request.method !== "POST") return json({ error: "not_found" }, 404);
  const user = await authUser(request, env);
  if (!user) return json({ error: "sign_in_required" }, 401);
  let body = {};
  try { body = await request.json(); } catch {}

  if (action === "create") {
    for (let attempt = 0; attempt < 6; attempt++) {
      const code = randomCode();
      const res = await callRoom(env, code, "create", { ...body, code, user_id: user.id });
      if (res.error !== "code_taken") return json(res);
    }
    return json({ error: "unavailable" });
  }
  const code = normalizeCode(String(body.code || body.party_id || ""));
  if (code.length !== CODE_LENGTH) return json({ error: "party_not_found" });
  const known = ["join", "preview", "heartbeat", "update", "leave", "end", "set_host_only", "remove_member", "send_message", "list_messages"];
  if (!known.includes(action)) return json({ error: "not_found" }, 404);
  return json(await callRoom(env, code, action, { ...body, code, user_id: user.id }));
}

function room(env, code) {
  return env.PARTY.get(env.PARTY.idFromName(code));
}

async function callRoom(env, code, action, body) {
  const r = await room(env, code).fetch(new Request(`https://party/${action}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  }));
  return r.json();
}

export class PartyRoom {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
  }

  async load() {
    return (await this.ctx.storage.get("party")) || null;
  }

  async save(party) {
    party.touched_at = Date.now();
    await this.ctx.storage.put("party", party);
    const alarm = await this.ctx.storage.getAlarm();
    if (!alarm) await this.ctx.storage.setAlarm(Date.now() + PARTY_IDLE_MS);
  }

  snapshot(party, memberId) {
    const members = Object.values(party.members).map((m) => ({
      id: m.id, display_name: m.display_name, avatar_url: m.avatar_url || null, avatar_color: m.avatar_color || null,
    }));
    return {
      party: {
        id: party.code, code: party.code, host_member_id: party.host_member_id, host_only: !!party.host_only,
        media: party.media, playback: party.playback || null, max_members: MAX_MEMBERS,
      },
      members,
      member_id: memberId || null,
      server_time_ms: Date.now(),
    };
  }

  dropStaleMembers(party) {
    const now = Date.now();
    let changed = false;
    for (const [id, m] of Object.entries(party.members)) {
      if (now - m.last_seen > MEMBER_TIMEOUT_MS && !this.memberHasSocket(id)) {
        delete party.members[id];
        changed = true;
      }
    }
    if (changed && !party.members[party.host_member_id]) {
      const next = Object.values(party.members).sort((a, b) => a.joined_at - b.joined_at)[0];
      party.host_member_id = next ? next.id : null;
    }
    return changed;
  }

  memberHasSocket(memberId) {
    return this.ctx.getWebSockets(memberId).length > 0;
  }

  memberFor(party, deviceId) {
    return Object.values(party.members).find((m) => m.device_id === deviceId) || null;
  }

  async fetch(request) {
    const url = new URL(request.url);
    const action = url.pathname.slice(1);

    if (action === "ws") {
      if (request.headers.get("Upgrade") !== "websocket") return new Response("Expected WebSocket", { status: 426 });
      const party = await this.load();
      const memberId = url.searchParams.get("member") || "";
      if (!party || party.ended || !party.members[memberId]) return new Response("Not a member", { status: 403 });
      const pair = new WebSocketPair();
      const [client, server] = Object.values(pair);
      this.ctx.acceptWebSocket(server, [memberId]);
      server.serializeAttachment({ memberId, state: null });
      // Tell the newcomer who is already here.
      const joins = {};
      for (const ws of this.ctx.getWebSockets()) {
        const a = ws.deserializeAttachment();
        if (a && a.state && a.memberId !== memberId) joins[a.memberId] = a.state;
      }
      server.send(JSON.stringify({ t: "presence", joins, leaves: {} }));
      return new Response(null, { status: 101, webSocket: client });
    }

    let body = {};
    try { body = await request.json(); } catch {}
    const deviceId = String(body.device_id || "").slice(0, 120);
    let party = await this.load();

    if (action === "create") {
      if (party && !party.ended && Date.now() - (party.touched_at || 0) < PARTY_IDLE_MS) return json({ error: "code_taken" });
      if (!deviceId || !body.media) return json({ error: "unavailable" });
      const memberId = crypto.randomUUID();
      party = {
        code: body.code,
        host_member_id: memberId,
        host_only: false,
        media: body.media,
        playback: body.playback || null,
        ended: false,
        members: {
          [memberId]: newMember(memberId, deviceId, body),
        },
      };
      await this.save(party);
      return json(this.snapshot(party, memberId));
    }

    if (!party || (party.ended && action !== "preview")) {
      return json({ error: party && party.ended ? "party_ended" : "party_not_found" });
    }
    this.dropStaleMembers(party);

    if (action === "preview") {
      if (party.ended) return json({ error: "party_ended" });
      const host = party.members[party.host_member_id];
      return json({
        media: party.media,
        host: host ? { id: host.id, display_name: host.display_name, avatar_url: host.avatar_url || null, avatar_color: host.avatar_color || null } : null,
        members: Object.keys(party.members).length,
        max_members: MAX_MEMBERS,
      });
    }

    if (action === "join") {
      if (!deviceId) return json({ error: "unavailable" });
      let member = this.memberFor(party, deviceId);
      if (!member) {
        if ((party.removed || []).includes(deviceId)) return json({ error: "removed" });
        if (Object.keys(party.members).length >= MAX_MEMBERS) return json({ error: "party_full" });
        const memberId = crypto.randomUUID();
        member = newMember(memberId, deviceId, body);
        party.members[memberId] = member;
        if (!party.host_member_id) party.host_member_id = memberId;
        this.broadcast("member_joined", { member_id: memberId, display_name: member.display_name }, null);
      } else {
        member.display_name = cleanName(body.display_name) || member.display_name;
        member.last_seen = Date.now();
      }
      await this.save(party);
      return json(this.snapshot(party, member.id));
    }

    const member = this.memberFor(party, deviceId);
    if (!member) return json({ error: "not_member" });
    member.last_seen = Date.now();
    const isHost = member.id === party.host_member_id;

    if (action === "heartbeat") {
      await this.save(party);
      return json(this.snapshot(party, member.id));
    }
    if (action === "update") {
      if (party.host_only && !isHost) return json(this.snapshot(party, member.id));
      if (body.media) party.media = body.media;
      if (body.playback) {
        const cur = party.playback;
        if (!cur || (body.playback.seq || 0) >= (cur.seq || 0)) party.playback = body.playback;
      }
      await this.save(party);
      return json(this.snapshot(party, member.id));
    }
    if (action === "leave") {
      delete party.members[member.id];
      for (const ws of this.ctx.getWebSockets(member.id)) try { ws.close(1000, "left"); } catch {}
      if (party.host_member_id === member.id) {
        const next = Object.values(party.members).sort((a, b) => a.joined_at - b.joined_at)[0];
        party.host_member_id = next ? next.id : null;
      }
      this.broadcast("member_left", { member_id: member.id, display_name: member.display_name }, null);
      if (!Object.keys(party.members).length) party.ended = true;
      await this.save(party);
      return json({ ok: true, ...this.snapshot(party, null) });
    }
    if (action === "end") {
      if (!isHost) return json(this.snapshot(party, member.id));
      party.ended = true;
      this.broadcast("ended", { member_id: member.id }, null);
      await this.save(party);
      for (const ws of this.ctx.getWebSockets()) try { ws.close(1000, "ended"); } catch {}
      return json({ ok: true, ...this.snapshot(party, member.id) });
    }
    if (action === "set_host_only") {
      if (!isHost) return json(this.snapshot(party, member.id));
      party.host_only = !!body.host_only;
      this.broadcast("control", { host_only: party.host_only, member_id: member.id }, null);
      await this.save(party);
      return json(this.snapshot(party, member.id));
    }
    if (action === "remove_member") {
      const target = String(body.member_id || "");
      if (!isHost || !party.members[target] || target === member.id) return json(this.snapshot(party, member.id));
      party.removed = [...(party.removed || []), party.members[target].device_id].slice(-50);
      const gone = party.members[target];
      delete party.members[target];
      for (const ws of this.ctx.getWebSockets(target)) {
        try { ws.send(JSON.stringify({ t: "broadcast", event: "member_left", payload: { member_id: target, removed: true } })); ws.close(1000, "removed"); } catch {}
      }
      this.broadcast("member_left", { member_id: target, display_name: gone.display_name, removed: true }, null);
      await this.save(party);
      return json(this.snapshot(party, member.id));
    }
    if (action === "send_message") {
      const text = String(body.body || "").trim().slice(0, CHAT_MAX_LENGTH);
      if (!text) return json({ error: "empty" });
      const clientId = String(body.client_id || "").slice(0, 64) || null;
      const messages = party.messages || [];
      const again = clientId && messages.find((m) => m.member_id === member.id && m.client_id === clientId);
      if (again) return json({ message: { ...again, mine: true } });
      const recent = messages.filter((m) => m.member_id === member.id && Date.now() - m.sent_at < 10_000);
      if (recent.length >= 8) return json({ error: "rate_limited" });
      const message = {
        id: (party.next_message_id || 1),
        member_id: member.id,
        name: member.display_name,
        avatar_url: member.avatar_url || null,
        avatar_color: member.avatar_color || null,
        body: text,
        client_id: clientId,
        sent_at: Date.now(),
      };
      party.next_message_id = message.id + 1;
      party.messages = [...messages, message].slice(-CHAT_KEEP);
      await this.save(party);
      this.broadcastExcept("chat", { ...message, mine: false }, member.id);
      return json({ message: { ...message, mine: true } });
    }
    if (action === "list_messages") {
      const after = Number(body.after) || 0;
      const list = (party.messages || []).filter((m) => m.id > after).slice(-CHAT_PAGE);
      await this.save(party);
      return json({ messages: list.map((m) => ({ ...m, mine: m.member_id === member.id })) });
    }
    return json({ error: "not_found" });
  }

  /** To everyone except the given member's own connections (their phone/TV already has it). */
  broadcastExcept(event, payload, memberId) {
    const msg = JSON.stringify({ t: "broadcast", event, payload });
    const own = new Set(this.ctx.getWebSockets(memberId));
    for (const ws of this.ctx.getWebSockets()) {
      if (own.has(ws)) continue;
      try { ws.send(msg); } catch {}
    }
  }

  broadcast(event, payload, fromSocket) {
    const msg = JSON.stringify({ t: "broadcast", event, payload });
    for (const ws of this.ctx.getWebSockets()) {
      if (ws === fromSocket) continue;
      try { ws.send(msg); } catch {}
    }
  }

  sendPresence(joins, leaves, fromSocket) {
    const msg = JSON.stringify({ t: "presence", joins, leaves });
    for (const ws of this.ctx.getWebSockets()) {
      if (ws === fromSocket) continue;
      try { ws.send(msg); } catch {}
    }
  }

  async webSocketMessage(ws, raw) {
    if (typeof raw !== "string" || raw.length > 64 * 1024) return;
    let msg;
    try { msg = JSON.parse(raw); } catch { return; }
    const a = ws.deserializeAttachment() || {};
    if (msg.t === "broadcast" && EVENTS.has(msg.event) && msg.payload && typeof msg.payload === "object") {
      this.broadcast(msg.event, msg.payload, ws);
    } else if (msg.t === "track" && msg.state && typeof msg.state === "object") {
      ws.serializeAttachment({ memberId: a.memberId, state: msg.state });
      this.sendPresence({ [a.memberId]: msg.state }, {}, ws);
    } else if (msg.t === "ping") {
      try { ws.send(JSON.stringify({ t: "pong" })); } catch {}
    }
  }

  async webSocketClose(ws) {
    const a = ws.deserializeAttachment() || {};
    if (!a.memberId) return;
    const stillHere = this.ctx.getWebSockets(a.memberId).some((other) => other !== ws);
    if (!stillHere) this.sendPresence({}, { [a.memberId]: a.state || {} }, ws);
  }

  async webSocketError(ws) {
    await this.webSocketClose(ws);
  }

  async alarm() {
    const party = await this.load();
    if (!party) return;
    const idle = Date.now() - (party.touched_at || 0) > PARTY_IDLE_MS;
    if ((party.ended || idle) && this.ctx.getWebSockets().length === 0) {
      await this.ctx.storage.deleteAll();
      return;
    }
    await this.ctx.storage.setAlarm(Date.now() + PARTY_IDLE_MS);
  }
}

function newMember(id, deviceId, body) {
  return {
    id,
    device_id: deviceId,
    display_name: cleanName(body.display_name) || "Guest",
    avatar_url: cleanAvatar(body.avatar_url),
    avatar_color: /^#[0-9A-Fa-f]{6}$/.test(body.avatar_color || "") ? body.avatar_color : null,
    joined_at: Date.now(),
    last_seen: Date.now(),
  };
}

function cleanName(name) {
  return String(name || "").trim().slice(0, 40);
}

function cleanAvatar(url) {
  const u = String(url || "");
  if (u.length > 512) return null;
  return /^(https:\/\/|file:\/\/\/android_asset\/avatars\/)/.test(u) ? u : null;
}

function normalizeCode(input) {
  return String(input).toUpperCase().split("").filter((c) => CODE_ALPHABET.includes(c)).join("");
}

function randomCode() {
  const bytes = crypto.getRandomValues(new Uint8Array(CODE_LENGTH));
  return [...bytes].map((b) => CODE_ALPHABET[b % CODE_ALPHABET.length]).join("");
}

function bearer(request) {
  const h = request.headers.get("Authorization") || "";
  return h.startsWith("Bearer ") ? h.slice(7).trim() : "";
}

function withToken(request, token) {
  const headers = new Headers(request.headers);
  headers.set("Authorization", "Bearer " + token);
  return new Request(request.url, { method: "GET", headers });
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}

/** forbiddentv.com/party/CODE — what a friend sees when they open the invite link. */
export function partyInvitePage(rawCode) {
  const code = normalizeCode(rawCode).slice(0, CODE_LENGTH);
  const shown = code.length === CODE_LENGTH ? `${code.slice(0, 3)} ${code.slice(3)}` : "—";
  const html = `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Watch party ${shown} — Forbidden Video</title><link rel="icon" href="/icon.png">
<style>body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0a0d08;color:#eef3e8;font:16px/1.5 system-ui,sans-serif}
main{max-width:520px;padding:32px;text-align:center}img{width:300px;max-width:80%}.code{font-size:56px;font-weight:800;letter-spacing:.12em;color:#9be05a;margin:18px 0}
ol{text-align:left;color:#9aa890;padding-left:22px}b{color:#eef3e8}</style></head><body><main>
<img src="/logo.png" alt="Forbidden Video"><p style="color:#7bc13a;letter-spacing:.14em;font-weight:700;font-size:13px">YOU'RE INVITED TO A WATCH PARTY</p>
<div class="code">${shown}</div>
<ol><li>Open <b>Forbidden Video</b> on your TV or phone and sign in with your own account.</li>
<li>Open <b>Settings → Watch party</b> (or the watch party button in the player) and choose <b>Join</b>.</li>
<li>Enter the code <b>${shown}</b>. You'll play the same title in sync with everyone else.</li></ol>
<p style="color:#9aa890;font-size:14px">No app yet? Phone: <a style="color:#9be05a" href="/phone">forbiddentv.com/phone</a> · TV: <a style="color:#9be05a" href="/apk">forbiddentv.com/apk</a></p>
<p style="color:#5d6a55;font-size:13px">No account yet? Make one free at forbiddentv.com.</p></main></body></html>`;
  return new Response(html, { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
}
