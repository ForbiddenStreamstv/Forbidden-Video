// Forbidden Video streaming-service catalogs: a small Stremio-style catalog addon served by the
// account website at /catalogs/manifest.json. Titles come from TMDB (what's streaming on each
// service in the US) and use IMDb ids, so stream addons like Torrentio work with them.
// Also kids channels/studios, a genre filter, and each title's US age rating (for kids profiles).
// Uses the TMDB_API_KEY secret; responses are cached for 12 hours.

const SERVICES = [
  { id: "netflix", name: "Netflix", provider: 8 },
  { id: "disney", name: "Disney+", provider: 337 },
  { id: "prime", name: "Prime Video", provider: 9 },
  { id: "max", name: "HBO Max", provider: "1899" },
  { id: "hulu", name: "Hulu", provider: 15 },
  { id: "paramount", name: "Paramount+", provider: "2303|2616" },
  { id: "appletv", name: "Apple TV+", provider: 350 },
  { id: "peacock", name: "Peacock", provider: "386|387" },
];

// Kids networks and studios. TV shows come from the channel that aired them (TMDB network id),
// movies from the studio that made them (TMDB company id).
const KIDS = [
  { id: "nickjr", name: "Nick Jr.", series: { with_networks: "35" } },
  { id: "disneychannel", name: "Disney Channel", series: { with_networks: "54" } },
  { id: "disneyjunior", name: "Disney Junior", series: { with_networks: "281" } },
  { id: "disneyxd", name: "Disney XD", series: { with_networks: "44" } },
  { id: "cartoonnetwork", name: "Cartoon Network", series: { with_networks: "56" } },
  // Netflix Kids: family movies (rated G/PG) and kids shows streaming on Netflix in the US.
  { id: "netflixkids", name: "Netflix Kids",
    movie: { with_watch_providers: "8", watch_region: "US", with_watch_monetization_types: "flatrate", with_genres: "10751",
      certification_country: "US", "certification.lte": "PG" },
    series: { with_watch_providers: "8", watch_region: "US", with_watch_monetization_types: "flatrate", with_genres: "10762" } },
];

// Genre names shown in the app's genre drop-down -> TMDB genre ids for each type.
const GENRES = {
  movie: {
    Action: "28", Adventure: "12", Animation: "16", Comedy: "35", Crime: "80", Documentary: "99",
    Drama: "18", Family: "10751", Fantasy: "14", History: "36", Horror: "27", Music: "10402",
    Mystery: "9648", Romance: "10749", "Sci-Fi": "878", Thriller: "53", War: "10752", Western: "37",
  },
  series: {
    Action: "10759", Adventure: "10759", Animation: "16", Comedy: "35", Crime: "80", Documentary: "99",
    Drama: "18", Family: "10751", Fantasy: "10765", Kids: "10762", Mystery: "9648", Reality: "10764",
    "Sci-Fi": "10765", War: "10768", Western: "37",
  },
};

// TMDB genre ids -> the names used in the genre drop-down (so the app can also filter by them).
const GENRE_NAMES = {
  28: ["Action"], 12: ["Adventure"], 16: ["Animation"], 35: ["Comedy"], 80: ["Crime"], 99: ["Documentary"],
  18: ["Drama"], 10751: ["Family"], 14: ["Fantasy"], 36: ["History"], 27: ["Horror"], 10402: ["Music"],
  9648: ["Mystery"], 10749: ["Romance"], 878: ["Sci-Fi"], 53: ["Thriller"], 10752: ["War"], 37: ["Western"],
  10770: ["TV Movie"], 10759: ["Action", "Adventure"], 10762: ["Kids"], 10763: ["News"], 10764: ["Reality"],
  10765: ["Sci-Fi", "Fantasy"], 10766: ["Soap"], 10767: ["Talk"], 10768: ["War", "Politics"],
};

function genreNames(ids) {
  const names = [];
  for (const id of ids || []) for (const n of GENRE_NAMES[id] || []) if (!names.includes(n)) names.push(n);
  return names.length ? names : undefined;
}

// Kids profiles send their age group; only titles rated for it are listed (US ratings).
// Must match KidsContentFilter (minimumAge / maxTierForAge) in the TV app:
//   0-4 (3): G, TV-Y   4-6 (5): + TV-G   6-9 (8): + PG, TV-Y7   tweens (11): + PG-13, TV-PG
const RATING_AGE = {
  G: 0, "TV-Y": 0, "TV-G": 4, "TV-Y7": 6, "TV-Y7-FV": 6, PG: 6, "TV-PG": 10,
  "PG-13": 10, "TV-14": 14, R: 17, "TV-MA": 17, "NC-17": 18,
};

/** Any age -> its group (older app versions send other numbers). */
function ageGroup(age) {
  if (age <= 3) return 3;
  if (age <= 5) return 5;
  if (age <= 9) return 8;
  return 11;
}
const TMDB_CERTS = {
  movie: ["G", "PG", "PG-13", "R", "NC-17"],
  series: ["TV-Y", "TV-G", "TV-Y7", "TV-PG", "TV-14", "TV-MA"],
};

function ratingsForAge(type, age) {
  return TMDB_CERTS[type].filter((r) => RATING_AGE[r] <= age);
}

function allowedForAge(cert, age) {
  const min = RATING_AGE[cert];
  return min !== undefined && min <= age;
}

// Other names addons use for the same genres.
const GENRE_ALIASES = {
  "science fiction": "Sci-Fi", "sci-fi & fantasy": "Sci-Fi", scifi: "Sci-Fi", "sci fi": "Sci-Fi",
  "action & adventure": "Action", "war & politics": "War", "reality-tv": "Reality", "reality tv": "Reality",
  children: "Kids", "children's": "Kids", musical: "Music", "tv movie": "Family",
};

function genreIdFor(type, name) {
  if (!name) return "";
  const table = GENRES[type];
  const lower = name.trim().toLowerCase();
  let key = Object.keys(table).find((k) => k.toLowerCase() === lower) || GENRE_ALIASES[lower];
  if (type === "movie" && key === "Kids") key = "Family";
  if (type === "movie" && key === "Reality") key = "Documentary";
  return (key && table[key]) || null;
}

const PAGE = 20;
const IMG = "https://image.tmdb.org/t/p/";

function entry(type, id, name) {
  return {
    type, id, name,
    extra: [{ name: "genre", options: Object.keys(GENRES[type]) }, { name: "skip" }],
    extraSupported: ["genre", "skip"],
  };
}

function sourceFor(catalogId, type) {
  const s = SERVICES.find((x) => catalogId === `fv-${x.id}-${type}`);
  if (s) return {
    with_watch_providers: String(s.provider), watch_region: "US", with_watch_monetization_types: "flatrate",
  };
  const k = KIDS.find((x) => catalogId === `fv-${x.id}-${type}` && x[type]);
  if (k) return { ...k[type] };
  // Not in the manifest: kids profiles load these in place of other addons' catalogs
  // (Popular, New, Featured and Last videos rows, like a grown-up profile has).
  // Top 20 this week (TMDB's weekly trending chart, in rank order): the first two Home rows.
  if (catalogId === `fv-week-${type}`) return { __trending: "week" };
  if (catalogId === `fv-popular-${type}`) return {};
  if (catalogId === `fv-top-${type}`) return { sort_by: "vote_average.desc", "vote_count.gte": "200" };
  if (catalogId === `fv-new-${type}` || (catalogId === "fv-recent-movie" && type === "movie")) {
    return type === "movie"
      ? { "primary_release_date.gte": daysAgo(365), "primary_release_date.lte": daysAgo(0), "vote_count.gte": "10" }
      : { "first_air_date.gte": daysAgo(365), "first_air_date.lte": daysAgo(0), "vote_count.gte": "5" };
  }
  // Shows with an episode out in the last two weeks.
  if (catalogId === "fv-recent-series" && type === "series") return { "air_date.gte": daysAgo(14), "air_date.lte": daysAgo(0) };
  return null;
}

function daysAgo(days) {
  return new Date(Date.now() - days * 86400000).toISOString().slice(0, 10);
}

export function catalogManifest() {
  const catalogs = [
    { type: "movie", id: "fv-week-movie", name: "Top 20 Movies This Week", extra: [{ name: "skip" }], extraSupported: ["skip"] },
    { type: "series", id: "fv-week-series", name: "Top 20 Shows This Week", extra: [{ name: "skip" }], extraSupported: ["skip"] },
    { type: "movie", id: "fv-friends-movie", name: "Recommended by Friends", extra: [{ name: "skip" }], extraSupported: ["skip"] },
  ];
  for (const s of SERVICES) {
    catalogs.push(entry("movie", `fv-${s.id}-movie`, s.name));
    catalogs.push(entry("series", `fv-${s.id}-series`, s.name));
  }
  for (const k of KIDS) {
    if (k.movie) catalogs.push(entry("movie", `fv-${k.id}-movie`, k.name));
    if (k.series) catalogs.push(entry("series", `fv-${k.id}-series`, k.name));
  }
  // Kids Home rows (kids profiles only; the apps hide them for everyone else).
  catalogs.push(...kidsManifestCatalogs());
  return {
    id: "com.forbiddenvideo.streaming",
    version: "1.4.0",
    name: "Streaming Services",
    description: "What's on Netflix, Disney+, Prime Video, HBO Max, Hulu, Paramount+, Apple TV+, Peacock and the kids channels.",
    types: ["movie", "series"],
    resources: ["catalog"],
    idPrefixes: ["tt"],
    catalogs,
    behaviorHints: { configurable: false, configurationRequired: false },
  };
}

export async function handleCatalogs(request, env, ctx, url) {
  const path = url.pathname.replace(/^\/catalogs/, "");
  if (path === "/manifest.json") return out(catalogManifest(), 3600);
  if (path === "/kids-status.json") return kidsStatus(env);
  const kids = /^\/catalog\/(movie|series)\/(fvk-[a-z]+-(?:movie|series))(?:\/([^/]+))?\.json$/.exec(path);
  if (kids) return handleKidsCatalog(env, ctx, kids[1], kids[2], kids[3]);

  // /catalog/{type}/{id}.json  or  /catalog/{type}/{id}/genre=Action&skip=40.json
  const m = /^\/catalog\/(movie|series)\/(fv-[a-z]+-(?:movie|series))(?:\/([^/]+))?\.json$/.exec(path);
  if (!m) return out({ error: "Not found" }, 0, 404);
  const [, type, catalogId, extraStr] = m;
  const source = sourceFor(catalogId, type);
  if (!source) return out({ metas: [] }, 3600);
  if (!env.TMDB_API_KEY) return out({ metas: [] }, 60);

  const extra = new URLSearchParams(extraStr ? decodeURIComponent(extraStr) : "");
  const skip = Math.max(0, parseInt(extra.get("skip") || "0", 10) || 0);
  if (source.__trending && skip >= PAGE) return out({ metas: [] }, 3600);
  // A year (Cinemeta's "New" row asks by year) isn't one of our genres: the list is already recent.
  const rawGenre = extra.get("genre") || "";
  const genreName = /^\d{4}$/.test(rawGenre) ? "" : rawGenre;
  const genreId = genreIdFor(type, genreName);
  if (genreId === null) return out({ metas: [] }, 3600);
  const ageStr = extra.get("age");
  const age = ageStr != null && /^\d{1,2}$/.test(ageStr) ? ageGroup(parseInt(ageStr, 10)) : null;

  const kind = type === "movie" ? "movie" : "tv";
  const params = {
    ...tmdbKeyParam(env),
    sort_by: "popularity.desc",
    include_adult: "false",
    language: "en-US",
    ...source,
  };
  if (genreId) params.with_genres = genreId;
  // Popular / top-rated lists for young kids: stick to kids, family and animated titles.
  if (age != null && age < 13 && !genreId && /^fv-(popular|top|new|recent)-/.test(catalogId)) {
    params.with_genres = type === "movie" ? "10751|16" : "10762|10751|16";
  }
  if (age != null) {
    params.certification_country = "US";
    params.certification = ratingsForAge(type, age).join("|");
  }

  // The list is every TMDB result page in order, keeping only titles that have an IMDb id (and,
  // for kids, a US rating allowed for their age). `skip` counts into that list, so paging stays
  // right however many titles each TMDB page keeps. Each kept page is cached for 12 hours.
  const job = { env, ctx, kind, type, age, budget: 44, failures: 0 };
  const listKey = `${catalogId}/${genreId || "all"}/${age == null ? "any" : "age" + age}`;
  // Streaming services (Netflix, HBO Max, …): 300 titles per request, so a row loads 300 at once.
  const size = /^fv-(netflix|netflixkids|disney|prime|max|hulu|paramount|appletv|peacock)-(movie|series)$/.test(catalogId) ? 300 : PAGE;
  const want = source.__trending ? PAGE : skip + size;
  const maxPages = source.__trending ? 3 : MAX_TMDB_PAGES;
  // How many titles each TMDB page kept (pages 1..n, in order), so a deep `skip` jumps straight to
  // the right page instead of walking from page 1 (which ran out of lookups past ~page 40).
  const index = await readPageIndex(env, listKey);
  job.budget--;
  let page = 1, before = 0;
  while (page <= index.counts.length && before + index.counts[page - 1] <= skip) {
    before += index.counts[page - 1];
    page++;
  }
  const collected = [];
  let complete = true, changed = false, contiguous = true;
  for (; page <= maxPages && before + collected.length < want; page++) {
    if (index.total && page > index.total) break;
    const kept = await keptPage(job, listKey, params, page);
    if (kept === null) { complete = false; break; } // ran out of lookups for this request
    if (kept.incomplete) contiguous = false;
    if (contiguous && index.counts.length === page - 1) { index.counts.push(kept.metas.length); changed = true; }
    if (kept.totalPages) index.total = kept.totalPages;
    collected.push(...kept.metas);
    if (page >= kept.totalPages) break;
  }
  if (changed) writePageIndex(env, ctx, listKey, index);
  const metas = collected.slice(Math.max(0, skip - before), Math.max(0, want - before));
  // Only cache a full answer for long; a partial one (lookups failed or ran out) is retried soon.
  // An empty answer says why (clients ignore the extra field).
  const why = metas.length ? {} : { reason: job.reason || (complete ? "no titles" : "incomplete"), failures: job.failures };
  return out({ metas, ...why }, metas.length && complete && !job.failures ? 900 : 120);
}

function pageIndexKey(listKey) {
  return listKey;
}

const PAGE_INDEX_MS = 6 * 3600 * 1000;

// Kept in D1 (the Cache API keeps nothing written by scheduled runs), refreshed every 6 hours.
async function readPageIndex(env, listKey) {
  try {
    await env.DB.prepare("CREATE TABLE IF NOT EXISTS catalog_index (list_key TEXT PRIMARY KEY, counts TEXT, total INTEGER, updated_at INTEGER)").run();
    const row = await env.DB.prepare("SELECT counts, total, updated_at FROM catalog_index WHERE list_key = ?").bind(listKey).first();
    if (row && Date.now() - row.updated_at < PAGE_INDEX_MS) {
      const counts = JSON.parse(row.counts || "[]");
      if (Array.isArray(counts)) return { counts, total: row.total || 0, at: row.updated_at };
    }
  } catch {}
  return { counts: [], total: 0, at: 0 };
}

function writePageIndex(env, ctx, listKey, index) {
  const at = index.at || Date.now();
  ctx.waitUntil(env.DB.prepare("INSERT OR REPLACE INTO catalog_index (list_key, counts, total, updated_at) VALUES (?, ?, ?, ?)")
    .bind(listKey, JSON.stringify(index.counts), index.total || 0, at).run().catch(() => {}));
}

const MAX_TMDB_PAGES = 500; // TMDB's limit: the whole catalog, 20 titles a page

/** One TMDB result page with the titles to keep, or null when this request can't finish it. */
async function keptPage(job, listKey, params, page) {
  const cache = caches.default;
  const key = new Request(`https://catalog-cache-v8.forbidden.invalid/${listKey}/${page}`);
  if (job.budget-- <= 0) return null;
  const hit = await cache.match(key);
  if (hit) { try { return await hit.json(); } catch {} }

  if (job.budget-- <= 0) return null;
  const { __trending, ...query } = params;
  const discover = new URL(__trending
    ? `https://api.themoviedb.org/3/trending/${job.kind}/${__trending}`
    : `https://api.themoviedb.org/3/discover/${job.kind}`);
  discover.search = new URLSearchParams(__trending
    ? { ...tmdbKeyParam(job.env), language: "en-US", page: String(page) }
    : { ...query, page: String(page) }).toString();
  const r = await fetch(discover.toString(), { headers: tmdbHeaders(job.env) });
  if (!r.ok) {
    let msg = "";
    try { msg = (await r.json()).status_message || ""; } catch {}
    job.reason = `tmdb discover ${r.status}${msg ? ": " + msg : ""}`;
    return null;
  }
  const data = await r.json();
  const results = (data.results || []).slice(0, PAGE);
  const totalPages = Math.min(data.total_pages || 0, 500);

  const failuresBefore = job.failures;
  const infos = await titleInfos(job, results.map((t) => t.id));
  if (infos === null) return null;
  // A title whose lookup failed (TMDB busy) isn't known yet: don't keep this page, try again later.
  const pageIncomplete = job.failures > failuresBefore;

  const metas = [];
  for (const t of results) {
    const info = infos.get(t.id);
    if (!info || !info.imdb) continue;
    if (job.age != null && !allowedForAge(info.cert, job.age)) continue;
    metas.push({
      id: info.imdb,
      type: job.type,
      name: t.title || t.name,
      poster: t.poster_path ? IMG + "w500" + t.poster_path : undefined,
      background: t.backdrop_path ? IMG + "w1280" + t.backdrop_path : undefined,
      description: t.overview || undefined,
      releaseInfo: (t.release_date || t.first_air_date || "").slice(0, 4) || undefined,
      genres: genreNames(t.genre_ids),
      certification: info.cert || undefined,
    });
  }
  const kept = { metas, totalPages };
  if (!pageIncomplete && job.budget-- > 0) {
    job.ctx.waitUntil(cache.put(key, new Response(JSON.stringify(kept), {
      headers: { "Cache-Control": "public, max-age=21600" },
    })));
  }
  return pageIncomplete ? { ...kept, incomplete: true } : kept;
}

const TITLE_KEEP_MS = 30 * 24 * 3600 * 1000;

/** Map tmdbId -> {imdb, cert} from D1, looking up the missing ones on TMDB (null if out of budget). */
async function titleInfos(job, ids) {
  const { env, ctx, kind } = job;
  const infos = new Map();
  if (!ids.length) return infos;
  if (env.DB) {
    job.budget--;
    try {
      const rows = await env.DB.prepare(
        `SELECT tmdb_id, imdb, cert, updated_at FROM titles WHERE kind = ? AND tmdb_id IN (${ids.map(() => "?").join(",")})`
      ).bind(kind, ...ids).all();
      const fresh = Date.now() - TITLE_KEEP_MS;
      for (const row of rows.results || []) {
        if (row.updated_at >= fresh) infos.set(row.tmdb_id, { imdb: row.imdb || null, cert: row.cert || "" });
      }
    } catch {}
  }
  const missing = ids.filter((id) => !infos.has(id));
  if (missing.length > job.budget - 2) { job.reason = `out of lookups (${missing.length} missing)`; return null; }
  job.budget -= missing.length;
  // A few at a time, so busy kids rows don't trip TMDB's rate limit.
  const looked = new Array(missing.length);
  let next = 0;
  await Promise.all(Array.from({ length: Math.min(6, missing.length) }, async () => {
    while (next < missing.length) {
      const i = next++;
      looked[i] = await lookupTitle(env, kind, missing[i]);
    }
  }));
  const found = looked.map((info, i) => [missing[i], info]);
  job.failures += looked.filter((info) => !info).length;
  const saves = [];
  const ratingSaves = [];
  const now = Date.now();
  for (const [id, info] of found) {
    if (!info) continue;
    infos.set(id, info);
    if (env.DB) {
      saves.push(env.DB.prepare(
        "INSERT INTO titles (kind, tmdb_id, imdb, cert, updated_at) VALUES (?, ?, ?, ?, ?) " +
        "ON CONFLICT(kind, tmdb_id) DO UPDATE SET imdb = excluded.imdb, cert = excluded.cert, updated_at = excluded.updated_at"
      ).bind(kind, id, info.imdb, info.cert, now));
      // Also answers /api/ratings for kids rows from other addons.
      if (info.imdb) ratingSaves.push(env.DB.prepare(
        "INSERT INTO ratings (id, rating, updated_at) VALUES (?, ?, ?) " +
        "ON CONFLICT(id) DO UPDATE SET rating = excluded.rating, updated_at = excluded.updated_at"
      ).bind(info.imdb, info.cert, now));
    }
  }
  if (saves.length) {
    job.budget--;
    ctx.waitUntil(env.DB.batch([...saves, ...ratingSaves]).catch(() => {}));
  }
  return infos;
}

const MOVIE_RELEASE_ORDER = [3, 2, 4, 5, 6, 1]; // theatrical first

/** {imdb, cert}: cert is the title's US rating the kids filter understands, or "" if none. */
async function lookupTitle(env, kind, tmdbId) {
  const append = kind === "movie" ? "external_ids,release_dates" : "external_ids,content_ratings";
  let j;
  try {
    const q = new URLSearchParams({ ...tmdbKeyParam(env), append_to_response: append });
    const r = await fetch(`https://api.themoviedb.org/3/${kind}/${tmdbId}?${q}`, { headers: tmdbHeaders(env) });
    if (!r.ok) return null;
    j = await r.json();
  } catch { return null; }
  const imdb = (j.external_ids && j.external_ids.imdb_id) || j.imdb_id || null;
  let cert = "";
  if (kind === "movie") {
    const us = ((j.release_dates && j.release_dates.results) || []).find((x) => x.iso_3166_1 === "US");
    const dates = ((us && us.release_dates) || [])
      .map((d) => ({ type: d.type, cert: (d.certification || "").trim().toUpperCase() }))
      .filter((d) => RATING_AGE[d.cert] !== undefined)
      .sort((a, b) => MOVIE_RELEASE_ORDER.indexOf(a.type) - MOVIE_RELEASE_ORDER.indexOf(b.type));
    cert = dates.length ? dates[0].cert : "";
  } else {
    const us = ((j.content_ratings && j.content_ratings.results) || []).find((x) => x.iso_3166_1 === "US");
    const rating = ((us && us.rating) || "").trim().toUpperCase();
    cert = RATING_AGE[rating] !== undefined ? rating : "";
  }
  return { imdb, cert };
}

function out(data, maxAge, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Access-Control-Allow-Origin": "*",
      "Cache-Control": maxAge ? `public, max-age=${maxAge}` : "no-store",
    },
  });
}


/** TMDB accepts a v3 API key as ?api_key= or a v4 read access token (eyJ…) as a Bearer header. */
function tmdbKey(env) { return String(env.TMDB_API_KEY || "").trim(); }
function tmdbKeyParam(env) { const k = tmdbKey(env); return k.startsWith("eyJ") ? {} : { api_key: k }; }
function tmdbHeaders(env) { const k = tmdbKey(env); return k.startsWith("eyJ") ? { Authorization: "Bearer " + k, Accept: "application/json" } : { Accept: "application/json" }; }

// ---------------------------------------------------------------------------------------------
// Kids Home rows (catalog ids fvk-<row>-<type>). Kids profiles show only these rows; grown-up
// profiles never do. Each row is built ahead of time for every age group by a scheduled job
// (kidsBuildTick, every minute) and kept in D1, so a kids Home page opens full: up to
// KIDS_TARGET posters per row, all rated for the age group. While a list is still being built
// for the first time, the row falls back to building its first page on request.
// ---------------------------------------------------------------------------------------------

const KIDS_AGES = [3, 5, 8, 11];
const KIDS_TARGET = 500;        // posters kept per row
const KIDS_MAX_PAGES = 60;      // TMDB pages looked at per row
const KIDS_PAGE = 100;          // posters per request (apps page with skip)
const KIDS_REFRESH_MS = 12 * 3600 * 1000;
const KIDS_MOVIE_GENRES = "10751|16";
const KIDS_SERIES_GENRES = "10762|10751|16";
const KIDS_NEVER = "27,53,80,10752"; // horror, thriller, crime, war

// Order = order on the kids Home page. `ages` limits a row to some age groups; `months`
// (0 = January) to part of the year. `kw` = TMDB keyword names, looked up once and cached.
const KM = KIDS_MOVIE_GENRES;
const KS = KIDS_SERIES_GENRES;
const OLDER = [8, 11];
const svc = (provider) => ({ with_watch_providers: provider, watch_region: "US", with_watch_monetization_types: "flatrate" });
const KIDS_ROWS = [
  { id: "popular", type: "movie", name: "Popular", p: () => ({ with_genres: KM }) },
  { id: "popular", type: "series", name: "Popular", p: () => ({ with_genres: KS }) },
  { id: "episodes", type: "series", name: "New Episodes This Week",
    p: () => ({ with_genres: KS, "air_date.gte": daysAgo(7), "air_date.lte": daysAgo(0) }) },
  { id: "new", type: "movie", name: "New This Year",
    p: () => ({ with_genres: KM, "primary_release_date.gte": daysAgo(365), "primary_release_date.lte": daysAgo(0), "vote_count.gte": "5" }) },
  { id: "new", type: "series", name: "New This Year",
    p: () => ({ with_genres: KS, "first_air_date.gte": daysAgo(365), "first_air_date.lte": daysAgo(0) }) },
  { id: "christmas", type: "movie", name: "Christmas & Holidays", months: [10, 11], kw: ["christmas", "holiday"], p: () => ({}) },
  { id: "christmas", type: "series", name: "Christmas & Holidays", months: [10, 11], kw: ["christmas", "holiday"], p: () => ({}) },
  { id: "preschool", type: "series", name: "Preschool Favorites", ages: [3, 5],
    p: () => ({ with_genres: "10762|16", certification: "TV-Y" }) },
  // Kids titles on each streaming service.
  { id: "netflix", type: "movie", name: "Kids on Netflix", p: () => ({ with_genres: KM, ...svc("8") }) },
  { id: "netflix", type: "series", name: "Kids on Netflix", p: () => ({ with_genres: KS, ...svc("8") }) },
  { id: "disneyplus", type: "movie", name: "Kids on Disney+", p: () => ({ with_genres: KM, ...svc("337") }) },
  { id: "disneyplus", type: "series", name: "Kids on Disney+", p: () => ({ with_genres: KS, ...svc("337") }) },
  { id: "prime", type: "movie", name: "Kids on Prime Video", p: () => ({ with_genres: KM, ...svc("9") }) },
  { id: "prime", type: "series", name: "Kids on Prime Video", p: () => ({ with_genres: KS, ...svc("9") }) },
  { id: "paramount", type: "movie", name: "Kids on Paramount+", p: () => ({ with_genres: KM, ...svc("2303|2616") }) },
  { id: "paramount", type: "series", name: "Kids on Paramount+", p: () => ({ with_genres: KS, ...svc("2303|2616") }) },
  { id: "peacock", type: "movie", name: "Kids on Peacock", p: () => ({ with_genres: KM, ...svc("386|387") }) },
  { id: "peacock", type: "series", name: "Kids on Peacock", p: () => ({ with_genres: KS, ...svc("386|387") }) },
  { id: "max", type: "movie", name: "Kids on Max", p: () => ({ with_genres: KM, ...svc("1899|384") }) },
  { id: "max", type: "series", name: "Kids on Max", p: () => ({ with_genres: KS, ...svc("1899|384") }) },
  { id: "animated", type: "movie", name: "Animated", p: () => ({ with_genres: "16" }) },
  { id: "cartoons", type: "series", name: "Cartoons", p: () => ({ with_genres: "16" }) },
  { id: "family", type: "movie", name: "Family Movie Night", p: () => ({ with_genres: "10751" }) },
  { id: "top", type: "movie", name: "Top Rated",
    p: () => ({ with_genres: KM, sort_by: "vote_average.desc", "vote_count.gte": "300" }) },
  { id: "top", type: "series", name: "Top Rated",
    p: () => ({ with_genres: KS, sort_by: "vote_average.desc", "vote_count.gte": "50" }) },
  // Kids channels (shows that first aired there). Network ids are looked up on TMDB by name from a
  // show known to air there (kidsNetworkIds); `id` is only used if that lookup finds nothing.
  { id: "nickelodeon", type: "series", name: "Nickelodeon", net: { names: ["Nickelodeon"], anchors: ["SpongeBob SquarePants", "The Loud House"], id: "13" } },
  { id: "nickjr", type: "series", name: "Nick Jr.", net: { names: ["Nick Jr.", "Nick Jr"], anchors: ["Team Umizoomi", "Bubble Guppies", "Blaze and the Monster Machines"], id: "35" } },
  { id: "nicktoons", type: "series", name: "Nicktoons", net: { names: ["Nicktoons"], anchors: ["Wild Grinders", "Robot and Monster", "Kappa Mikey"] } },
  { id: "noggin", type: "series", name: "Noggin", net: { names: ["Noggin"], anchors: ["Oobi", "Jack's Big Music Show", "Pinky Dinky Doo"] } },
  { id: "disneychannel", type: "series", name: "Disney Channel", net: { names: ["Disney Channel"], anchors: ["Hannah Montana", "Phineas and Ferb"], id: "54" } },
  { id: "disneyjunior", type: "series", name: "Disney Junior", net: { names: ["Disney Junior"], anchors: ["Doc McStuffins", "Sofia the First", "Mickey Mouse Funhouse"], id: "281" } },
  { id: "disneyxd", type: "series", name: "Disney XD", net: { names: ["Disney XD"], anchors: ["Star Wars Rebels", "Kickin' It", "Lab Rats"] } },
  { id: "cartoonnetwork", type: "series", name: "Cartoon Network", net: { names: ["Cartoon Network"], anchors: ["Adventure Time", "The Amazing World of Gumball"], id: "56" } },
  { id: "boomerang", type: "series", name: "Boomerang", net: { names: ["Boomerang"], anchors: ["Bunnicula", "New Looney Tunes", "Scooby-Doo and Guess Who?"] } },
  { id: "pbskids", type: "series", name: "PBS Kids", net: { names: ["PBS Kids", "PBS KIDS"], anchors: ["Daniel Tiger's Neighborhood", "Wild Kratts", "Molly of Denali"], id: "14" }, p: () => ({ with_genres: KS }) },
  { id: "universalkids", type: "series", name: "Universal Kids & Sprout", net: { names: ["Universal Kids", "Sprout", "PBS Kids Sprout"], anchors: ["Top Chef Junior", "The Chica Show", "Nina's World", "Floogals"] } },
  { id: "discoveryfamily", type: "series", name: "Discovery Family & The Hub", net: { names: ["Discovery Family", "Hub Network", "The Hub", "Discovery Kids"], anchors: ["My Little Pony: Friendship Is Magic", "Littlest Pet Shop", "Transformers: Rescue Bots"] } },
  { id: "cbeebies", type: "series", name: "CBeebies", net: { names: ["CBeebies"], anchors: ["Hey Duggee", "In the Night Garden", "Teletubbies"] } },
  { id: "foxkids", type: "series", name: "Fox Kids", net: { names: ["Fox Kids", "FOX Kids"], anchors: ["Mighty Morphin Power Rangers", "X-Men", "Goosebumps", "Bobby's World"] } },
  { id: "kidswb", type: "series", name: "Kids' WB", net: { names: ["Kids' WB", "Kids WB", "The WB"], anchors: ["Batman Beyond", "Static Shock", "Jackie Chan Adventures", "Xiaolin Showdown"] }, p: () => ({ with_genres: "16" }) },
  { id: "superheroes", type: "movie", name: "Superheroes", ages: OLDER, p: () => ({ with_keywords: "9715" }) },
  { id: "superheroes", type: "series", name: "Superheroes", ages: OLDER, p: () => ({ with_keywords: "9715" }) },
  { id: "teamups", type: "movie", name: "Superhero Team-Ups", ages: OLDER, kw: ["superhero team"], p: () => ({}) },
  { id: "adventure", type: "movie", name: "Adventures", p: () => ({ with_genres: "12" }) },
  { id: "adventure", type: "series", name: "Adventures", p: () => ({ with_genres: "10759" }) },
  { id: "action", type: "movie", name: "Action", ages: [11], p: () => ({ with_genres: "28" }) },
  { id: "funny", type: "movie", name: "Funny Stuff", p: () => ({ with_genres: "35" }) },
  { id: "funny", type: "series", name: "Funny Stuff", p: () => ({ with_genres: "35" }) },
  { id: "magic", type: "movie", name: "Fantasy & Magic", p: () => ({ with_genres: "14" }) },
  { id: "magic", type: "series", name: "Fantasy & Magic", p: () => ({ with_genres: "10765" }) },
  { id: "music", type: "movie", name: "Music & Sing-Along", p: () => ({ with_genres: "10402" }) },
  // Themes.
  { id: "animals", type: "movie", name: "Animals", kw: ["animal", "talking animal", "pets"], p: () => ({}) },
  { id: "animals", type: "series", name: "Animals", kw: ["animal", "talking animal", "pets"], p: () => ({}) },
  { id: "dinosaurs", type: "movie", name: "Dinosaurs", kw: ["dinosaur"], p: () => ({}) },
  { id: "dinosaurs", type: "series", name: "Dinosaurs", kw: ["dinosaur"], p: () => ({}) },
  { id: "princess", type: "movie", name: "Princesses & Fairy Tales", kw: ["princess", "fairy tale"], p: () => ({}) },
  { id: "princess", type: "series", name: "Princesses & Fairy Tales", kw: ["princess", "fairy tale"], p: () => ({}) },
  { id: "space", type: "movie", name: "Space", kw: ["outer space", "space travel", "astronaut"], p: () => ({}) },
  { id: "space", type: "series", name: "Space", kw: ["outer space", "space travel", "astronaut"], p: () => ({}) },
  { id: "sports", type: "movie", name: "Sports", kw: ["sports", "soccer", "basketball", "baseball"], p: () => ({}) },
  { id: "books", type: "movie", name: "Based on a Book", kw: ["based on children's book", "based on novel or book"], p: () => ({}) },
  { id: "toys", type: "movie", name: "LEGO & Toys", kw: ["lego", "toy", "based on toy"], p: () => ({}) },
  { id: "toys", type: "series", name: "LEGO & Toys", kw: ["lego", "toy", "based on toy"], p: () => ({}) },
  { id: "games", type: "movie", name: "Video Game Worlds", kw: ["based on video game", "video game"], p: () => ({}) },
  { id: "games", type: "series", name: "Video Game Worlds", kw: ["based on video game", "video game"], p: () => ({}) },
  // Throwbacks.
  { id: "classic", type: "movie", name: "Classic Cartoons",
    p: () => ({ with_genres: "16", "primary_release_date.lte": "1999-12-31", sort_by: "vote_count.desc" }) },
  { id: "classic", type: "series", name: "Classic Cartoons",
    p: () => ({ with_genres: "16", "first_air_date.lte": "1999-12-31", sort_by: "vote_count.desc" }) },
  { id: "twothousands", type: "movie", name: "2000s Favorites",
    p: () => ({ with_genres: KM, "primary_release_date.gte": "2000-01-01", "primary_release_date.lte": "2009-12-31", sort_by: "vote_count.desc" }) },
  { id: "twothousands", type: "series", name: "2000s Favorites",
    p: () => ({ with_genres: KS, "first_air_date.gte": "2000-01-01", "first_air_date.lte": "2009-12-31", sort_by: "vote_count.desc" }) },
  // Older kids.
  { id: "anime", type: "movie", name: "Anime", ages: OLDER, p: () => ({ with_genres: "16", with_original_language: "ja" }) },
  { id: "anime", type: "series", name: "Anime", ages: OLDER, p: () => ({ with_genres: "16", with_original_language: "ja" }) },
  { id: "mystery", type: "movie", name: "Mystery & Spooky", ages: OLDER, p: () => ({ with_genres: "9648" }) },
  { id: "mystery", type: "series", name: "Mystery & Spooky", ages: OLDER, p: () => ({ with_genres: "9648" }) },
  { id: "liveaction", type: "series", name: "Live-Action Shows", ages: OLDER,
    p: () => ({ with_genres: KS, without_genres: KIDS_NEVER + ",16" }) },
  { id: "scifi", type: "movie", name: "Sci-Fi Adventures", ages: OLDER, p: () => ({ with_genres: "878" }) },
  { id: "scifi", type: "series", name: "Sci-Fi Adventures", ages: OLDER, p: () => ({ with_genres: "10765" }) },
];

function kidsRow(catalogId, type) {
  return KIDS_ROWS.find((r) => catalogId === `fvk-${r.id}-${r.type}` && r.type === type) || null;
}

function kidsRowAllowed(row, age) {
  if (row.ages && !row.ages.includes(age)) return false;
  if (row.months && !row.months.includes(new Date().getUTCMonth())) return false;
  return true;
}

/** TMDB keyword names -> "id|id|…" (looked up on TMDB once, kept in D1 kids_keywords). */
async function kidsKeywordIds(env, names) {
  const ids = [];
  for (const name of names) {
    let hit = null;
    try { hit = await env.DB.prepare("SELECT ids FROM kids_keywords WHERE name = ?").bind(name).first(); } catch {}
    if (hit) { if (hit.ids) ids.push(hit.ids); continue; }
    const q = new URLSearchParams({ ...tmdbKeyParam(env), query: name });
    const r = await fetch(`https://api.themoviedb.org/3/search/keyword?${q}`, { headers: tmdbHeaders(env) });
    if (!r.ok) throw new Error(`keyword ${r.status}`);
    const found = ((await r.json()).results || []).filter((k) => (k.name || "").toLowerCase() === name.toLowerCase()).map((k) => k.id);
    const joined = found.join("|");
    await env.DB.prepare("INSERT OR REPLACE INTO kids_keywords (name, ids) VALUES (?, ?)").bind(name, joined).run();
    if (joined) ids.push(joined);
  }
  return ids.join("|");
}

/**
 * TMDB network ids for a kids channel row ("id|id"), found by name from the networks of shows known
 * to air there (TMDB has no network search). Looked up once, kept in D1 kids_keywords as "net:<name>".
 */
async function kidsNetworkIds(env, net) {
  const cacheKey = `net:${net.names[0]}`;
  let hit = null;
  try { hit = await env.DB.prepare("SELECT ids FROM kids_keywords WHERE name = ?").bind(cacheKey).first(); } catch {}
  if (hit) return hit.ids || net.id || "";
  const want = new Set(net.names.map((n) => n.toLowerCase()));
  const found = new Set();
  for (const anchor of net.anchors) {
    const q = new URLSearchParams({ ...tmdbKeyParam(env), query: anchor });
    const r = await fetch(`https://api.themoviedb.org/3/search/tv?${q}`, { headers: tmdbHeaders(env) });
    if (!r.ok) throw new Error(`network search ${r.status}`);
    const show = ((await r.json()).results || [])[0];
    if (!show) continue;
    const d = await fetch(`https://api.themoviedb.org/3/tv/${show.id}?${new URLSearchParams(tmdbKeyParam(env))}`, { headers: tmdbHeaders(env) });
    if (!d.ok) throw new Error(`network show ${d.status}`);
    for (const n of (await d.json()).networks || []) if (want.has((n.name || "").toLowerCase())) found.add(String(n.id));
  }
  const ids = [...found].join("|");
  await env.DB.prepare("INSERT OR REPLACE INTO kids_keywords (name, ids) VALUES (?, ?)").bind(cacheKey, ids).run();
  return ids || net.id || "";
}

/** TMDB discover parameters for a kids row and age group (always age-limited). */
async function kidsParams(env, row, age) {
  const params = {
    ...tmdbKeyParam(env),
    sort_by: "popularity.desc",
    include_adult: "false",
    language: "en-US",
    without_genres: KIDS_NEVER,
    certification_country: "US",
    certification: ratingsForAge(row.type, age).join("|"),
    ...(row.p ? row.p() : {}),
  };
  if (row.net) {
    const ids = await kidsNetworkIds(env, row.net);
    if (!ids) return null; // network not found on TMDB: an empty row
    params.with_networks = ids;
  }
  if (row.kw) {
    const kw = await kidsKeywordIds(env, row.kw);
    if (!kw) return null; // no such keywords on TMDB: an empty row
    params.with_keywords = kw;
  }
  return params;
}

function kidsKey(row, age) {
  return `${row.id}-${row.type}-${age}`;
}

function kidsManifestCatalogs() {
  return KIDS_ROWS.map((r) => ({
    type: r.type,
    id: `fvk-${r.id}-${r.type}`,
    name: r.name,
    extra: [{ name: "age" }, { name: "skip" }],
    extraSupported: ["age", "skip"],
  }));
}

async function ensureKidsTable(env) {
  await env.DB.batch([
    env.DB.prepare("CREATE TABLE IF NOT EXISTS kids_lists (key TEXT PRIMARY KEY, metas TEXT, building TEXT, built_at INTEGER, updated_at INTEGER)"),
    env.DB.prepare("CREATE TABLE IF NOT EXISTS kids_keywords (name TEXT PRIMARY KEY, ids TEXT)"),
  ]);
}

/** A kids row request: the pre-built list, or (until it exists) its first page built now. */
async function handleKidsCatalog(env, ctx, type, catalogId, extraStr) {
  const row = kidsRow(catalogId, type);
  if (!row) return out({ metas: [] }, 3600);
  const extra = new URLSearchParams(extraStr ? decodeURIComponent(extraStr) : "");
  const skip = Math.max(0, parseInt(extra.get("skip") || "0", 10) || 0);
  const ageStr = extra.get("age");
  const age = ageStr != null && /^\d{1,2}$/.test(ageStr) ? ageGroup(parseInt(ageStr, 10)) : 11;
  if (!kidsRowAllowed(row, age)) return out({ metas: [] }, 3600);

  if (env.DB) {
    try {
      const hit = await env.DB.prepare("SELECT metas FROM kids_lists WHERE key = ?").bind(kidsKey(row, age)).first();
      const metas = hit && hit.metas ? JSON.parse(hit.metas) : null;
      if (metas) return out({ metas: metas.slice(skip, skip + KIDS_PAGE) }, 1800);
    } catch {}
  }
  // Not built yet: build what fits in this request (the scheduled job fills in the rest).
  if (!env.TMDB_API_KEY) return out({ metas: [] }, 60);
  const job = { env, ctx, kind: type === "movie" ? "movie" : "tv", type, age, budget: 40, failures: 0 };
  const params = await kidsParams(env, row, age);
  if (!params) return out({ metas: [] }, 3600);
  const listKey = `fvk-${kidsKey(row, age)}`;
  const want = skip + PAGE;
  const collected = [];
  for (let page = 1; page <= KIDS_MAX_PAGES && collected.length < want; page++) {
    const kept = await keptPage(job, listKey, params, page);
    if (kept === null) break;
    collected.push(...kept.metas);
    if (page >= kept.totalPages) break;
  }
  const metas = collected.slice(skip, want);
  const why = metas.length ? {} : { reason: job.reason || "building", failures: job.failures };
  return out({ metas, ...why }, 120);
}

/**
 * Scheduled job: builds the kids lists a little at a time (a request can only make ~50 outside
 * calls). Unbuilt lists first, then lists older than KIDS_REFRESH_MS; a list being rebuilt keeps
 * serving its old posters until the new copy is complete.
 */
export async function kidsBuildTick(env, ctx, shard = 0, shards = 1) {
  if (!env.DB || !env.TMDB_API_KEY) return;
  await ensureKidsTable(env);
  const all = [];
  for (const row of KIDS_ROWS) for (const age of KIDS_AGES) {
    const key = kidsKey(row, age);
    if (kidsRowAllowed(row, age) && kidsShard(key, shards) === shard) all.push({ row, age, key });
  }
  const state = new Map();
  const rows = await env.DB.prepare("SELECT key, built_at, building IS NOT NULL AS busy FROM kids_lists").all();
  for (const r of rows.results || []) state.set(r.key, r);
  const now = Date.now();
  const todo = all
    .map((l) => ({ ...l, s: state.get(l.key) }))
    .filter((l) => !l.s || l.s.busy || !l.s.built_at || now - l.s.built_at > KIDS_REFRESH_MS)
    .sort((a, b) => {
      const rank = (l) => (l.s && l.s.busy ? 0 : !l.s || !l.s.built_at ? 1 : 2);
      return rank(a) - rank(b) || ((a.s && a.s.built_at) || 0) - ((b.s && b.s.built_at) || 0);
    });
  const job = { env, ctx, budget: 40, failures: 0 };
  for (const list of todo) {
    if (job.budget < 6) break;
    const done = await kidsBuildSome(job, list);
    if (!done) break; // ran out of calls part-way: carry on next minute
  }
}

/** Which of the scheduled runs builds a list (several run side by side, each on its own lists). */
function kidsShard(key, shards) {
  let h = 0;
  for (let i = 0; i < key.length; i++) h = (h * 31 + key.charCodeAt(i)) >>> 0;
  return h % shards;
}

/** Works on one list until it's finished (true) or this run is out of calls (false). */
async function kidsBuildSome(job, { row, age, key }) {
  const { env } = job;
  job.budget--;
  const cur = await env.DB.prepare("SELECT building FROM kids_lists WHERE key = ?").bind(key).first();
  let b = cur && cur.building ? JSON.parse(cur.building) : { page: 1, metas: [], totalPages: 1, seen: [] };
  const seen = new Set(b.seen || []);
  job.budget -= (row.kw ? row.kw.length : 0) + (row.net ? 2 * row.net.anchors.length : 0);
  const params = await kidsParams(env, row, age);
  const kind = row.type === "movie" ? "movie" : "tv";
  let finished = !params; // no keywords found: store an empty row
  if (!params) b = { page: 1, metas: [], totalPages: 0, seen: [] };
  while (!finished && job.budget > 4) {
    if (b.metas.length >= KIDS_TARGET || b.page > Math.min(KIDS_MAX_PAGES, b.totalPages)) { finished = true; break; }
    const page = await kidsPage({ ...job, kind, type: row.type, age }, params, b.page, job);
    if (page === null) break;
    for (const m of page.metas) if (!seen.has(m.id)) { seen.add(m.id); b.metas.push(m); }
    b.totalPages = page.totalPages;
    b.page++;
  }
  job.budget--;
  if (finished) {
    await env.DB.prepare(
      "INSERT INTO kids_lists (key, metas, building, built_at, updated_at) VALUES (?, ?, NULL, ?, ?) " +
      "ON CONFLICT(key) DO UPDATE SET metas = excluded.metas, building = NULL, built_at = excluded.built_at, updated_at = excluded.updated_at"
    ).bind(key, JSON.stringify(b.metas.slice(0, KIDS_TARGET)), Date.now(), Date.now()).run();
    return true;
  }
  b.seen = [...seen];
  await env.DB.prepare(
    "INSERT INTO kids_lists (key, metas, building, built_at, updated_at) VALUES (?, NULL, ?, NULL, ?) " +
    "ON CONFLICT(key) DO UPDATE SET building = excluded.building, updated_at = excluded.updated_at"
  ).bind(key, JSON.stringify(b), Date.now()).run();
  return false;
}

/** One TMDB page for the builder (no page cache), or null when this run is out of calls. */
async function kidsPage(pageJob, params, page, shared) {
  if (shared.budget-- <= 0) return null;
  const discover = new URL(`https://api.themoviedb.org/3/discover/${pageJob.kind}`);
  discover.search = new URLSearchParams({ ...params, page: String(page) }).toString();
  const r = await fetch(discover.toString(), { headers: tmdbHeaders(pageJob.env) });
  if (!r.ok) return null;
  const data = await r.json();
  const results = (data.results || []).slice(0, PAGE);
  const totalPages = Math.min(data.total_pages || 0, 500);
  // titleInfos spends from the shared budget.
  const infoJob = { env: pageJob.env, ctx: pageJob.ctx, kind: pageJob.kind, get budget() { return shared.budget; }, set budget(v) { shared.budget = v; }, failures: 0 };
  const infos = await titleInfos(infoJob, results.map((t) => t.id));
  if (infos === null || infoJob.failures) return null; // try this page again next run
  const metas = [];
  for (const t of results) {
    const info = infos.get(t.id);
    if (!info || !info.imdb) continue;
    if (!allowedForAge(info.cert, pageJob.age)) continue;
    if (!t.poster_path) continue;
    metas.push({
      id: info.imdb,
      type: pageJob.type,
      name: t.title || t.name,
      poster: IMG + "w500" + t.poster_path,
      background: t.backdrop_path ? IMG + "w1280" + t.backdrop_path : undefined,
      description: t.overview || undefined,
      releaseInfo: (t.release_date || t.first_air_date || "").slice(0, 4) || undefined,
      genres: genreNames(t.genre_ids),
      certification: info.cert || undefined,
    });
  }
  return { metas, totalPages };
}

/** /catalogs/kids-status.json: how far the kids lists are built (no personal data). */
async function kidsStatus(env) {
  const total = KIDS_ROWS.reduce((n, r) => n + KIDS_AGES.filter((a) => kidsRowAllowed(r, a)).length, 0);
  try {
    await ensureKidsTable(env);
    const r = await env.DB.prepare(
      "SELECT COUNT(*) AS built, MIN(built_at) AS oldest, SUM(CASE WHEN building IS NOT NULL THEN 1 ELSE 0 END) AS building FROM kids_lists WHERE metas IS NOT NULL"
    ).first();
    const sizes = await env.DB.prepare("SELECT key, json_array_length(metas) AS n FROM kids_lists WHERE metas IS NOT NULL ORDER BY key").all();
    return out({ lists: total, built: r.built, rebuilding: r.building, oldestBuiltAt: r.oldest, sizes: Object.fromEntries((sizes.results || []).map((x) => [x.key, x.n])) }, 0);
  } catch (e) {
    return out({ lists: total, built: 0, error: String(e).slice(0, 200) }, 0);
  }
}

// ---------- background building of the streaming-service lists ----------
// Every streaming list (all genres) is built out page by page in the background, so the whole
// catalog is there when someone scrolls deep, and it's rebuilt as the 6-hour page cache expires.
const WARM_LISTS = [...SERVICES.map((s) => s.id), "netflixkids"]
  .flatMap((id) => [`fv-${id}-movie`, `fv-${id}-series`]);

export async function warmServiceLists(env, ctx, shard, shards) {
  if (!env.TMDB_API_KEY) return "no key";
  const minute = Math.floor(Date.now() / 60000);
  const list = WARM_LISTS[(Math.floor(minute / 2) * shards + shard) % WARM_LISTS.length];
  const type = list.endsWith("-movie") ? "movie" : "series";
  const index = await readPageIndex(env, `${list}/all/any`);
  if (index.total && index.counts.length >= Math.min(index.total, MAX_TMDB_PAGES)) return `${list} complete`;
  const skip = index.counts.reduce((a, b) => a + b, 0);
  const url = new URL(`https://forbiddentv.com/catalogs/catalog/${type}/${list}/skip=${skip}.json`);
  await handleCatalogs(new Request(url), env, ctx, url);
  return `${list} from ${skip}`;
}
