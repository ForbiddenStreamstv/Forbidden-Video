// Forbidden Video streaming-service catalogs: a small Stremio-style catalog addon served by the
// account website at /catalogs/manifest.json. Titles come from TMDB (what's streaming on each
// service in the US) and use IMDb ids, so stream addons like Torrentio work with them.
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

const PAGE = 20;
const IMG = "https://image.tmdb.org/t/p/";

export function catalogManifest() {
  const catalogs = [];
  for (const s of SERVICES) {
    catalogs.push({ type: "movie", id: `fv-${s.id}-movie`, name: s.name, extra: [{ name: "skip" }], extraSupported: ["skip"] });
    catalogs.push({ type: "series", id: `fv-${s.id}-series`, name: s.name, extra: [{ name: "skip" }], extraSupported: ["skip"] });
  }
  return {
    id: "com.forbiddenvideo.streaming",
    version: "1.0.0",
    name: "Streaming Services",
    description: "What's on Netflix, Disney+, Prime Video, HBO Max, Hulu, Paramount+, Apple TV+ and Peacock.",
    types: ["movie", "series"],
    resources: ["catalog"],
    idPrefixes: ["tt"],
    catalogs,
    behaviorHints: { configurable: false, configurationRequired: false },
  };
}

export async function handleCatalogs(request, env, ctx, url) {
  const path = url.pathname.replace(/^\/catalogs/, "");
  if (path === "/manifest.json") return out(catalogManifest(), 86400);

  // /catalog/{type}/{id}.json  or  /catalog/{type}/{id}/skip=40.json
  const m = /^\/catalog\/(movie|series)\/(fv-[a-z]+-(?:movie|series))(?:\/([^/]+))?\.json$/.exec(path);
  if (!m) return out({ error: "Not found" }, 0, 404);
  const [, type, catalogId, extraStr] = m;
  const service = SERVICES.find((s) => catalogId === `fv-${s.id}-${type}`);
  if (!service) return out({ metas: [] }, 3600);
  if (!env.TMDB_API_KEY) return out({ metas: [] }, 60);

  const extra = new URLSearchParams(extraStr ? decodeURIComponent(extraStr) : "");
  const skip = Math.max(0, parseInt(extra.get("skip") || "0", 10) || 0);
  const page = Math.floor(skip / PAGE) + 1;

  const cache = caches.default;
  const cacheKey = new Request(`https://catalog-cache-v2.forbidden.invalid/${catalogId}/${page}`);
  const hit = await cache.match(cacheKey);
  if (hit) return hit;

  const kind = type === "movie" ? "movie" : "tv";
  const discover = new URL(`https://api.themoviedb.org/3/discover/${kind}`);
  discover.search = new URLSearchParams({
    api_key: env.TMDB_API_KEY,
    with_watch_providers: String(service.provider),
    watch_region: "US",
    with_watch_monetization_types: "flatrate",
    sort_by: "popularity.desc",
    include_adult: "false",
    language: "en-US",
    page: String(page),
  }).toString();
  const r = await fetch(discover.toString());
  if (!r.ok) return out({ metas: [] }, 60);
  const data = await r.json();

  // TMDB ids -> IMDb ids (each cached separately for a week).
  const metas = (await Promise.all((data.results || []).slice(0, PAGE).map(async (t) => {
    const imdb = await imdbId(env, ctx, kind, t.id);
    if (!imdb) return null;
    return {
      id: imdb,
      type,
      name: t.title || t.name,
      poster: t.poster_path ? IMG + "w500" + t.poster_path : undefined,
      background: t.backdrop_path ? IMG + "w1280" + t.backdrop_path : undefined,
      description: t.overview || undefined,
      releaseInfo: (t.release_date || t.first_air_date || "").slice(0, 4) || undefined,
    };
  }))).filter(Boolean);

  const res = out({ metas }, metas.length ? 43200 : 300);
  if (metas.length) ctx.waitUntil(cache.put(cacheKey, res.clone()));
  return res;
}

async function imdbId(env, ctx, kind, tmdbId) {
  const cache = caches.default;
  const key = new Request(`https://imdb-cache.forbidden.invalid/${kind}/${tmdbId}`);
  const hit = await cache.match(key);
  if (hit) return (await hit.text()) || null;
  const r = await fetch(`https://api.themoviedb.org/3/${kind}/${tmdbId}/external_ids?api_key=${env.TMDB_API_KEY}`);
  if (!r.ok) return null;
  const id = (await r.json()).imdb_id || "";
  ctx.waitUntil(cache.put(key, new Response(id, { headers: { "Cache-Control": "public, max-age=604800" } })));
  return id || null;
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
