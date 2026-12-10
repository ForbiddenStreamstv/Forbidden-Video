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
  const catalogs = [];
  for (const s of SERVICES) {
    catalogs.push(entry("movie", `fv-${s.id}-movie`, s.name));
    catalogs.push(entry("series", `fv-${s.id}-series`, s.name));
  }
  for (const k of KIDS) {
    if (k.movie) catalogs.push(entry("movie", `fv-${k.id}-movie`, k.name));
    if (k.series) catalogs.push(entry("series", `fv-${k.id}-series`, k.name));
  }
  return {
    id: "com.forbiddenvideo.streaming",
    version: "1.1.0",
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

  // /catalog/{type}/{id}.json  or  /catalog/{type}/{id}/genre=Action&skip=40.json
  const m = /^\/catalog\/(movie|series)\/(fv-[a-z]+-(?:movie|series))(?:\/([^/]+))?\.json$/.exec(path);
  if (!m) return out({ error: "Not found" }, 0, 404);
  const [, type, catalogId, extraStr] = m;
  const source = sourceFor(catalogId, type);
  if (!source) return out({ metas: [] }, 3600);
  if (!env.TMDB_API_KEY) return out({ metas: [] }, 60);

  const extra = new URLSearchParams(extraStr ? decodeURIComponent(extraStr) : "");
  const skip = Math.max(0, parseInt(extra.get("skip") || "0", 10) || 0);
  // A year (Cinemeta's "New" row asks by year) isn't one of our genres: the list is already recent.
  const rawGenre = extra.get("genre") || "";
  const genreName = /^\d{4}$/.test(rawGenre) ? "" : rawGenre;
  const genreId = genreIdFor(type, genreName);
  if (genreId === null) return out({ metas: [] }, 3600);
  const ageStr = extra.get("age");
  const age = ageStr != null && /^\d{1,2}$/.test(ageStr) ? ageGroup(parseInt(ageStr, 10)) : null;

  const kind = type === "movie" ? "movie" : "tv";
  const params = {
    api_key: env.TMDB_API_KEY,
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
  const want = skip + PAGE;
  const collected = [];
  let complete = true;
  for (let page = 1; page <= MAX_TMDB_PAGES && collected.length < want; page++) {
    const kept = await keptPage(job, listKey, params, page);
    if (kept === null) { complete = false; break; } // ran out of lookups for this request
    collected.push(...kept.metas);
    if (page >= kept.totalPages) break;
  }
  const metas = collected.slice(skip, want);
  // Only cache a full answer for long; a partial one (lookups failed or ran out) is retried soon.
  // An empty answer says why (clients ignore the extra field).
  const why = metas.length ? {} : { reason: job.reason || (complete ? "no titles" : "incomplete"), failures: job.failures };
  return out({ metas, ...why }, metas.length && complete && !job.failures ? 43200 : 120);
}

const MAX_TMDB_PAGES = 60;

/** One TMDB result page with the titles to keep, or null when this request can't finish it. */
async function keptPage(job, listKey, params, page) {
  const cache = caches.default;
  const key = new Request(`https://catalog-cache-v8.forbidden.invalid/${listKey}/${page}`);
  if (job.budget-- <= 0) return null;
  const hit = await cache.match(key);
  if (hit) { try { return await hit.json(); } catch {} }

  if (job.budget-- <= 0) return null;
  const discover = new URL(`https://api.themoviedb.org/3/discover/${job.kind}`);
  discover.search = new URLSearchParams({ ...params, page: String(page) }).toString();
  const r = await fetch(discover.toString());
  if (!r.ok) { job.reason = `tmdb discover ${r.status}`; return null; }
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
      headers: { "Cache-Control": "public, max-age=43200" },
    })));
  }
  return kept;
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
    const r = await fetch(`https://api.themoviedb.org/3/${kind}/${tmdbId}?api_key=${env.TMDB_API_KEY}&append_to_response=${append}`);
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
