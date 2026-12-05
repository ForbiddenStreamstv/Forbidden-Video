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
  { id: "nickelodeon", name: "Nickelodeon", series: { with_networks: "13" }, movie: { with_companies: "2348" } },
  { id: "nickjr", name: "Nick Jr.", series: { with_networks: "35" } },
  { id: "disneychannel", name: "Disney Channel", series: { with_networks: "54" } },
  { id: "disneyjunior", name: "Disney Junior", series: { with_networks: "281" } },
  { id: "disneyxd", name: "Disney XD", series: { with_networks: "44" } },
  { id: "cartoonnetwork", name: "Cartoon Network", series: { with_networks: "56" } },
  { id: "disneymovies", name: "Disney Movies", movie: { with_companies: "2" } },
  { id: "pixar", name: "Pixar", movie: { with_companies: "3" } },
  { id: "dreamworks", name: "DreamWorks Animation", movie: { with_companies: "521" }, series: { with_companies: "42141" } },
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

// Kids profiles send their age; only titles rated for that age are listed (US ratings).
const RATING_AGES = {
  movie: { G: 0, PG: 8, "PG-13": 13, R: 17, "NC-17": 18 },
  series: { "TV-Y": 0, "TV-G": 0, "TV-Y7": 7, "TV-PG": 8, "TV-14": 14, "TV-MA": 17 },
};

function ratingsForAge(type, age) {
  return Object.entries(RATING_AGES[type]).filter(([, min]) => min <= age).map(([r]) => r);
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
  // Not in the manifest: kids profiles load these in place of other addons' catalogs.
  if (catalogId === `fv-popular-${type}`) return {};
  if (catalogId === `fv-top-${type}`) return { sort_by: "vote_average.desc", "vote_count.gte": "200" };
  return null;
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
  const page = Math.floor(skip / PAGE) + 1;
  const genreName = extra.get("genre") || "";
  const genreId = GENRES[type][genreName] || "";
  if (genreName && !genreId) return out({ metas: [] }, 3600);
  const ageStr = extra.get("age");
  const age = ageStr != null && /^\d{1,2}$/.test(ageStr) ? parseInt(ageStr, 10) : null;

  const cache = caches.default;
  const cacheKey = new Request(`https://catalog-cache-v5.forbidden.invalid/${catalogId}/${genreId || "all"}/${age == null ? "any" : "age" + age}/${page}`);
  const hit = await cache.match(cacheKey);
  if (hit) return hit;

  const kind = type === "movie" ? "movie" : "tv";
  const discover = new URL(`https://api.themoviedb.org/3/discover/${kind}`);
  const params = {
    api_key: env.TMDB_API_KEY,
    sort_by: "popularity.desc",
    include_adult: "false",
    language: "en-US",
    ...source,
    page: String(page),
  };
  if (genreId) params.with_genres = genreId;
  // Popular / top-rated lists for young kids: stick to kids, family and animated titles.
  if (age != null && age < 13 && !genreId && /^fv-(popular|top)-/.test(catalogId)) {
    params.with_genres = type === "movie" ? "10751|16" : "10762|10751|16";
  }
  if (age != null) {
    params.certification_country = "US";
    params.certification = ratingsForAge(type, age).join("|");
  }
  discover.search = new URLSearchParams(params).toString();
  const r = await fetch(discover.toString());
  if (!r.ok) return out({ metas: [] }, 60);
  const data = await r.json();

  // One TMDB call per title gives both the IMDb id and the US age rating (cached for a week).
  const metas = (await Promise.all((data.results || []).slice(0, PAGE).map(async (t) => {
    const info = await titleInfo(env, ctx, kind, t.id);
    if (!info || !info.imdb) return null;
    return {
      id: info.imdb,
      type,
      name: t.title || t.name,
      poster: t.poster_path ? IMG + "w500" + t.poster_path : undefined,
      background: t.backdrop_path ? IMG + "w1280" + t.backdrop_path : undefined,
      description: t.overview || undefined,
      releaseInfo: (t.release_date || t.first_air_date || "").slice(0, 4) || undefined,
      genres: genreNames(t.genre_ids),
      certification: info.cert === null ? undefined : info.cert,
    };
  }))).filter(Boolean);

  // Save the ratings so kids profiles get them from /api/ratings without any TMDB lookups.
  if (env.DB && metas.length) {
    const now = Date.now();
    const saves = metas.filter((x) => typeof x.certification === "string").map((x) => env.DB.prepare(
      "INSERT INTO ratings (id, rating, updated_at) VALUES (?, ?, ?) " +
      "ON CONFLICT(id) DO UPDATE SET rating = excluded.rating, updated_at = excluded.updated_at"
    ).bind(x.id, x.certification, now));
    if (saves.length) ctx.waitUntil(env.DB.batch(saves).catch(() => {}));
  }

  const res = out({ metas }, metas.length ? 43200 : 300);
  if (metas.length) ctx.waitUntil(cache.put(cacheKey, res.clone()));
  return res;
}

/** {imdb, cert}: cert is the US rating, "" when none exists, null when unknown. */
async function titleInfo(env, ctx, kind, tmdbId) {
  const cache = caches.default;
  const key = new Request(`https://title-cache-v1.forbidden.invalid/${kind}/${tmdbId}`);
  const hit = await cache.match(key);
  if (hit) { try { return await hit.json(); } catch {} }
  const append = kind === "movie" ? "external_ids,release_dates" : "external_ids,content_ratings";
  const r = await fetch(`https://api.themoviedb.org/3/${kind}/${tmdbId}?api_key=${env.TMDB_API_KEY}&append_to_response=${append}`);
  if (!r.ok) return null;
  const j = await r.json();
  const imdb = (j.external_ids && j.external_ids.imdb_id) || j.imdb_id || "";
  let cert = "";
  if (kind === "movie") {
    const us = ((j.release_dates && j.release_dates.results) || []).find((x) => x.iso_3166_1 === "US");
    cert = (us && (us.release_dates || []).map((d) => d.certification).find((c) => c)) || "";
  } else {
    const us = ((j.content_ratings && j.content_ratings.results) || []).find((x) => x.iso_3166_1 === "US");
    cert = (us && us.rating) || "";
  }
  const info = { imdb: imdb || null, cert };
  ctx.waitUntil(cache.put(key, new Response(JSON.stringify(info), { headers: { "Cache-Control": "public, max-age=604800" } })));
  return info;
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
