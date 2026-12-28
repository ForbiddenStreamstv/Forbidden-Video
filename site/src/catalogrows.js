// Forbidden Video Home rows, managed by the owner at /owner/catalogs (behind the master login).
// The row list (built-in rows plus the owner's own) lives in the D1 table catalog_rows (one row, id 1):
//   { rows: [ { id: "fv-week-movie", type: "movie", on: true, name?: "…" },
//             { id: "fv-cabcdefg-series", type: "series", on: true, name: "Christmas", kind: "discover"|"trending"|"list", … } ] }
// /catalogs/layout.json tells the apps which website rows grown-up profiles see, in order; the
// manifest gains the owner's own rows; catalogs.js asks customSource() for their TMDB filters.

const BUILTINS = [
  ["fv-networks-movie", "movie", "Popular Networks - Movies and TV Shows"],
  ["fv-week-movie", "movie", "Top 20 Movies This Week"], ["fv-week-series", "series", "Top 20 Shows This Week"],
  ...[["netflix", "Netflix"], ["netflixkids", "Netflix Kids"], ["max", "HBO Max"], ["disney", "Disney+"], ["prime", "Prime Video"],
    ["hulu", "Hulu"], ["paramount", "Paramount+"], ["appletv", "Apple TV+"], ["peacock", "Peacock"]]
    .flatMap(([id, name]) => [[`fv-${id}-movie`, "movie", name], [`fv-${id}-series`, "series", name]]),
];
const BUILTIN_IDS = new Set(BUILTINS.map((b) => b[0]));

// Same genre names as catalogs.js -> TMDB ids per type.
const GENRES = {
  movie: { Action: "28", Adventure: "12", Animation: "16", Comedy: "35", Crime: "80", Documentary: "99", Drama: "18",
    Family: "10751", Fantasy: "14", History: "36", Horror: "27", Music: "10402", Mystery: "9648", Romance: "10749",
    "Sci-Fi": "878", Thriller: "53", War: "10752", Western: "37", Kids: "10751" },
  series: { Action: "10759", Adventure: "10759", Animation: "16", Comedy: "35", Crime: "80", Documentary: "99", Drama: "18",
    Family: "10751", Fantasy: "10765", Kids: "10762", Mystery: "9648", Reality: "10764", "Sci-Fi": "10765", War: "10768",
    Western: "37", Thriller: "80", Horror: "9648", Romance: "18", History: "10768", Music: "10402" },
};
const GENRE_NAMES = ["Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy",
  "History", "Horror", "Kids", "Music", "Mystery", "Reality", "Romance", "Sci-Fi", "Thriller", "War", "Western"];
const MOVIE_CERTS = ["G", "PG", "PG-13", "R"];

function defaultLayout() {
  return { rows: BUILTINS.map(([id, type]) => ({ id, type, on: true })) };
}

function daysFromNow(days) {
  return new Date(Date.now() + days * 86400000).toISOString().slice(0, 10);
}

function str(v, max) { return typeof v === "string" ? v.trim().slice(0, max) : ""; }
function intIn(v, lo, hi) { const n = parseInt(v, 10); return Number.isFinite(n) && n >= lo && n <= hi ? n : null; }

/** Only known fields, sane values. Unknown built-ins and broken rows are dropped. */
function cleanLayout(input) {
  const rows = [];
  const seen = new Set();
  for (const r of Array.isArray(input && input.rows) ? input.rows : []) {
    if (!r || typeof r !== "object") continue;
    const id = String(r.id || "");
    const type = r.type === "series" ? "series" : "movie";
    if (seen.has(id)) continue;
    if (BUILTIN_IDS.has(id)) {
      const b = BUILTINS.find((x) => x[0] === id);
      rows.push({ id, type: b[1], on: r.on !== false, ...(str(r.name, 40) ? { name: str(r.name, 40) } : {}) });
      seen.add(id);
      continue;
    }
    if (!new RegExp(`^fv-c[a-z]{7}-${type}$`).test(id)) continue;
    const kind = ["discover", "trending", "list"].includes(r.kind) ? r.kind : null;
    if (!kind) continue;
    const row = { id, type, on: r.on !== false, kind, name: str(r.name, 40) || "My row" };
    if (kind === "trending") row.preset = ["day", "week", "new", "top", "soon", "out"].includes(r.preset) ? r.preset : "week";
    if (kind === "discover") {
      row.providers = (Array.isArray(r.providers) ? r.providers : []).map((p) => intIn(p, 1, 99999)).filter(Boolean).slice(0, 12);
      row.genres = (Array.isArray(r.genres) ? r.genres : []).filter((g) => GENRE_NAMES.includes(g)).slice(0, 6);
      row.allGenres = r.allGenres === true;
      row.keywords = (Array.isArray(r.keywords) ? r.keywords : [])
        .map((k) => ({ id: intIn(k && k.id, 1, 99999999), name: str(k && k.name, 40) })).filter((k) => k.id).slice(0, 8);
      row.yearFrom = intIn(r.yearFrom, 1900, 2100);
      row.yearTo = intIn(r.yearTo, 1900, 2100);
      row.minScore = intIn(r.minScore, 1, 9);
      row.sort = ["popular", "top", "newest"].includes(r.sort) ? r.sort : "popular";
      row.maxCert = MOVIE_CERTS.includes(r.maxCert) ? r.maxCert : "";
      row.language = /^[a-z]{2}$/.test(r.language || "") ? r.language : "";
    }
    if (kind === "list") {
      row.items = (Array.isArray(r.items) ? r.items : [])
        .map((it) => ({ imdb: /^tt\d{3,10}$/.test(it && it.imdb) ? it.imdb : null, name: str(it && it.name, 120),
          poster: /^https:\/\/image\.tmdb\.org\/t\/p\/w\d+\/[\w.-]+$/.test(it && it.poster) ? it.poster : "", year: str(it && it.year, 4) }))
        .filter((it) => it.imdb && it.name).slice(0, 500);
    }
    rows.push(row);
    seen.add(id);
  }
  return { rows };
}

// ---------------- Holiday rows (automatic) ----------------
// During a holiday's whole month, Home gets "<Holiday> Movies" and "<Holiday> TV Shows" (TMDB keyword
// lists, popular first) right under Popular Networks. They go away by themselves 7 days after the
// holiday. Dates are New York time. Not saved in the owner's list, so nothing needs cleaning up.
const SEASONS = [
  { key: "valentines", name: "Valentine's Day", keywords: ["valentine's day"], day: (y) => [2, 14] },
  { key: "easter", name: "Easter", keywords: ["easter"], day: (y) => easterDay(y) },
  { key: "july", name: "4th of July", keywords: ["independence day (usa)", "fourth of july", "4th of july"], day: (y) => [7, 4] },
  { key: "halloween", name: "Halloween", keywords: ["halloween"], day: (y) => [10, 31] },
  { key: "thanksgiving", name: "Thanksgiving", keywords: ["thanksgiving"], day: (y) => [11, nthWeekday(y, 11, 4, 4)] },
  { key: "christmas", name: "Christmas", keywords: ["christmas"], day: (y) => [12, 25] },
];
function easterDay(y) { // anonymous Gregorian algorithm → [month, day]
  const a = y % 19, b = Math.floor(y / 100), c = y % 100, d = Math.floor(b / 4), e = b % 4;
  const f = Math.floor((b + 8) / 25), g = Math.floor((b - f + 1) / 3), h = (19 * a + b - d - g + 15) % 30;
  const i = Math.floor(c / 4), k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7, m = Math.floor((a + 11 * h + 22 * l) / 451);
  return [Math.floor((h + l - 7 * m + 114) / 31), ((h + l - 7 * m + 114) % 31) + 1];
}
function nthWeekday(y, month, weekday, n) { // e.g. 4th Thursday (weekday 4) of November
  const first = new Date(Date.UTC(y, month - 1, 1)).getUTCDay();
  return 1 + ((weekday - first + 7) % 7) + (n - 1) * 7;
}
function nyToday() {
  const p = new Intl.DateTimeFormat("en-US", { timeZone: "America/New_York", year: "numeric", month: "numeric", day: "numeric" }).formatToParts(new Date());
  const get = (t) => parseInt(p.find((x) => x.type === t).value, 10);
  return Date.UTC(get("year"), get("month") - 1, get("day"));
}
/** Holidays whose rows show today: from the 1st of the holiday's month to 7 days after it. */
export function activeSeasons(now = nyToday()) {
  const year = new Date(now).getUTCFullYear();
  const out = [];
  for (const s of SEASONS) {
    for (const y of [year - 1, year]) { // Christmas' week after spills into January
      const [m, d] = s.day(y);
      const start = Date.UTC(y, m - 1, 1);
      const end = Date.UTC(y, m - 1, d) + 7 * 86400000;
      if (now >= start && now <= end) { out.push(s); break; }
    }
  }
  return out;
}
function seasonRows() {
  return activeSeasons().flatMap((s) => ["movie", "series"].map((type) => ({
    id: `fv-hol${s.key}-${type}`, type, on: true, kind: "discover", seasonal: true,
    name: `${s.name} ${type === "movie" ? "Movies" : "TV Shows"}`, keywordNames: s.keywords,
    providers: [], genres: [], allGenres: false, sort: "popular",
  })));
}
function withSeason(m) {
  const extra = seasonRows().filter((r) => !m.layout.rows.some((x) => x.id === r.id));
  if (!extra.length) return m;
  const rows = [...m.layout.rows];
  const at = rows.findIndex((r) => r.id === "fv-networks-movie") + 1;
  rows.splice(at, 0, ...extra);
  return { ...m, layout: { ...m.layout, rows } };
}
const seasonKeywordMemo = new Map(); // keyword names → { at, ids }
async function seasonKeywords(env, names) {
  const key = names.join("|");
  const hit = seasonKeywordMemo.get(key);
  if (hit && Date.now() - hit.at < 86400000) return hit.ids;
  const ids = [];
  for (const name of names) {
    try {
      const j = await tmdb(env, "/search/keyword", { query: name });
      const list = j.results || [];
      const exact = list.find((k) => String(k.name).toLowerCase() === name);
      if (exact) ids.push({ id: exact.id, name: exact.name });
    } catch {}
  }
  if (ids.length) seasonKeywordMemo.set(key, { at: Date.now(), ids });
  return ids;
}

let memo = null; // { at, layout, v }
async function ensureTable(env) {
  await env.DB.prepare("CREATE TABLE IF NOT EXISTS catalog_rows (id INTEGER PRIMARY KEY, json TEXT NOT NULL, updated_at INTEGER NOT NULL)").run();
}
export async function loadLayout(env) {
  if (memo && Date.now() - memo.at < 30000) return withSeason(memo);
  let layout = defaultLayout(), v = 0;
  try {
    const row = await env.DB.prepare("SELECT json, updated_at FROM catalog_rows WHERE id = 1").first();
    if (row) { layout = cleanLayout(JSON.parse(row.json)); v = row.updated_at; }
  } catch {}
  // Popular Networks (added Dec 21) goes first on lists saved before it existed.
  if (!layout.rows.some((r) => r.id === "fv-networks-movie")) layout.rows.unshift({ id: "fv-networks-movie", type: "movie", on: true });
  memo = { at: Date.now(), layout, v };
  return withSeason(memo);
}

/** For the apps: the website rows grown-ups see on Home, in order. */
export async function layoutResponse(env) {
  const { layout, v } = await loadLayout(env);
  const rows = layout.rows.filter((r) => r.on).map((r) => r.id);
  return new Response(JSON.stringify({ v, rows }), {
    headers: { "Content-Type": "application/json; charset=utf-8", "Access-Control-Allow-Origin": "*", "Cache-Control": "no-store" },
  });
}

/** Manifest: rename built-ins as the owner named them, and add the owner's own rows. */
export async function decorateManifest(env, manifest, entry) {
  const { layout, v } = await loadLayout(env);
  const names = new Map(layout.rows.filter((r) => r.name && BUILTIN_IDS.has(r.id)).map((r) => [r.id, r.name]));
  for (const c of manifest.catalogs) if (names.has(c.id)) c.name = names.get(c.id);
  // Popular Networks row (logo tiles) and one page per network (its movies and shows together).
  manifest.catalogs.push({ type: "movie", id: "fv-networks-movie", name: names.get("fv-networks-movie") || "Popular Networks - Movies and TV Shows", extra: [{ name: "skip" }], extraSupported: ["skip"] });
  // (The per-network fvnet-* catalogs are no longer listed: the apps open fv-<network>-movie|series instead,
  // and listing them made the phone load 8 extra heavy lists on every Home load.)
  for (const r of layout.rows) {
    if (BUILTIN_IDS.has(r.id) || !r.on) continue;
    manifest.catalogs.push(r.kind === "list" || r.kind === "trending"
      ? { type: r.type, id: r.id, name: r.name, extra: [{ name: "skip" }], extraSupported: ["skip"] }
      : entry(r.type, r.id, r.name));
  }
  if (v) manifest.version = `${manifest.version}-${v.toString(36)}`;
  const seasonKey = activeSeasons().map((s) => s.key).join(".");
  if (seasonKey) manifest.version = `${manifest.version}-${seasonKey}`;
  return manifest;
}

function hash(text) {
  let h = 2166136261;
  for (let i = 0; i < text.length; i++) { h ^= text.charCodeAt(i); h = Math.imul(h, 16777619); }
  return (h >>> 0).toString(36);
}

/** TMDB filters for one of the owner's rows: { source, size, rev } or { list } or null. */
export async function customSource(env, catalogId, type) {
  const { layout } = await loadLayout(env);
  const row = layout.rows.find((r) => r.id === catalogId && r.type === type && !BUILTIN_IDS.has(r.id));
  if (!row) return null;
  if (row.seasonal) {
    const keywords = await seasonKeywords(env, row.keywordNames || []);
    if (!keywords.length) return { list: [] };
    return sourceForRow({ ...row, keywords }, type);
  }
  return sourceForRow(row, type);
}

export function sourceForRow(row, type) {
  const movie = type === "movie";
  const dateKey = movie ? "primary_release_date" : "first_air_date";
  if (row.kind === "list") return { list: row.items || [] };
  const rev = hash(JSON.stringify({ ...row, name: "", on: true }));
  if (row.kind === "trending") {
    switch (row.preset) {
      case "day": return { source: { __trending: "day" }, size: 20, rev };
      case "week": return { source: { __trending: "week" }, size: 20, rev };
      case "new": return { source: { [`${dateKey}.gte`]: daysFromNow(-120), [`${dateKey}.lte`]: daysFromNow(0), "vote_count.gte": movie ? "20" : "5" }, size: 100, rev };
      case "top": return { source: { sort_by: "vote_average.desc", "vote_count.gte": movie ? "1500" : "400" }, size: 100, rev };
      case "soon": return { source: { [`${dateKey}.gte`]: daysFromNow(1), [`${dateKey}.lte`]: daysFromNow(90) }, size: 100, rev };
      case "out": return { source: movie
        ? { "primary_release_date.gte": daysFromNow(-21), "primary_release_date.lte": daysFromNow(0) }
        : { "air_date.gte": daysFromNow(-7), "air_date.lte": daysFromNow(0) }, size: 100, rev };
    }
  }
  const s = {};
  if (row.providers && row.providers.length) {
    s.with_watch_providers = row.providers.join("|"); s.watch_region = "US"; s.with_watch_monetization_types = "flatrate";
  }
  const g = [...new Set((row.genres || []).map((n) => GENRES[type][n]).filter(Boolean))];
  if (g.length) s.with_genres = g.join(row.allGenres ? "," : "|");
  if (row.keywords && row.keywords.length) s.with_keywords = row.keywords.map((k) => k.id).join("|");
  if (row.yearFrom) s[`${dateKey}.gte`] = `${row.yearFrom}-01-01`;
  if (row.yearTo) s[`${dateKey}.lte`] = `${row.yearTo}-12-31`;
  if (row.minScore) { s["vote_average.gte"] = String(row.minScore); s["vote_count.gte"] = "50"; }
  if (row.sort === "top") { s.sort_by = "vote_average.desc"; s["vote_count.gte"] = s["vote_count.gte"] || "300"; }
  if (row.sort === "newest") { s.sort_by = `${dateKey}.desc`; s[`${dateKey}.lte`] = s[`${dateKey}.lte`] || daysFromNow(0); s["vote_count.gte"] = s["vote_count.gte"] || "5"; }
  if (movie && row.maxCert) { s.certification_country = "US"; s["certification.lte"] = row.maxCert; }
  if (row.language) s.with_original_language = row.language;
  return { source: s, size: 100, rev };
}

/** A hand-picked list's page. */
export function listMetas(list, type, skip) {
  return list.slice(skip, skip + 100).map((it) => ({
    id: it.imdb, type, name: it.name, poster: it.poster || undefined, releaseInfo: it.year || undefined,
  }));
}

/** Owner's rows for the background builder (their first ten pages are kept ready). */
export async function warmRowIds(env) {
  const { layout } = await loadLayout(env);
  return layout.rows.filter((r) => r.on && !BUILTIN_IDS.has(r.id) && r.kind !== "list" && r.preset !== "day" && r.preset !== "week").map((r) => r.id);
}

// ---------------- Owner page and API (called from owner.js after the master login check) ----------------

function tmdbKey(env) { return String(env.TMDB_API_KEY || "").trim(); }
async function tmdb(env, path, params = {}) {
  const k = tmdbKey(env);
  const u = new URL(`https://api.themoviedb.org/3${path}`);
  for (const [a, b] of Object.entries(params)) u.searchParams.set(a, b);
  if (!k.startsWith("eyJ")) u.searchParams.set("api_key", k);
  const r = await fetch(u.toString(), {
    headers: k.startsWith("eyJ") ? { Authorization: `Bearer ${k}`, Accept: "application/json" } : { Accept: "application/json" },
    cf: { cacheTtl: 3600, cacheEverything: true },
  });
  if (!r.ok) throw new Error(`TMDB ${r.status}`);
  return r.json();
}
const IMG = "https://image.tmdb.org/t/p/";

async function imdbFor(env, kind, id) {
  try {
    const j = await tmdb(env, `/${kind}/${id}/external_ids`);
    return j.imdb_id || null;
  } catch { return null; }
}

export async function catalogAdmin(request, env, url) {
  const json = (d, status = 200) => new Response(JSON.stringify(d), { status, headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" } });
  await ensureTable(env);
  const p = url.pathname;
  if (p === "/owner/catalogs" && request.method === "GET") return adminPage();
  if (p === "/owner/api/catalogs" && request.method === "GET") {
    memo = null;
    const { layout, v } = await loadLayout(env);
    return json({ layout, saved: v, builtins: BUILTINS.map(([id, type, name]) => ({ id, type, name })), genres: GENRE_NAMES, certs: MOVIE_CERTS });
  }
  if (p === "/owner/api/catalogs" && request.method === "POST") {
    if (request.headers.get("X-FV-Owner") !== "1") return json({ error: "Not allowed." }, 403);
    let body = {};
    try { body = await request.json(); } catch {}
    const layout = cleanLayout(body.layout);
    // Built-ins the page didn't send stay on the list (switched off), so nothing goes missing.
    for (const [id, type] of BUILTINS) if (!layout.rows.some((r) => r.id === id)) layout.rows.push({ id, type, on: false });
    const now = Date.now();
    await env.DB.prepare("INSERT INTO catalog_rows (id, json, updated_at) VALUES (1, ?, ?) ON CONFLICT(id) DO UPDATE SET json = excluded.json, updated_at = excluded.updated_at")
      .bind(JSON.stringify(layout), now).run();
    memo = null;
    return json({ ok: true, layout, saved: now });
  }
  if (!tmdbKey(env)) return json({ error: "TMDB is not set up." }, 503);
  try {
    if (p === "/owner/api/catalogs/providers") {
      const [m, t] = await Promise.all([tmdb(env, "/watch/providers/movie", { watch_region: "US" }), tmdb(env, "/watch/providers/tv", { watch_region: "US" })]);
      const map = new Map();
      for (const x of [...(m.results || []), ...(t.results || [])]) {
        if (!map.has(x.provider_id)) map.set(x.provider_id, { id: x.provider_id, name: x.provider_name, logo: x.logo_path ? IMG + "w92" + x.logo_path : "", rank: x.display_priority ?? 999 });
      }
      return json({ providers: [...map.values()].sort((a, b) => a.rank - b.rank).slice(0, 120) });
    }
    if (p === "/owner/api/catalogs/keywords") {
      const q = str(url.searchParams.get("q"), 60);
      if (!q) return json({ keywords: [] });
      const j = await tmdb(env, "/search/keyword", { query: q });
      return json({ keywords: (j.results || []).slice(0, 12).map((k) => ({ id: k.id, name: k.name })) });
    }
    if (p === "/owner/api/catalogs/search") {
      const q = str(url.searchParams.get("q"), 80);
      const type = url.searchParams.get("type") === "series" ? "series" : "movie";
      if (!q) return json({ results: [] });
      const kind = type === "movie" ? "movie" : "tv";
      const j = await tmdb(env, `/search/${kind}`, { query: q, include_adult: "false", language: "en-US" });
      const top = (j.results || []).slice(0, 8);
      const ids = await Promise.all(top.map((t) => imdbFor(env, kind, t.id)));
      return json({ results: top.map((t, i) => ({ imdb: ids[i], name: t.title || t.name, year: (t.release_date || t.first_air_date || "").slice(0, 4),
        poster: t.poster_path ? IMG + "w342" + t.poster_path : "" })).filter((x) => x.imdb) });
    }
    if (p === "/owner/api/catalogs/import" && request.method === "POST") {
      let body = {};
      try { body = await request.json(); } catch {}
      const listId = (String(body.list || "").match(/(?:list\/)?(\d{1,10})/) || [])[1];
      const type = body.type === "series" ? "series" : "movie";
      if (!listId) return json({ error: "Paste a TMDB list link or number." }, 400);
      const j = await tmdb(env, `/list/${listId}`, { language: "en-US" });
      const want = type === "movie" ? "movie" : "tv";
      const items = (j.items || []).filter((t) => (t.media_type || (t.title ? "movie" : "tv")) === want).slice(0, 150);
      const ids = [];
      for (let i = 0; i < items.length; i += 10) ids.push(...await Promise.all(items.slice(i, i + 10).map((t) => imdbFor(env, want, t.id))));
      return json({ name: j.name || "", items: items.map((t, i) => ({ imdb: ids[i], name: t.title || t.name, year: (t.release_date || t.first_air_date || "").slice(0, 4),
        poster: t.poster_path ? IMG + "w342" + t.poster_path : "" })).filter((x) => x.imdb) });
    }
    if (p === "/owner/api/catalogs/preview" && request.method === "POST") {
      let body = {};
      try { body = await request.json(); } catch {}
      const id = BUILTIN_IDS.has(body.row && body.row.id) ? null : `fv-cpreview-${body.row && body.row.type === "series" ? "series" : "movie"}`;
      if (!id) return json({ items: [] });
      const row = cleanLayout({ rows: [{ ...body.row, id }] }).rows[0];
      if (!row) return json({ items: [] });
      const src = sourceForRow(row, row.type);
      if (src.list) return json({ items: src.list.slice(0, 20).map((x) => ({ name: x.name, poster: x.poster })) });
      const kind = row.type === "movie" ? "movie" : "tv";
      const { __trending, ...q } = src.source;
      const j = __trending
        ? await tmdb(env, `/trending/${kind}/${__trending}`, { language: "en-US" })
        : await tmdb(env, `/discover/${kind}`, { sort_by: "popularity.desc", include_adult: "false", language: "en-US", ...q });
      return json({ total: j.total_results || 0, items: (j.results || []).slice(0, 20).map((t) => ({ name: t.title || t.name, poster: t.poster_path ? IMG + "w342" + t.poster_path : "" })) });
    }
  } catch (e) {
    return json({ error: "TMDB didn't answer. Try again." }, 502);
  }
  return json({ error: "Not found" }, 404);
}

function adminPage() {
  return new Response(`<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><meta name="theme-color" content="#0a0f0a"><title>Home rows – Forbidden Video</title>
<style>
:root{--a:#5FEA2B;--bg:#0a0f0a;--card:#111811;--line:#1f2c1d;--text:#e8f5e0;--mut:#8fa888}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:15px/1.4 system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
header{display:flex;align-items:center;gap:12px;padding:14px 18px;border-bottom:1px solid var(--line);position:sticky;top:0;background:rgba(10,15,10,.92);backdrop-filter:blur(8px);z-index:5}
.brand{font-weight:800;letter-spacing:.3px}.brand b{color:var(--a)}.tag{font-size:12px;color:var(--mut);border:1px solid var(--line);border-radius:99px;padding:2px 9px}
header nav{margin-left:auto;display:flex;gap:14px}header nav a{color:var(--mut);text-decoration:none;font-size:14px}header nav a:hover{color:var(--a)}
main{max-width:900px;margin:0 auto;padding:18px}
.card{background:var(--card);border:1px solid var(--line);border-radius:16px}
.top{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:14px 18px;border-bottom:1px solid var(--line)}
.top h1{font-size:17px;margin:0}.top p{margin:2px 0 0;color:var(--mut);font-size:13px}
.btn{border:0;border-radius:10px;padding:10px 15px;font:700 15px system-ui,sans-serif;cursor:pointer}
.btn.pri{background:var(--a);color:#0b120a}.btn.gh{background:#1a2618;color:var(--text)}.btn.red{background:#3a1715;color:#ff8a80}
.list{list-style:none;margin:0;padding:6px 10px}
.item{display:flex;align-items:center;gap:10px;padding:10px 8px;border-bottom:1px solid var(--line)}.item:last-child{border-bottom:0}
.item.off .nm{color:var(--mut);text-decoration:line-through}
.num{width:26px;color:var(--mut);font-variant-numeric:tabular-nums;text-align:right;flex:none}
.nm{font-weight:600;flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.pill{font-size:11px;border:1px solid var(--line);border-radius:99px;padding:2px 8px;color:var(--mut);white-space:nowrap}
.pill.own{border-color:var(--a);color:var(--a)}
.ic{background:#0b120a;border:1px solid var(--line);color:var(--text);border-radius:8px;width:34px;height:34px;cursor:pointer;font-size:15px;flex:none}
.ic:disabled{opacity:.3;cursor:default}
.sw{position:relative;width:44px;height:26px;flex:none}.sw input{display:none}
.sw span{position:absolute;inset:0;background:#26331f;border-radius:99px;transition:.2s;cursor:pointer}
.sw span:after{content:"";position:absolute;left:3px;top:3px;width:20px;height:20px;border-radius:50%;background:#cfd9ca;transition:.2s}
.sw input:checked+span{background:var(--a)}.sw input:checked+span:after{left:21px;background:#0b120a}
.bar{display:flex;gap:8px;padding:14px 18px;border-top:1px solid var(--line);position:sticky;bottom:0;background:var(--card);border-radius:0 0 16px 16px;align-items:center;flex-wrap:wrap}
#msg{font-size:14px;color:var(--mut);flex:1}#msg.dirty{color:#F2C230}#msg.ok{color:var(--a)}
@media(max-width:600px){.tag{display:none}header{padding:12px 14px}.top{flex-wrap:wrap}.top .btn{width:100%}
.item{flex-wrap:wrap;row-gap:8px}.num{order:0}.nm{order:1;flex:1 1 calc(100% - 90px);white-space:normal}.item .sw{order:2}
.item .pill,.item .ic{order:3}.item .pill:first-of-type{margin-left:36px}}
dialog{background:var(--card);color:var(--text);border:1px solid var(--line);border-radius:16px;padding:0;width:min(720px,96vw);max-height:92vh}
dialog::backdrop{background:rgba(0,0,0,.7)}
.dh{display:flex;align-items:center;justify-content:space-between;padding:14px 18px;border-bottom:1px solid var(--line)}.dh h2{margin:0;font-size:16px}
.db{padding:6px 18px 14px;overflow:auto;max-height:calc(92vh - 140px)}
.row{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:12px 0;border-bottom:1px solid var(--line);flex-wrap:wrap}
.rt{font-weight:600}.hint{color:var(--mut);font-size:13px}
input[type=text],input[type=number],select{background:#0b120a;color:var(--text);border:1px solid var(--line);border-radius:10px;padding:8px 10px;font-size:15px}
input[type=text]{width:220px}input[type=number]{width:92px}
.seg{display:inline-flex;background:#0b120a;border:1px solid var(--line);border-radius:10px;padding:3px;flex-wrap:wrap}
.seg input{display:none}.seg span{display:block;padding:7px 12px;border-radius:8px;color:var(--mut);font-weight:600;cursor:pointer}
.seg input:checked+span{background:var(--a);color:#0b120a}
.kinds{display:grid;grid-template-columns:repeat(4,1fr);gap:8px;padding:12px 0}
@media(max-width:600px){.kinds{grid-template-columns:repeat(2,1fr)}input[type=text]{width:100%}}
.kinds button{background:#0b120a;border:1px solid var(--line);color:var(--text);border-radius:12px;padding:12px 8px;font-weight:700;cursor:pointer}
.kinds button.on{border-color:var(--a);background:#16240f;color:var(--a)}
.chips{display:flex;gap:6px;flex-wrap:wrap;width:100%;margin-top:4px}
.chip{background:#0b120a;border:1px solid var(--line);color:var(--mut);border-radius:99px;padding:6px 11px;font-size:13px;cursor:pointer;display:inline-flex;align-items:center;gap:6px}
.chip.on{border-color:var(--a);color:var(--a)}.chip img{width:18px;height:18px;border-radius:4px}
.pv{display:flex;gap:8px;overflow-x:auto;padding:8px 0 4px}.pv img{width:84px;aspect-ratio:2/3;border-radius:8px;background:#162016;flex:none;object-fit:cover}
.res{display:flex;align-items:center;gap:10px;padding:6px 0}.res img{width:36px;aspect-ratio:2/3;border-radius:5px;object-fit:cover;background:#162016}
.res .t{flex:1}.sec{display:none}.sec.on{display:block}
.df{display:flex;gap:8px;justify-content:flex-end;padding:12px 18px;border-top:1px solid var(--line)}
</style></head><body>
<header><div class="brand">FORBIDDEN <b>VIDEO</b></div><span class="tag">Home rows</span><nav><a href="/owner/posters">Posters</a><a href="/owner">Owner page</a></nav></header>
<main><div class="card">
<div class="top"><div><h1>Home rows on every account</h1><p>Switch rows on or off, move them up or down, or add your own. Kids profiles keep their own rows.</p></div><button class="btn pri" id="add">+ Add row</button></div>
<ul class="list" id="list"></ul>
<div class="bar"><span id="msg"></span><button class="btn gh" id="undo">Undo</button><button class="btn pri" id="save">Save</button></div>
</div></main>

<dialog id="dlg"><form method="dialog" id="ed" onsubmit="return false">
<div class="dh"><h2 id="dtitle">Add a row</h2><button class="ic" type="button" id="dx">✕</button></div>
<div class="db">
<div class="kinds" id="kinds"><button type="button" data-k="service">Streaming service</button><button type="button" data-k="genre">Genre &amp; mood</button><button type="button" data-k="trending">Trending &amp; new</button><button type="button" data-k="list">Hand-picked list</button></div>
<div class="row"><div class="rt">Row name</div><input type="text" id="fname" maxlength="40" placeholder="e.g. Christmas Movies"></div>
<div class="row"><div class="rt">Show</div><div class="seg" id="ftype"><label><input type="radio" name="ft" value="movie" checked><span>Movies</span></label><label><input type="radio" name="ft" value="series"><span>Shows</span></label><label><input type="radio" name="ft" value="both"><span>Both</span></label></div></div>

<div class="sec" data-sec="service genre">
<div class="row"><div><div class="rt">Streaming services</div><div class="hint">Leave empty for every service</div></div><input type="text" id="psearch" placeholder="Filter services…"><div class="chips" id="provs"></div></div>
</div>
<div class="sec" data-sec="service genre">
<div class="row"><div><div class="rt">Genres</div><div class="hint" id="ghint">Any of these</div></div><div class="seg"><label><input type="radio" name="gm" value="any" checked><span>Any</span></label><label><input type="radio" name="gm" value="all"><span>All</span></label></div><div class="chips" id="genres"></div></div>
</div>
<div class="sec" data-sec="genre">
<div class="row"><div><div class="rt">Moods / keywords</div><div class="hint">e.g. christmas, zombie, heist, based on true story</div></div><input type="text" id="ksearch" placeholder="Search keywords…"><div class="chips" id="kfound"></div><div class="chips" id="kwords"></div></div>
<div class="row"><div class="rt">Years</div><div><input type="number" id="y1" placeholder="From" min="1900" max="2100"> – <input type="number" id="y2" placeholder="To" min="1900" max="2100"></div></div>
<div class="row"><div class="rt">Minimum score</div><select id="minsc"><option value="">Any</option><option>5</option><option>6</option><option>7</option><option>8</option></select></div>
<div class="row"><div class="rt">Order</div><div class="seg"><label><input type="radio" name="so" value="popular" checked><span>Popular</span></label><label><input type="radio" name="so" value="top"><span>Top rated</span></label><label><input type="radio" name="so" value="newest"><span>Newest</span></label></div></div>
<div class="row"><div><div class="rt">Movie age limit</div><div class="hint">Highest US rating allowed</div></div><select id="cert"><option value="">Any</option><option>G</option><option>PG</option><option>PG-13</option><option>R</option></select></div>
<div class="row"><div class="rt">Original language</div><select id="lang"><option value="">Any</option><option value="en">English</option><option value="es">Spanish</option><option value="ko">Korean</option><option value="ja">Japanese</option><option value="hi">Hindi</option><option value="fr">French</option><option value="tr">Turkish</option><option value="ta">Tamil</option></select></div>
</div>
<div class="sec" data-sec="trending">
<div class="row"><div class="rt">Which list</div><div class="seg" id="preset"><label><input type="radio" name="pr" value="day"><span>Trending today</span></label><label><input type="radio" name="pr" value="week" checked><span>Trending this week</span></label><label><input type="radio" name="pr" value="new"><span>New releases</span></label><label><input type="radio" name="pr" value="out"><span>Out this week</span></label><label><input type="radio" name="pr" value="top"><span>Top rated</span></label><label><input type="radio" name="pr" value="soon"><span>Coming soon</span></label></div></div>
</div>
<div class="sec" data-sec="list">
<div class="row"><div><div class="rt">Add titles</div><div class="hint">Search and tap + to add</div></div><input type="text" id="tsearch" placeholder="Search titles…"><div style="width:100%" id="tfound"></div></div>
<div class="row"><div><div class="rt">Or import a TMDB list</div><div class="hint">Paste the list link from themoviedb.org</div></div><div><input type="text" id="tlist" placeholder="https://www.themoviedb.org/list/…"> <button class="btn gh" type="button" id="timp">Import</button></div></div>
<div class="row"><div class="rt">In this list (<span id="tcount">0</span>)</div><div style="width:100%" id="titems"></div></div>
</div>
<div class="row" style="border:0"><div class="rt">Preview <span class="hint" id="ptotal"></span></div><div class="pv" id="pv" style="width:100%"></div></div>
</div>
<div class="df"><button class="btn red" type="button" id="del">Delete row</button><span style="flex:1"></span><button class="btn gh" type="button" id="dcancel">Cancel</button><button class="btn pri" type="button" id="dok">Add row</button></div>
</form></dialog>

<script>
var state = null, saved = null, builtins = [], genres = [], providers = null, editing = null, ed = null, ptimer = null;
var $ = function (id) { return document.getElementById(id); };
function esc(s) { return String(s == null ? "" : s).replace(/[&<>"]/g, function (c) { return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]; }); }
function nameOf(r) { if (r.name) return r.name; var b = builtins.find(function (x) { return x.id === r.id; }); return b ? b.name : r.id; }
function kindLabel(r) { if (!r.kind) return "Built-in"; return { discover: (r.providers && r.providers.length && !(r.genres||[]).length && !(r.keywords||[]).length) ? "Service" : "Genre / mood", trending: "Trending & new", list: "Hand-picked" }[r.kind]; }
function dirty() { return JSON.stringify(state) !== JSON.stringify(saved); }
function status(t, c) { $("msg").textContent = t; $("msg").className = c || ""; }
function draw() {
  var ul = $("list"); ul.innerHTML = "";
  state.rows.forEach(function (r, i) {
    var li = document.createElement("li"); li.className = "item" + (r.on ? "" : " off");
    li.innerHTML = '<span class="num">' + (i + 1) + '</span><span class="nm">' + esc(nameOf(r)) + '</span>' +
      '<span class="pill">' + (r.type === "movie" ? "Movies" : "Shows") + '</span><span class="pill' + (r.kind ? " own" : "") + '">' + esc(kindLabel(r)) + '</span>' +
      '<button class="ic" data-a="up"' + (i === 0 ? " disabled" : "") + ' title="Move up">↑</button><button class="ic" data-a="down"' + (i === state.rows.length - 1 ? " disabled" : "") + ' title="Move down">↓</button>' +
      '<button class="ic" data-a="edit" title="' + (r.kind ? "Edit" : "Rename") + '">✎</button>' +
      '<label class="sw" title="Show on Home"><input type="checkbox"' + (r.on ? " checked" : "") + '><span></span></label>';
    li.querySelector('[data-a="up"]').onclick = function () { move(i, -1); };
    li.querySelector('[data-a="down"]').onclick = function () { move(i, 1); };
    li.querySelector('[data-a="edit"]').onclick = function () { r.kind ? openEditor(i) : rename(i); };
    li.querySelector("input").onchange = function (e) { r.on = e.target.checked; draw(); };
    ul.appendChild(li);
  });
  status(dirty() ? "Not saved yet" : "Saved", dirty() ? "dirty" : "ok");
}
function move(i, d) { var j = i + d; if (j < 0 || j >= state.rows.length) return; var t = state.rows[i]; state.rows[i] = state.rows[j]; state.rows[j] = t; draw(); }
function rename(i) {
  var r = state.rows[i]; var b = builtins.find(function (x) { return x.id === r.id; });
  var n = prompt("Row name (leave empty for \\"" + b.name + "\\")", r.name || b.name);
  if (n === null) return; n = n.trim();
  if (!n || n === b.name) delete r.name; else r.name = n.slice(0, 40);
  draw();
}
function rid(type) { var s = "c"; for (var i = 0; i < 7; i++) s += "abcdefghijklmnopqrstuvwxyz"[Math.floor(Math.random() * 26)]; return "fv-" + s + "-" + type; }
function radio(name) { var x = document.querySelector('input[name="' + name + '"]:checked'); return x ? x.value : ""; }
function setRadio(name, v) { document.querySelectorAll('input[name="' + name + '"]').forEach(function (x) { x.checked = x.value === v; }); }

function openEditor(i) {
  editing = i;
  var r = i == null ? null : state.rows[i];
  ed = r ? JSON.parse(JSON.stringify(r)) : { kind: "discover", ui: "service", providers: [], genres: [], keywords: [], items: [], preset: "week", sort: "popular" };
  if (r) ed.ui = r.kind === "discover" ? ((r.genres||[]).length || (r.keywords||[]).length || r.yearFrom || r.yearTo || r.minScore || r.maxCert || r.language || r.sort !== "popular" ? "genre" : "service") : r.kind;
  $("dtitle").textContent = r ? "Edit row" : "Add a row";
  $("dok").textContent = r ? "Done" : "Add row";
  $("del").style.display = r ? "" : "none";
  $("fname").value = r ? r.name : "";
  setRadio("ft", r ? r.type : "movie");
  document.querySelectorAll('input[name="ft"]').forEach(function (x) { x.disabled = !!r && x.value === "both"; });
  setRadio("gm", ed.allGenres ? "all" : "any"); setRadio("so", ed.sort || "popular"); setRadio("pr", ed.preset || "week");
  $("y1").value = ed.yearFrom || ""; $("y2").value = ed.yearTo || ""; $("minsc").value = ed.minScore || ""; $("cert").value = ed.maxCert || ""; $("lang").value = ed.language || "";
  $("psearch").value = ""; $("ksearch").value = ""; $("kfound").innerHTML = ""; $("tsearch").value = ""; $("tfound").innerHTML = "";
  showKind(); drawGenres(); drawKeywords(); drawItems(); loadProviders();
  $("dlg").showModal(); previewSoon();
}
function showKind() {
  document.querySelectorAll("#kinds button").forEach(function (b) { b.classList.toggle("on", b.dataset.k === ed.ui); });
  document.querySelectorAll(".sec").forEach(function (s) { s.classList.toggle("on", s.dataset.sec.split(" ").indexOf(ed.ui) >= 0); });
  $("ghint").textContent = ed.ui === "service" ? "Optional" : "Any of these";
}
document.querySelectorAll("#kinds button").forEach(function (b) { b.onclick = function () { ed.ui = b.dataset.k; ed.kind = b.dataset.k === "service" || b.dataset.k === "genre" ? "discover" : b.dataset.k; showKind(); previewSoon(); }; });
function drawGenres() {
  $("genres").innerHTML = genres.map(function (g) { return '<button type="button" class="chip' + (ed.genres.indexOf(g) >= 0 ? " on" : "") + '" data-g="' + g + '">' + g + "</button>"; }).join("");
  $("genres").querySelectorAll(".chip").forEach(function (c) { c.onclick = function () { var g = c.dataset.g, k = ed.genres.indexOf(g); if (k >= 0) ed.genres.splice(k, 1); else ed.genres.push(g); drawGenres(); previewSoon(); }; });
}
async function loadProviders() {
  if (!providers) { try { providers = (await (await fetch("/owner/api/catalogs/providers")).json()).providers || []; } catch (e) { providers = []; } }
  drawProviders();
}
function drawProviders() {
  var q = $("psearch").value.trim().toLowerCase();
  var list = providers.filter(function (p) { return ed.providers.indexOf(p.id) >= 0 || !q || p.name.toLowerCase().indexOf(q) >= 0; }).slice(0, q ? 40 : 24);
  $("provs").innerHTML = list.map(function (p) { return '<button type="button" class="chip' + (ed.providers.indexOf(p.id) >= 0 ? " on" : "") + '" data-p="' + p.id + '">' + (p.logo ? '<img src="' + p.logo + '" alt="">' : "") + esc(p.name) + "</button>"; }).join("");
  $("provs").querySelectorAll(".chip").forEach(function (c) { c.onclick = function () { var id = +c.dataset.p, k = ed.providers.indexOf(id); if (k >= 0) ed.providers.splice(k, 1); else ed.providers.push(id); drawProviders(); previewSoon(); }; });
}
$("psearch").oninput = drawProviders;
function drawKeywords() {
  $("kwords").innerHTML = ed.keywords.map(function (k, i) { return '<button type="button" class="chip on" data-i="' + i + '">' + esc(k.name) + " ✕</button>"; }).join("");
  $("kwords").querySelectorAll(".chip").forEach(function (c) { c.onclick = function () { ed.keywords.splice(+c.dataset.i, 1); drawKeywords(); previewSoon(); }; });
}
var ktimer = null;
$("ksearch").oninput = function () {
  clearTimeout(ktimer); var q = this.value.trim();
  ktimer = setTimeout(async function () {
    if (!q) { $("kfound").innerHTML = ""; return; }
    var j = await (await fetch("/owner/api/catalogs/keywords?q=" + encodeURIComponent(q))).json();
    $("kfound").innerHTML = (j.keywords || []).map(function (k) { return '<button type="button" class="chip" data-id="' + k.id + '" data-n="' + esc(k.name) + '">+ ' + esc(k.name) + "</button>"; }).join("");
    $("kfound").querySelectorAll(".chip").forEach(function (c) { c.onclick = function () { if (!ed.keywords.some(function (k) { return k.id === +c.dataset.id; })) ed.keywords.push({ id: +c.dataset.id, name: c.dataset.n }); drawKeywords(); previewSoon(); }; });
  }, 350);
};
function curType() { var t = radio("ft"); return t === "both" ? "movie" : t; }
function drawItems() {
  $("tcount").textContent = ed.items.length;
  $("titems").innerHTML = ed.items.map(function (it, i) { return '<div class="res"><img src="' + esc(it.poster) + '" alt=""><span class="t">' + esc(it.name) + (it.year ? " (" + it.year + ")" : "") + '</span><button type="button" class="ic" data-up="' + i + '">↑</button><button type="button" class="ic" data-rm="' + i + '">✕</button></div>'; }).join("");
  $("titems").querySelectorAll("[data-rm]").forEach(function (b) { b.onclick = function () { ed.items.splice(+b.dataset.rm, 1); drawItems(); previewSoon(); }; });
  $("titems").querySelectorAll("[data-up]").forEach(function (b) { b.onclick = function () { var i = +b.dataset.up; if (i > 0) { var t = ed.items[i]; ed.items[i] = ed.items[i - 1]; ed.items[i - 1] = t; drawItems(); previewSoon(); } }; });
}
var ttimer = null;
$("tsearch").oninput = function () {
  clearTimeout(ttimer); var q = this.value.trim();
  ttimer = setTimeout(async function () {
    if (!q) { $("tfound").innerHTML = ""; return; }
    $("tfound").innerHTML = '<div class="hint">Searching…</div>';
    var j = await (await fetch("/owner/api/catalogs/search?type=" + curType() + "&q=" + encodeURIComponent(q))).json();
    var res = j.results || [];
    $("tfound").innerHTML = res.length ? res.map(function (it, i) { return '<div class="res"><img src="' + esc(it.poster) + '" alt=""><span class="t">' + esc(it.name) + (it.year ? " (" + it.year + ")" : "") + '</span><button type="button" class="ic" data-add="' + i + '">+</button></div>'; }).join("") : '<div class="hint">Nothing found.</div>';
    $("tfound").querySelectorAll("[data-add]").forEach(function (b) { b.onclick = function () { var it = res[+b.dataset.add]; if (!ed.items.some(function (x) { return x.imdb === it.imdb; })) ed.items.push(it); b.textContent = "✓"; drawItems(); previewSoon(); }; });
  }, 400);
};
$("timp").onclick = async function () {
  var v = $("tlist").value.trim(); if (!v) return;
  this.textContent = "Importing…";
  var r = await fetch("/owner/api/catalogs/import", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ list: v, type: curType() }) });
  var j = await r.json().catch(function () { return {}; });
  this.textContent = "Import";
  if (!r.ok) { alert(j.error || "Couldn't import that list."); return; }
  (j.items || []).forEach(function (it) { if (!ed.items.some(function (x) { return x.imdb === it.imdb; })) ed.items.push(it); });
  if (!$("fname").value && j.name) $("fname").value = j.name.slice(0, 40);
  drawItems(); previewSoon();
};
function collect(type) {
  var row = { kind: ed.kind, type: type, name: $("fname").value.trim() || "My row", on: true };
  if (ed.kind === "trending") row.preset = radio("pr");
  if (ed.kind === "list") row.items = ed.items;
  if (ed.kind === "discover") {
    row.providers = ed.providers.slice(); row.genres = ed.genres.slice(); row.allGenres = radio("gm") === "all";
    if (ed.ui === "genre") {
      row.keywords = ed.keywords.slice(); row.yearFrom = +$("y1").value || null; row.yearTo = +$("y2").value || null;
      row.minScore = +$("minsc").value || null; row.sort = radio("so"); row.maxCert = $("cert").value; row.language = $("lang").value;
    } else { row.keywords = []; row.sort = "popular"; }
  }
  return row;
}
function previewSoon() { clearTimeout(ptimer); ptimer = setTimeout(preview, 450); }
async function preview() {
  $("pv").innerHTML = '<span class="hint">Loading…</span>'; $("ptotal").textContent = "";
  try {
    var r = await fetch("/owner/api/catalogs/preview", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ row: collect(curType()) }) });
    var j = await r.json();
    var items = j.items || [];
    $("pv").innerHTML = items.length ? items.map(function (x) { return '<img src="' + esc(x.poster) + '" title="' + esc(x.name) + '" alt="">'; }).join("") : '<span class="hint">' + esc(j.error || "Nothing matches these choices.") + "</span>";
    if (j.total) $("ptotal").textContent = "· about " + j.total.toLocaleString() + " titles";
  } catch (e) { $("pv").innerHTML = '<span class="hint">Preview unavailable.</span>'; }
}
document.querySelectorAll('#ed input[type=radio], #y1, #y2, #minsc, #cert, #lang').forEach(function (x) { x.addEventListener("change", previewSoon); });
$("add").onclick = function () { openEditor(null); };
$("dx").onclick = $("dcancel").onclick = function () { $("dlg").close(); };
$("del").onclick = function () { if (editing != null && confirm("Delete this row?")) { state.rows.splice(editing, 1); $("dlg").close(); draw(); } };
$("dok").onclick = function () {
  if (ed.kind === "list" && !ed.items.length) { alert("Add at least one title."); return; }
  if (!$("fname").value.trim()) { $("fname").focus(); return; }
  var t = radio("ft");
  if (editing != null) { var old = state.rows[editing]; var row = collect(old.type); row.id = old.id; row.on = old.on; state.rows[editing] = row; }
  else {
    (t === "both" ? ["movie", "series"] : [t]).forEach(function (type) { var row = collect(type); row.id = rid(type); state.rows.push(row); });
  }
  $("dlg").close(); draw();
};
$("undo").onclick = function () { state = JSON.parse(JSON.stringify(saved)); draw(); };
$("save").onclick = async function () {
  status("Saving…");
  var r = await fetch("/owner/api/catalogs", { method: "POST", headers: { "Content-Type": "application/json", "X-FV-Owner": "1" }, body: JSON.stringify({ layout: state }) });
  var j = await r.json().catch(function () { return {}; });
  if (!r.ok) { status(j.error || "Couldn't save.", "dirty"); return; }
  saved = j.layout; state = JSON.parse(JSON.stringify(saved)); draw();
  status("Saved. Apps show the new rows next time they open.", "ok");
};
window.addEventListener("beforeunload", function (e) { if (state && dirty()) { e.preventDefault(); e.returnValue = ""; } });
(async function () {
  var r = await fetch("/owner/api/catalogs");
  if (r.status === 401) { location.href = "/owner"; return; }
  var j = await r.json();
  builtins = j.builtins; genres = j.genres; saved = j.layout; state = JSON.parse(JSON.stringify(saved)); draw();
})();
</script></body></html>`, { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
}

// ---------------- Popular Networks ----------------
// A Home row of streaming-service logos (fv-networks-movie). Each tile's id is fvnet:<service>; the
// apps open the network's page (catalog fvnet-<service>) instead of a details page. That page lists
// the service's movies and shows together, alternating, from the regular service lists.
export const NETWORKS = [
  { id: "netflix", name: "Netflix", provider: 8 },
  { id: "prime", name: "Prime Video", provider: 9 },
  { id: "appletv", name: "Apple TV+", provider: 350 },
  { id: "disney", name: "Disney+", provider: 337 },
  { id: "hulu", name: "Hulu", provider: 15 },
  { id: "max", name: "HBO Max", provider: 1899 },
  { id: "paramount", name: "Paramount+", provider: 2303 },
  { id: "peacock", name: "Peacock", provider: 386 },
];

/** TMDB's logo for each network (the services' own app icons, as TMDB shows them). */
export async function networkLogos(env) {
  const out = {};
  try {
    const [m, t] = await Promise.all([tmdb(env, "/watch/providers/movie", { watch_region: "US" }), tmdb(env, "/watch/providers/tv", { watch_region: "US" })]);
    for (const x of [...(m.results || []), ...(t.results || [])]) if (x.logo_path && !out[x.provider_id]) out[x.provider_id] = IMG + "w300" + x.logo_path;
  } catch {}
  return out;
}

function catJson(data, maxAge) {
  return new Response(JSON.stringify(data), {
    headers: { "Content-Type": "application/json; charset=utf-8", "Access-Control-Allow-Origin": "*", "Cache-Control": `public, max-age=${maxAge}` },
  });
}

/** Answers the networks row and the network pages; null for any other catalog. */
export async function networkCatalog(env, ctx, path, handleCatalogs) {
  let m = /^\/catalog\/movie\/fv-networks-movie(?:\/([^/]+))?\.json$/.exec(path);
  if (m) {
    const extra = new URLSearchParams(m[1] ? decodeURIComponent(m[1]) : "");
    if ((parseInt(extra.get("skip") || "0", 10) || 0) > 0) return catJson({ metas: [] }, 3600);
    const logos = await networkLogos(env);
    return catJson({ metas: NETWORKS.map((n) => ({
      id: `fvnet:${n.id}`, type: "movie", name: n.name, posterShape: "square",
      poster: logos[n.provider], logo: logos[n.provider], description: `Movies and shows on ${n.name}`,
    })) }, 3600);
  }
  m = /^\/catalog\/movie\/fvnet-([a-z]+)(?:\/([^/]+))?\.json$/.exec(path);
  if (!m) return null;
  const n = NETWORKS.find((x) => x.id === m[1]);
  if (!n) return catJson({ metas: [] }, 3600);
  const extra = new URLSearchParams(m[2] ? decodeURIComponent(m[2]) : "");
  const skip = Math.max(0, parseInt(extra.get("skip") || "0", 10) || 0);
  const half = Math.floor(skip / 2);
  const load = async (type) => {
    const u = new URL(`https://forbiddentv.com/catalogs/catalog/${type}/fv-${n.id}-${type}/skip=${half}.json`);
    try { const r = await handleCatalogs(new Request(u), env, ctx, u); return (await r.json()).metas || []; } catch { return []; }
  };
  const [movies, shows] = await Promise.all([load("movie"), load("series")]);
  const metas = [];
  for (let i = 0; i < Math.max(movies.length, shows.length); i++) {
    if (movies[i]) metas.push(movies[i]);
    if (shows[i]) metas.push(shows[i]);
  }
  return catJson({ metas }, metas.length ? 900 : 120);
}
