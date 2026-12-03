// Forbidden Video — Watch Party server
// Rooms are joined with a 6-character code. Play / pause / seek from anyone is relayed to everyone else,
// and the host sends a heartbeat every 5 s so guests can correct drift.
//
//   npm install
//   PORT=8080 node server.js
//
// Put it behind a TLS reverse proxy (Caddy, nginx, Cloudflare Tunnel) for wss:// when used over the internet.

const http = require('http');
const { WebSocketServer } = require('ws');

const PORT = Number(process.env.PORT || 8080);
const CODE_CHARS = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'; // no 0/O/1/I to avoid typos on a TV remote
const ROOM_TTL_MS = 12 * 60 * 60 * 1000;
const MAX_MEMBERS = 20;

/** code -> { code, media, playing, pos, updatedAt, createdAt, hostId, members: Map<id, {ws, name}> } */
const rooms = new Map();
let nextId = 1;

function newCode() {
  for (;;) {
    let c = '';
    for (let i = 0; i < 6; i++) c += CODE_CHARS[Math.floor(Math.random() * CODE_CHARS.length)];
    if (!rooms.has(c)) return c;
  }
}

/** Where playback is right now, accounting for time passed since the last update. */
function currentPos(room) {
  return room.playing ? room.pos + (Date.now() - room.updatedAt) : room.pos;
}

function roomInfo(room) {
  return {
    code: room.code,
    media: room.media,
    playing: room.playing,
    pos: Math.max(0, Math.round(currentPos(room))),
    members: [...room.members.values()].map((m) => m.name),
  };
}

function send(ws, msg) {
  if (ws.readyState === ws.OPEN) ws.send(JSON.stringify(msg));
}

function broadcast(room, msg, exceptId) {
  for (const [id, m] of room.members) if (id !== exceptId) send(m.ws, msg);
}

function sendMembers(room) {
  const members = [...room.members.values()].map((m) => m.name);
  for (const [id, m] of room.members) send(m.ws, { t: 'members', members, youAreHost: id === room.hostId });
}

function leave(client) {
  const room = client.room && rooms.get(client.room);
  client.room = null;
  if (!room) return;
  room.members.delete(client.id);
  if (room.members.size === 0) {
    rooms.delete(room.code);
    return;
  }
  if (room.hostId === client.id) room.hostId = room.members.keys().next().value; // promote next member
  sendMembers(room);
}

function cleanName(name) {
  return String(name || 'Guest').replace(/[^\p{L}\p{N} _.-]/gu, '').slice(0, 24) || 'Guest';
}

function validMedia(m) {
  if (!m || typeof m !== 'object' || typeof m.metaId !== 'string' || typeof m.name !== 'string') return false;
  const direct = typeof m.url === 'string' && /^https?:\/\//.test(m.url);
  const torrent = m.torrent && typeof m.torrent.infoHash === 'string' && /^[a-zA-Z0-9]{32,40}$/.test(m.torrent.infoHash);
  return direct || !!torrent;
}

const server = http.createServer((req, res) => {
  if (req.url === '/health') {
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ ok: true, rooms: rooms.size }));
    return;
  }
  res.writeHead(200, { 'content-type': 'text/plain' });
  res.end('Forbidden Video watch party server is running.\n');
});

const wss = new WebSocketServer({ server, maxPayload: 64 * 1024 });

wss.on('connection', (ws) => {
  const client = { id: nextId++, ws, room: null, name: 'Guest' };
  ws.isAlive = true;
  ws.on('pong', () => { ws.isAlive = true; });

  ws.on('message', (raw) => {
    let msg;
    try { msg = JSON.parse(raw.toString()); } catch { return; }
    const room = client.room && rooms.get(client.room);

    switch (msg.t) {
      case 'create': {
        if (!validMedia(msg.media)) return send(ws, { t: 'error', message: 'Invalid media' });
        leave(client);
        client.name = cleanName(msg.name);
        const code = newCode();
        const r = {
          code, media: msg.media, playing: true, pos: 0, updatedAt: Date.now(), createdAt: Date.now(),
          hostId: client.id, members: new Map([[client.id, { ws, name: client.name }]]),
        };
        rooms.set(code, r);
        client.room = code;
        send(ws, { t: 'created', room: roomInfo(r) });
        console.log(`[${code}] created by ${client.name}: ${msg.media.name}`);
        break;
      }
      case 'join': {
        const code = String(msg.code || '').toUpperCase().trim();
        const r = rooms.get(code);
        if (!r) return send(ws, { t: 'error', message: `No watch party with code ${code}` });
        if (r.members.size >= MAX_MEMBERS) return send(ws, { t: 'error', message: 'This party is full' });
        leave(client);
        client.name = cleanName(msg.name);
        r.members.set(client.id, { ws, name: client.name });
        client.room = code;
        send(ws, { t: 'joined', room: roomInfo(r) });
        sendMembers(r);
        console.log(`[${code}] ${client.name} joined (${r.members.size} watching)`);
        break;
      }
      case 'sync': {
        if (!room || !['play', 'pause', 'seek'].includes(msg.action)) return;
        const pos = Math.max(0, Number(msg.pos) || 0);
        room.pos = pos;
        room.updatedAt = Date.now();
        if (msg.action === 'play') room.playing = true;
        if (msg.action === 'pause') room.playing = false;
        broadcast(room, { t: 'sync', action: msg.action, pos, from: client.name }, client.id);
        break;
      }
      case 'heartbeat': {
        if (!room || room.hostId !== client.id) return;
        room.pos = Math.max(0, Number(msg.pos) || 0);
        room.playing = !!msg.playing;
        room.updatedAt = Date.now();
        broadcast(room, { t: 'heartbeat', pos: room.pos, playing: room.playing }, client.id);
        break;
      }
      case 'leave':
        leave(client);
        break;
    }
  });

  ws.on('close', () => leave(client));
  ws.on('error', () => leave(client));
});

// Drop dead connections and expired rooms.
setInterval(() => {
  for (const ws of wss.clients) {
    if (!ws.isAlive) { ws.terminate(); continue; }
    ws.isAlive = false;
    ws.ping();
  }
  const now = Date.now();
  for (const [code, r] of rooms) {
    if (now - r.createdAt > ROOM_TTL_MS) {
      broadcast(r, { t: 'error', message: 'This watch party has expired' });
      rooms.delete(code);
    }
  }
}, 30_000).unref();

server.listen(PORT, () => console.log(`Watch party server listening on :${PORT}`));

module.exports = { server, rooms };
