// Poster badges for the Forbidden Video apps, many titles per request.
// POST /api/badges  {items:[{id:"tt0111161", type:"movie"|"series"}]}  (Bearer token)
//   -> {badges:{"tt0111161":{cert:"R", rating:8.7, genre:"Drama", tag:"#3 Today"|"In Cinema"|"New Movie"|"New Show"|null}}}
//   A title missing from the answer couldn't be looked up yet (try again later).
// Each title is looked up on TMDB once and kept in D1 `poster_badges` for every account (14 days).
// Today's trending titles and what's in US cinemas are kept in D1 `badge_lists` (refreshed every 3 h).

const MAX_ITEMS = 60;
const MAX_LOOKUPS = 18;            // each lookup is up to 2 TMDB calls; Workers Free allows 50 outbound calls per request
const KEEP_MS = 14 * 86400000;
const LIST_KEEP_MS = 3 * 3600000;
const NEW_DAYS = 60;
const TRENDING_TOP = 20;

const GENRE_NAMES = {
  28: "Action", 12: "Adventure", 16: "Animation", 35: "Comedy", 80: "Crime", 99: "Documentary", 18: "Drama",
  10751: "Family", 14: "Fantasy", 36: "History", 27: "Horror", 10402: "Music", 9648: "Mystery", 10749: "Romance",
  878: "Sci-Fi", 10770: "TV Movie", 53: "Thriller", 10752: "War", 37: "Western",
  10759: "Action", 10762: "Kids", 10763: "News", 10764: "Reality", 10765: "Sci-Fi", 10766: "Soap", 10767: "Talk", 10768: "War",
};

export async function handleBadges(request, env, authUser) {
  const user = await authUser(request, env);
  if (!user) return json({ error: "Please sign in again." }, 401);
  let body = {};
  try { body = await request.json(); } catch {}
  const items = (Array.isArray(body.items) ? body.items : [])
    .map((i) => ({ id: String((i && i.id) || "").trim(), type: String((i && i.type) || "") }))
    .filter((i) => /^tt\d{3,10}$/.test(i.id) || /^tmdb:\d{1,10}$/.test(i.id))
    .slice(0, MAX_ITEMS);
  if (!items.length) return json({ badges: {} });
  await ensureTables(env);

  const known = {};
  const ids = [...new Set(items.map((i) => i.id))];
  const rows = await env.DB.prepare(
    `SELECT id, kind, tmdb_id, cert, rating, genre, released, updated_at FROM poster_badges WHERE id IN (${ids.map(() => "?").join(",")})`
  ).bind(...ids).all();
  for (const r of rows.results || []) if (Date.now() - r.updated_at < KEEP_MS) known[r.id] = r;

  let calls = 0;
  const lists = await badgeLists(env, () => calls++);

  if (env.TMDB_API_KEY) {
    const misses = [];
    const seen = new Set();
    for (const i of items) if (!known[i.id] && !seen.has(i.id)) { seen.add(i.id); misses.push(i); }
    const looked = await Promise.all(misses.slice(0, MAX_LOOKUPS).map(async (i) => [i.id, await lookup(env, i.id, i.type)]));
    const saves = [];
    for (const [id, info] of looked) {
      if (!info) continue; // TMDB didn't answer: leave it for next time
      known[id] = info;
      saves.push(env.DB.prepare(
        "INSERT INTO poster_badges (id, kind, tmdb_id, cert, rating, genre, released, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?) " +
        "ON CONFLICT(id) DO UPDATE SET kind = excluded.kind, tmdb_id = excluded.tmdb_id, cert = excluded.cert, rating = excluded.rating, " +
        "genre = excluded.genre, released = excluded.released, updated_at = excluded.updated_at"
      ).bind(id, info.kind, info.tmdb_id, info.cert, info.rating, info.genre, info.released, Date.now()));
    }
    if (saves.length) await env.DB.batch(saves);
  }

  const badges = {};
  for (const [id, b] of Object.entries(known)) {
    badges[id] = { cert: b.cert || "", rating: b.rating ?? null, genre: b.genre || "", year: (b.released || "").slice(0, 4), tag: tagFor(b, lists) };
  }
  return json({ badges });
}

function tagFor(b, lists) {
  if (!b.tmdb_id) return null;
  const key = `${b.kind}:${b.tmdb_id}`;
  const rank = lists.trending[key];
  if (rank && rank <= TRENDING_TOP) return `#${rank} Today`;
  if (b.kind === "movie" && lists.cinema[key]) return "In Cinema";
  if (b.released) {
    const age = (Date.now() - Date.parse(b.released)) / 86400000;
    if (age >= 0 && age <= NEW_DAYS) return b.kind === "movie" ? "New Movie" : "New Show";
  }
  return null;
}

/** Today's trending ranks and US now-playing movies, from D1 when fresh enough. */
async function badgeLists(env, countCall) {
  const out = { trending: {}, cinema: {} };
  let rows = [];
  try { rows = (await env.DB.prepare("SELECT key, data, updated_at FROM badge_lists").all()).results || []; } catch {}
  const have = Object.fromEntries(rows.map((r) => [r.key, r]));
  for (const key of ["trending", "cinema"]) {
    const row = have[key];
    if (row && Date.now() - row.updated_at < LIST_KEEP_MS) {
      try { out[key] = JSON.parse(row.data); continue; } catch {}
    }
    if (!env.TMDB_API_KEY) continue;
    const fresh = {};
    let ok = true;
    if (key === "trending") {
      let rank = 0;
      for (const page of [1, 2]) {
        countCall();
        const j = await tmdb(env, `/trending/all/day?page=${page}`);
        if (!j) { ok = false; break; }
        for (const t of j.results || []) {
          if (t.media_type !== "movie" && t.media_type !== "tv") continue;
          rank += 1;
          fresh[`${t.media_type === "tv" ? "tv" : "movie"}:${t.id}`] = rank;
        }
      }
    } else {
      for (const page of [1, 2]) {
        countCall();
        const j = await tmdb(env, `/movie/now_playing?region=US&page=${page}`);
        if (!j) { ok = false; break; }
        for (const t of j.results || []) fresh[`movie:${t.id}`] = 1;
      }
    }
    if (!ok) { if (row) { try { out[key] = JSON.parse(row.data); } catch {} } continue; }
    out[key] = fresh;
    try {
      await env.DB.prepare(
        "INSERT INTO badge_lists (key, data, updated_at) VALUES (?, ?, ?) ON CONFLICT(key) DO UPDATE SET data = excluded.data, updated_at = excluded.updated_at"
      ).bind(key, JSON.stringify(fresh), Date.now()).run();
    } catch {}
  }
  return out;
}

/** One title's badge facts, or null when TMDB couldn't be reached. */
async function lookup(env, id, type) {
  let isTv = type === "series" || type === "tv";
  let t;
  if (id.startsWith("tmdb:")) {
    t = await tmdb(env, `/${isTv ? "tv" : "movie"}/${id.slice(5)}`);
    if (!t) return null;
    t.genre_ids = (t.genres || []).map((g) => g.id);
  } else {
    const found = await tmdb(env, `/find/${id}?external_source=imdb_id`);
    if (!found) return null;
    const movie = (found.movie_results || [])[0];
    const tv = (found.tv_results || [])[0];
    if (movie && !isTv) t = movie;
    else if (tv) { t = tv; isTv = true; }
    else if (movie) { t = movie; isTv = false; }
    else return { kind: isTv ? "tv" : "movie", tmdb_id: 0, cert: "", rating: null, genre: "", released: "" };
  }
  const cert = await usCert(env, isTv, t.id);
  if (cert === null) return null;
  const votes = t.vote_count || 0;
  const rating = votes >= 20 && t.vote_average ? Math.round(t.vote_average * 10) / 10 : null;
  const genre = (t.genre_ids || []).map((g) => GENRE_NAMES[g]).find((g) => g) || "";
  return {
    kind: isTv ? "tv" : "movie",
    tmdb_id: t.id,
    cert,
    rating,
    genre,
    released: (isTv ? t.first_air_date : t.release_date) || "",
  };
}

/** US rating ("PG-13", "TV-Y7"…), "" when TMDB has none, null when TMDB couldn't be reached. */
async function usCert(env, isTv, tmdbId) {
  if (isTv) {
    const j = await tmdb(env, `/tv/${tmdbId}/content_ratings`);
    if (!j) return null;
    const us = (j.results || []).find((r) => r.iso_3166_1 === "US");
    return (us && us.rating) || "";
  }
  const j = await tmdb(env, `/movie/${tmdbId}/release_dates`);
  if (!j) return null;
  const us = (j.results || []).find((r) => r.iso_3166_1 === "US");
  return (us && (us.release_dates || []).map((d) => d.certification).find((c) => c)) || "";
}

/** TMDB GET with either kind of key (v3 api_key or v4 read token). */
async function tmdb(env, path) {
  const key = String(env.TMDB_API_KEY || "").trim();
  if (!key) return null;
  const v4 = key.startsWith("eyJ");
  const url = "https://api.themoviedb.org/3" + path + (v4 ? "" : (path.includes("?") ? "&" : "?") + "api_key=" + encodeURIComponent(key));
  try {
    const r = await fetch(url, { headers: v4 ? { Authorization: "Bearer " + key, Accept: "application/json" } : { Accept: "application/json" } });
    if (!r.ok) return null;
    return await r.json();
  } catch { return null; }
}

async function ensureTables(env) {
  await env.DB.batch([
    env.DB.prepare("CREATE TABLE IF NOT EXISTS poster_badges (id TEXT PRIMARY KEY, kind TEXT, tmdb_id INTEGER, cert TEXT, rating REAL, genre TEXT, released TEXT, updated_at INTEGER)"),
    env.DB.prepare("CREATE TABLE IF NOT EXISTS badge_lists (key TEXT PRIMARY KEY, data TEXT, updated_at INTEGER)"),
  ]);
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}
