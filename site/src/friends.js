// Friends and recommendations between Forbidden Video accounts (Bearer token on every call).
//   GET  /api/friends                         -> {me, friends:[{username}], incoming:[{username}], outgoing:[{username}]}
//   POST /api/friends/handle {name}           -> a non-main profile chooses its friends name (header X-FV-Profile: <profile id>)
//   Every call: header X-FV-Profile picks the profile; each adult profile has its own friends (main profile = the account).
//   POST /api/friends/request {username}      -> send a friend request (accepts theirs if they already asked you)
//   POST /api/friends/respond {username, accept:true|false}
//   POST /api/friends/remove  {username}      -> unfriend, or cancel/decline a request
//   POST /api/recommend {to:[username], id, type, name, poster?, note?}
//   GET  /api/recommendations                 -> {items:[{rid, from, id, type, name, poster, note, at}]} newest first
//   POST /api/recommendations/dismiss {rid}   -> hide one from your list
//   POST /api/recommendations/react {rid, reaction: 1|-1|0} -> thumbs up / thumbs down / clear on one you got
//   GET  /api/recommendations/sent            -> {items:[{rid, to, id, type, name, poster, note, at, reaction}]}
//        what you sent, with your friends' thumbs (reaction 1 = liked, -1 = disliked, 0 = not yet)
// Only accepted friends can recommend to each other. A pair is stored once, smaller user id first.

const MAX_FRIENDS = 200;
const MAX_PENDING_OUT = 50;
const KEEP_RECS = 60;          // newest kept per receiver
const REC_DAYS = 90;
const MAX_TO = 25;
const DAILY_SENDS = 200;

export async function handleFriends(request, env, url, authUser) {
  const account = await authUser(request, env);
  if (!account) return json({ error: "Please sign in again." }, 401);
  await ensureTables(env);
  const path = url.pathname;
  const body = request.method === "POST" ? await request.json().catch(() => ({})) : {};
  // Each adult profile has its own friends. Profile 1 (main) is the account itself (its username);
  // other profiles choose their own friends name (friend_handles, ids from 1,000,000,001 up).
  const profileId = Math.max(1, parseInt(request.headers.get("X-FV-Profile") || "1", 10) || 1);
  let me = { id: account.id, username: account.username };
  if (profileId > 1) {
    if (path === "/api/friends/handle" && request.method === "POST") return setHandle(env, account, profileId, body);
    const h = await env.DB.prepare("SELECT fid, handle FROM friend_handles WHERE user_id = ? AND profile_id = ?").bind(account.id, profileId).first();
    if (!h) {
      if (path === "/api/friends" && request.method === "GET") return json({ needsName: true, friends: [], incoming: [], outgoing: [] });
      if (request.method === "GET") return json({ items: [] });
      return json({ error: "Choose your friends name first.", needsName: true }, 409);
    }
    me = { id: h.fid, username: h.handle };
  } else if (path === "/api/friends/handle") {
    return json({ error: "The main profile uses the account's username." }, 400);
  }

  if (path === "/api/friends" && request.method === "GET") return json({ me: me.username, ...(await listFriends(env, me.id)) });
  if (path === "/api/friends/request" && request.method === "POST") return sendRequest(env, me, body);
  if (path === "/api/friends/respond" && request.method === "POST") return respond(env, me, body);
  if (path === "/api/friends/remove" && request.method === "POST") return removeFriend(env, me, body);
  if (path === "/api/friends/nickname" && request.method === "POST") return setNickname(env, me, body);
  if (path === "/api/recommend" && request.method === "POST") return recommend(env, me, body);
  if (path === "/api/recommendations" && request.method === "GET") return listRecs(env, me);
  if (path === "/api/recommendations/sent" && request.method === "GET") return listSent(env, me);
  if (path === "/api/recommendations/react" && request.method === "POST") {
    const rid = parseInt(body.rid, 10);
    const r = Number(body.reaction);
    const reaction = r > 0 ? 1 : r < 0 ? -1 : 0;
    if (rid > 0) {
      await env.DB.prepare("UPDATE recommendations SET reaction = ?, reacted_at = ? WHERE id = ? AND to_user = ?")
        .bind(reaction, Date.now(), rid, me.id).run();
    }
    return json({ ok: true, reaction });
  }
  if (path === "/api/recommendations/dismiss" && request.method === "POST") {
    const rid = parseInt(body.rid, 10);
    if (rid > 0) await env.DB.prepare("DELETE FROM recommendations WHERE id = ? AND to_user = ?").bind(rid, me.id).run();
    return json({ ok: true });
  }
  return json({ error: "Not found" }, 404);
}

async function ensureTables(env) {
  await env.DB.batch([
    env.DB.prepare("CREATE TABLE IF NOT EXISTS friends (user_a INTEGER, user_b INTEGER, status TEXT, requested_by INTEGER, created_at INTEGER, PRIMARY KEY (user_a, user_b))"),
    env.DB.prepare("CREATE INDEX IF NOT EXISTS friends_b ON friends (user_b)"),
    env.DB.prepare("CREATE TABLE IF NOT EXISTS recommendations (id INTEGER PRIMARY KEY AUTOINCREMENT, from_user INTEGER, to_user INTEGER, meta_id TEXT, type TEXT, name TEXT, poster TEXT, note TEXT, created_at INTEGER)"),
    env.DB.prepare("CREATE INDEX IF NOT EXISTS recs_to ON recommendations (to_user, created_at)"),
    env.DB.prepare("CREATE TABLE IF NOT EXISTS friend_nicknames (user_id INTEGER, friend_id INTEGER, nickname TEXT, PRIMARY KEY (user_id, friend_id))"),
    env.DB.prepare("CREATE TABLE IF NOT EXISTS friend_handles (fid INTEGER PRIMARY KEY, user_id INTEGER, profile_id INTEGER, handle TEXT UNIQUE, created_at INTEGER, UNIQUE (user_id, profile_id))"),
    env.DB.prepare("CREATE VIEW IF NOT EXISTS friend_names AS SELECT id, username FROM users UNION ALL SELECT fid AS id, handle AS username FROM friend_handles"),
  ]);
}

function cleanUsername(raw) {
  const u = String(raw || "").trim().replace(/^@/, "").toLowerCase();
  return /^[a-z0-9_.-]{3,32}$/.test(u) ? u : null;
}

function pair(a, b) { return a < b ? [a, b] : [b, a]; }

async function findUser(env, raw) {
  const username = cleanUsername(raw);
  if (!username) return null;
  return env.DB.prepare("SELECT id, username FROM friend_names WHERE username = ?").bind(username).first();
}

async function setHandle(env, account, profileId, body) {
  const handle = cleanUsername(body.name);
  if (!handle) return json({ error: "Use 3–32 letters, numbers, dots, dashes or underscores." }, 400);
  const mine = await env.DB.prepare("SELECT fid, handle FROM friend_handles WHERE user_id = ? AND profile_id = ?").bind(account.id, profileId).first();
  if (mine && mine.handle === handle) return json({ ok: true, me: handle });
  const taken = await env.DB.prepare("SELECT id FROM friend_names WHERE username = ?").bind(handle).first();
  if (taken) return json({ error: "That name is taken. Try another one." }, 409);
  if (mine) {
    await env.DB.prepare("UPDATE friend_handles SET handle = ? WHERE fid = ?").bind(handle, mine.fid).run();
  } else {
    await env.DB.prepare(
      "INSERT INTO friend_handles (fid, user_id, profile_id, handle, created_at) VALUES ((SELECT MAX(1000000000, COALESCE(MAX(fid), 0)) + 1 FROM friend_handles), ?, ?, ?, ?)"
    ).bind(account.id, profileId, handle, Date.now()).run();
  }
  return json({ ok: true, me: handle });
}

async function listFriends(env, myId) {
  const rows = await env.DB.prepare(
    "SELECT f.status, f.requested_by, u.username, n.nickname FROM friends f JOIN friend_names u ON u.id = CASE WHEN f.user_a = ?1 THEN f.user_b ELSE f.user_a END " +
    "LEFT JOIN friend_nicknames n ON n.user_id = ?1 AND n.friend_id = u.id " +
    "WHERE f.user_a = ?1 OR f.user_b = ?1 ORDER BY lower(COALESCE(n.nickname, u.username))"
  ).bind(myId).all();
  const out = { friends: [], incoming: [], outgoing: [] };
  for (const r of rows.results || []) {
    if (r.status === "accepted") out.friends.push(r.nickname ? { username: r.username, nickname: r.nickname } : { username: r.username });
    else if (r.requested_by === myId) out.outgoing.push({ username: r.username });
    else out.incoming.push({ username: r.username });
  }
  return out;
}

async function sendRequest(env, me, body) {
  const other = await findUser(env, body.username);
  if (!other) return json({ error: "No account with that username." }, 404);
  if (other.id === me.id) return json({ error: "That's your own username." }, 400);
  const [a, b] = pair(me.id, other.id);
  const row = await env.DB.prepare("SELECT status, requested_by FROM friends WHERE user_a = ? AND user_b = ?").bind(a, b).first();
  if (row && row.status === "accepted") return json({ ok: true, status: "friends", ...(await listFriends(env, me.id)) });
  if (row && row.requested_by !== me.id) {
    // They already asked you: this accepts.
    await env.DB.prepare("UPDATE friends SET status = 'accepted' WHERE user_a = ? AND user_b = ?").bind(a, b).run();
    return json({ ok: true, status: "friends", ...(await listFriends(env, me.id)) });
  }
  if (!row) {
    const counts = await env.DB.prepare(
      "SELECT SUM(CASE WHEN status = 'accepted' THEN 1 ELSE 0 END) AS f, SUM(CASE WHEN status = 'pending' AND requested_by = ?1 THEN 1 ELSE 0 END) AS p " +
      "FROM friends WHERE user_a = ?1 OR user_b = ?1"
    ).bind(me.id).first();
    if ((counts?.f || 0) >= MAX_FRIENDS) return json({ error: "You've reached the friends limit." }, 400);
    if ((counts?.p || 0) >= MAX_PENDING_OUT) return json({ error: "Too many requests waiting for an answer." }, 400);
    await env.DB.prepare("INSERT INTO friends (user_a, user_b, status, requested_by, created_at) VALUES (?, ?, 'pending', ?, ?)")
      .bind(a, b, me.id, Date.now()).run();
  }
  return json({ ok: true, status: "requested", ...(await listFriends(env, me.id)) });
}

async function respond(env, me, body) {
  const other = await findUser(env, body.username);
  if (!other) return json({ error: "No account with that username." }, 404);
  const [a, b] = pair(me.id, other.id);
  if (body.accept === true) {
    await env.DB.prepare("UPDATE friends SET status = 'accepted' WHERE user_a = ? AND user_b = ? AND status = 'pending' AND requested_by = ?")
      .bind(a, b, other.id).run();
  } else {
    await env.DB.prepare("DELETE FROM friends WHERE user_a = ? AND user_b = ? AND status = 'pending' AND requested_by = ?")
      .bind(a, b, other.id).run();
  }
  return json({ ok: true, ...(await listFriends(env, me.id)) });
}

// The name you see for a friend (only you see it). Empty nickname = back to their username.
async function setNickname(env, me, body) {
  const other = await findUser(env, body.username);
  if (!other) return json({ error: "No account with that username." }, 404);
  const nickname = String(body.nickname || "").replace(/\s+/g, " ").trim().slice(0, 40);
  if (nickname) {
    await env.DB.prepare("INSERT INTO friend_nicknames (user_id, friend_id, nickname) VALUES (?, ?, ?) ON CONFLICT (user_id, friend_id) DO UPDATE SET nickname = excluded.nickname")
      .bind(me.id, other.id, nickname).run();
  } else {
    await env.DB.prepare("DELETE FROM friend_nicknames WHERE user_id = ? AND friend_id = ?").bind(me.id, other.id).run();
  }
  return json({ ok: true, ...(await listFriends(env, me.id)) });
}

async function removeFriend(env, me, body) {
  const other = await findUser(env, body.username);
  if (other) {
    const [a, b] = pair(me.id, other.id);
    await env.DB.batch([
      env.DB.prepare("DELETE FROM friends WHERE user_a = ? AND user_b = ?").bind(a, b),
      env.DB.prepare("DELETE FROM recommendations WHERE (from_user = ?1 AND to_user = ?2) OR (from_user = ?2 AND to_user = ?1)").bind(me.id, other.id),
      env.DB.prepare("DELETE FROM friend_nicknames WHERE (user_id = ?1 AND friend_id = ?2) OR (user_id = ?2 AND friend_id = ?1)").bind(me.id, other.id),
    ]);
  }
  return json({ ok: true, ...(await listFriends(env, me.id)) });
}

async function recommend(env, me, body) {
  const id = String(body.id || "").trim();
  const type = body.type === "series" ? "series" : body.type === "movie" ? "movie" : null;
  const name = String(body.name || "").trim().slice(0, 200);
  if (!id || id.length > 120 || !type || !name) return json({ error: "Missing title." }, 400);
  const poster = /^https:\/\/[^\s]{1,800}$/.test(String(body.poster || "")) ? String(body.poster) : null;
  const note = String(body.note || "").replace(/\s+/g, " ").trim().slice(0, 140) || null;
  const names = [...new Set((Array.isArray(body.to) ? body.to : []).map(cleanUsername).filter(Boolean))].slice(0, MAX_TO);
  if (!names.length) return json({ error: "Pick at least one friend." }, 400);

  const sentToday = await env.DB.prepare("SELECT COUNT(*) AS n FROM recommendations WHERE from_user = ? AND created_at > ?")
    .bind(me.id, Date.now() - 86400000).first();
  if ((sentToday?.n || 0) + names.length > DAILY_SENDS) return json({ error: "That's a lot of recommendations today. Try again tomorrow." }, 429);

  const users = await env.DB.prepare(`SELECT id, username FROM friend_names WHERE username IN (${names.map(() => "?").join(",")})`).bind(...names).all();
  const sent = [];
  const now = Date.now();
  const stmts = [];
  for (const u of users.results || []) {
    if (u.id === me.id) continue;
    const [a, b] = pair(me.id, u.id);
    const f = await env.DB.prepare("SELECT status FROM friends WHERE user_a = ? AND user_b = ?").bind(a, b).first();
    if (!f || f.status !== "accepted") continue;
    // The same title from the same friend replaces the older one.
    stmts.push(env.DB.prepare("DELETE FROM recommendations WHERE from_user = ? AND to_user = ? AND meta_id = ?").bind(me.id, u.id, id));
    stmts.push(env.DB.prepare("INSERT INTO recommendations (from_user, to_user, meta_id, type, name, poster, note, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
      .bind(me.id, u.id, id, type, name, poster, note, now));
    stmts.push(env.DB.prepare(
      "DELETE FROM recommendations WHERE to_user = ?1 AND id NOT IN (SELECT id FROM recommendations WHERE to_user = ?1 ORDER BY created_at DESC LIMIT ?2)"
    ).bind(u.id, KEEP_RECS));
    sent.push(u.username);
  }
  if (stmts.length) await env.DB.batch(stmts);
  if (!sent.length) return json({ error: "Those people aren't on your friends list." }, 400);
  return json({ ok: true, sent });
}

async function listRecs(env, me) {
  const rows = await env.DB.prepare(
    "SELECT r.id AS rid, u.username AS from_user, r.meta_id, r.type, r.name, r.poster, r.note, r.created_at, r.reaction FROM recommendations r " +
    "JOIN friend_names u ON u.id = r.from_user " +
    "JOIN friends f ON f.user_a = MIN(r.from_user, r.to_user) AND f.user_b = MAX(r.from_user, r.to_user) AND f.status = 'accepted' " +
    "WHERE r.to_user = ? AND r.created_at > ? ORDER BY r.created_at DESC LIMIT ?"
  ).bind(me.id, Date.now() - REC_DAYS * 86400000, KEEP_RECS).all();
  return json({
    items: (rows.results || []).map((r) => ({
      rid: r.rid, from: r.from_user, id: r.meta_id, type: r.type, name: r.name,
      poster: r.poster || undefined, note: r.note || undefined, at: r.created_at, reaction: r.reaction || 0,
    })),
  });
}

async function listSent(env, me) {
  const rows = await env.DB.prepare(
    "SELECT r.id AS rid, u.username AS to_user, r.meta_id, r.type, r.name, r.poster, r.note, r.created_at, r.reaction FROM recommendations r " +
    "JOIN friend_names u ON u.id = r.to_user " +
    "JOIN friends f ON f.user_a = MIN(r.from_user, r.to_user) AND f.user_b = MAX(r.from_user, r.to_user) AND f.status = 'accepted' " +
    "WHERE r.from_user = ? AND r.created_at > ? ORDER BY r.created_at DESC LIMIT 300"
  ).bind(me.id, Date.now() - REC_DAYS * 86400000).all();
  return json({
    items: (rows.results || []).map((r) => ({
      rid: r.rid, to: r.to_user, id: r.meta_id, type: r.type, name: r.name,
      poster: r.poster || undefined, note: r.note || undefined, at: r.created_at, reaction: r.reaction || 0,
    })),
  });
}

/**
 * The "Recommended by Friends" Home row: catalog fv-friends-movie (movies and shows together, each
 * with its own type), for the account whose token comes with the request. No token: empty.
 */
export async function friendsCatalog(request, env, authUser) {
  const empty = () => json({ metas: [] });
  const me = await authUser(request, env).catch(() => null);
  if (!me) return empty();
  await ensureTables(env);
  const res = await listRecs(env, me);
  const data = await res.json();
  const seen = new Set();
  const metas = [];
  for (const r of data.items || []) {
    if (seen.has(r.id)) continue;   // the same title from two friends: newest only
    seen.add(r.id);
    metas.push({
      id: r.id,
      type: r.type,
      name: r.name,
      poster: r.poster,
      releaseInfo: `From ${r.from}`,
      description: r.note ? `${r.from}: “${r.note}”` : `Recommended by ${r.from}`,
    });
  }
  return json({ metas });
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}
