// Age ratings for the TV app's kids profiles, many titles per request.
// POST /api/ratings  {items:[{id:"tt0111161", type:"movie"|"series"}]}  (Bearer token)
//   -> {ratings:{"tt0111161":"R", "tt123":""}}   ("" = no US rating exists; missing = try again later)
// Ratings are kept in the D1 table `ratings` (shared by every account) for 30 days, so after the
// first lookup a whole row comes back in one database query.

const MAX_ITEMS = 60;
const MAX_LOOKUPS = 18; // each lookup is 2 TMDB calls; Workers Free allows 50 outbound calls per request
const KEEP_MS = 30 * 86400000;

export async function handleRatings(request, env, authUser) {
  const user = await authUser(request, env);
  if (!user) return json({ error: "Please sign in again." }, 401);
  let body = {};
  try { body = await request.json(); } catch {}
  const items = (Array.isArray(body.items) ? body.items : [])
    .map((i) => ({ id: String((i && i.id) || "").trim(), type: String((i && i.type) || "") }))
    .filter((i) => /^tt\d{3,10}$/.test(i.id) || /^tmdb:\d{1,10}$/.test(i.id))
    .slice(0, MAX_ITEMS);
  if (!items.length) return json({ ratings: {} });

  const ratings = {};
  const ids = [...new Set(items.map((i) => i.id))];
  const placeholders = ids.map(() => "?").join(",");
  const rows = await env.DB.prepare(`SELECT id, rating, updated_at FROM ratings WHERE id IN (${placeholders})`)
    .bind(...ids).all();
  for (const r of rows.results || []) {
    if (Date.now() - r.updated_at < KEEP_MS) ratings[r.id] = r.rating;
  }

  if (env.TMDB_API_KEY) {
    const misses = items.filter((i) => !(i.id in ratings)).slice(0, MAX_LOOKUPS);
    const found = await Promise.all(misses.map(async (i) => [i.id, await tmdbRating(env.TMDB_API_KEY, i.id, i.type)]));
    const saves = [];
    for (const [id, rating] of found) {
      if (rating === null) continue; // TMDB didn't answer: leave it for next time
      ratings[id] = rating;
      saves.push(env.DB.prepare(
        "INSERT INTO ratings (id, rating, updated_at) VALUES (?, ?, ?) " +
        "ON CONFLICT(id) DO UPDATE SET rating = excluded.rating, updated_at = excluded.updated_at"
      ).bind(id, rating, Date.now()));
    }
    if (saves.length) await env.DB.batch(saves);
  }
  return json({ ratings });
}

async function getJson(url) {
  const r = await fetch(url, { headers: { Accept: "application/json" } });
  if (!r.ok) return null;
  return r.json();
}

/** US rating ("PG-13", "TV-Y7"…), "" when TMDB has none, null when TMDB couldn't be reached. */
async function tmdbRating(key, id, type) {
  const base = "https://api.themoviedb.org/3";
  let isTv = type === "series" || type === "tv";
  let tmdbId;
  if (id.startsWith("tmdb:")) {
    tmdbId = id.slice(5);
  } else {
    const found = await getJson(`${base}/find/${id}?api_key=${key}&external_source=imdb_id`);
    if (!found) return null;
    const movie = (found.movie_results || [])[0];
    const tv = (found.tv_results || [])[0];
    if (movie && !isTv) tmdbId = movie.id;
    else if (tv) { tmdbId = tv.id; isTv = true; }
    else if (movie) { tmdbId = movie.id; isTv = false; }
    else return "";
  }
  if (isTv) {
    const j = await getJson(`${base}/tv/${tmdbId}/content_ratings?api_key=${key}`);
    if (!j) return null;
    const us = (j.results || []).find((r) => r.iso_3166_1 === "US");
    return (us && us.rating) || "";
  }
  const j = await getJson(`${base}/movie/${tmdbId}/release_dates?api_key=${key}`);
  if (!j) return null;
  const us = (j.results || []).find((r) => r.iso_3166_1 === "US");
  const cert = us && (us.release_dates || []).map((d) => d.certification).find((c) => c);
  return cert || "";
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}
