// Forbidden Posters addon (/posters/…): title details ("meta") and search for every account, in place of the
// BetterPosters catalog addon that used to supply them. Details come from Cinemeta (Stremio's own
// metadata service: description, cast, seasons and episodes); when Cinemeta doesn't know a title,
// they are built from TMDB. Posters on screen still come from /fvposter through the apps' poster
// setting. Search (movies and shows) comes from TMDB's whole database. Each answer is kept in
// Cloudflare's cache for 6 hours.

const HOURS6 = 86400; // (name kept) details and searches are kept a day now, was 6 hours
const IMG = "https://image.tmdb.org/t/p/";

export function postersManifest() {
  return {
    id: "com.forbiddenvideo.posters", version: "1.2.0", name: "Forbidden Posters", logo: "https://forbiddentv.com/icon.png",
    description: "Forbidden Video's own posters and title details on every screen: age rating, 4K, Dolby Vision / Atmos and score badges, in the look set at forbiddentv.com/owner/posters.",
    resources: ["catalog", { name: "meta", types: ["movie", "series"], idPrefixes: ["tt", "tmdb:"] }],
    types: ["movie", "series"], idPrefixes: ["tt", "tmdb:"],
    // Search only (a search is required, so these never show as Home or browse rows).
    catalogs: [
      { type: "movie", id: "fvsearch-movie", name: "Movies", extra: [{ name: "search", isRequired: true }], extraSupported: ["search"], extraRequired: ["search"] },
      { type: "series", id: "fvsearch-series", name: "Shows", extra: [{ name: "search", isRequired: true }], extraSupported: ["search"], extraRequired: ["search"] },
    ],
    behaviorHints: { configurable: false, configurationRequired: false },
  };
}

function out(data, maxAge) {
  return new Response(JSON.stringify(data), {
    headers: { "Content-Type": "application/json; charset=utf-8", "Access-Control-Allow-Origin": "*", "Cache-Control": maxAge ? `public, max-age=${maxAge}` : "no-store" },
  });
}

export async function handlePostersAddon(request, env, ctx, url) {
  if (url.pathname === "/posters/manifest.json") return out(postersManifest(), 3600);
  const c = /^\/posters\/catalog\/(movie|series)\/fvsearch-(?:movie|series)(?:\/([^/]+))?\.json$/.exec(url.pathname);
  if (c) return searchCatalog(env, ctx, c[1], c[2]);
  const m = /^\/posters\/meta\/(movie|series)\/([^/]+?)\.json$/.exec(url.pathname);
  if (!m) return out({ error: "Not found" }, 0);
  const type = m[1];
  const id = decodeURIComponent(m[2]);
  if (!/^(tt\d{3,10}|tmdb:\d{1,10})$/.test(id)) return out({ meta: null }, 300);
  const cache = caches.default;
  const key = new Request(`https://forbiddentv.com/posters-meta-cache/v2/${type}/${id}`);
  const hit = await cache.match(key);
  if (hit) return hit;

  let meta = null;
  // Full cast with photos and TMDB ids (the apps open an actor's page from these), fetched at the
  // same time as the details, not after them.
  const castBox = {};
  const castJob = addCast(env, type, id, castBox).catch(() => {});
  if (id.startsWith("tt")) meta = await cinemeta(type, id).catch(() => null);
  if (!meta) meta = await tmdbMeta(env, type, id).catch(() => null);
  if (!meta) return out({ meta: null }, 300);
  await castJob;
  if (castBox.app_extras) { meta.app_extras = { ...(meta.app_extras || {}), ...castBox.app_extras }; meta.cast = castBox.cast; }
  const res = out({ meta }, 3600);
  ctx.waitUntil(cache.put(key, new Response(JSON.stringify({ meta }), {
    headers: { "Content-Type": "application/json; charset=utf-8", "Access-Control-Allow-Origin": "*", "Cache-Control": `public, max-age=${HOURS6}` },
  })));
  return res;
}

async function cinemeta(type, id) {
  const r = await fetch(`https://v3-cinemeta.strem.io/meta/${type}/${id}.json`, { signal: AbortSignal.timeout(6000), cf: { cacheTtl: HOURS6, cacheEverything: true } });
  if (!r.ok) return null;
  const j = await r.json();
  const meta = j && j.meta;
  if (!meta || !meta.id || !meta.name) return null;
  return meta;
}

async function tmdb(env, path, params = {}) {
  const k = String(env.TMDB_API_KEY || "").trim();
  if (!k) throw new Error("no key");
  const u = new URL(`https://api.themoviedb.org/3${path}`);
  for (const [a, b] of Object.entries({ language: "en-US", ...params })) u.searchParams.set(a, b);
  if (!k.startsWith("eyJ")) u.searchParams.set("api_key", k);
  const r = await fetch(u.toString(), {
    headers: k.startsWith("eyJ") ? { Authorization: `Bearer ${k}`, Accept: "application/json" } : { Accept: "application/json" },
    cf: { cacheTtl: HOURS6, cacheEverything: true },
  });
  if (!r.ok) throw new Error(`TMDB ${r.status}`);
  return r.json();
}

async function tmdbMeta(env, type, id) {
  const kind = type === "movie" ? "movie" : "tv";
  let tmdbId = id.startsWith("tmdb:") ? id.slice(5) : null;
  if (!tmdbId) {
    const f = await tmdb(env, `/find/${id}`, { external_source: "imdb_id" });
    const hit = (kind === "movie" ? f.movie_results : f.tv_results)?.[0];
    if (!hit) return null;
    tmdbId = hit.id;
  }
  const d = await tmdb(env, `/${kind}/${tmdbId}`, { append_to_response: "credits,external_ids,videos" });
  const imdb = d.imdb_id || d.external_ids?.imdb_id || null;
  const metaId = id.startsWith("tt") ? id : (imdb || id);
  const meta = {
    id: metaId, imdb_id: imdb || undefined, type,
    name: d.title || d.name,
    poster: d.poster_path ? IMG + "w500" + d.poster_path : undefined,
    background: d.backdrop_path ? IMG + "original" + d.backdrop_path : undefined,
    description: d.overview || undefined,
    releaseInfo: (d.release_date || d.first_air_date || "").slice(0, 4) || undefined,
    released: d.release_date || d.first_air_date ? new Date(d.release_date || d.first_air_date).toISOString() : undefined,
    runtime: d.runtime ? `${d.runtime} min` : (d.episode_run_time && d.episode_run_time[0] ? `${d.episode_run_time[0]} min` : undefined),
    genres: (d.genres || []).map((g) => g.name),
    imdbRating: d.vote_average ? d.vote_average.toFixed(1) : undefined,
    cast: (d.credits?.cast || []).slice(0, 10).map((c) => c.name),
    director: (d.credits?.crew || []).filter((c) => c.job === "Director").map((c) => c.name).slice(0, 3),
    trailers: (d.videos?.results || []).filter((v) => v.site === "YouTube" && v.type === "Trailer").slice(0, 2).map((v) => ({ source: v.key, type: "Trailer" })),
  };
  if (type === "series") {
    const seasons = (d.seasons || []).filter((s) => s.season_number > 0).slice(0, 40);
    const videos = [];
    for (let i = 0; i < seasons.length; i += 8) {
      const batch = await Promise.all(seasons.slice(i, i + 8).map((s) => tmdb(env, `/tv/${tmdbId}/season/${s.season_number}`).catch(() => null)));
      for (const s of batch) {
        if (!s) continue;
        for (const e of s.episodes || []) {
          videos.push({
            id: `${metaId}:${e.season_number}:${e.episode_number}`, season: e.season_number, episode: e.episode_number,
            number: e.episode_number, name: e.name || `Episode ${e.episode_number}`, title: e.name || `Episode ${e.episode_number}`,
            overview: e.overview || undefined, description: e.overview || undefined,
            released: e.air_date ? new Date(e.air_date).toISOString() : undefined,
            thumbnail: e.still_path ? IMG + "w500" + e.still_path : undefined,
          });
        }
      }
    }
    meta.videos = videos;
  }
  return meta;
}

/** Search: TMDB's matches (best first), with IMDb ids so streams and details work. Up to 40. */
async function searchCatalog(env, ctx, type, extraStr) {
  const extra = new URLSearchParams(extraStr ? decodeURIComponent(extraStr) : "");
  const q = (extra.get("search") || "").trim().slice(0, 100);
  const skip = parseInt(extra.get("skip") || "0", 10) || 0;
  if (!q || skip > 0) return out({ metas: [] }, 300);
  const cache = caches.default;
  const key = new Request(`https://forbiddentv.com/posters-search-cache/v1/${type}/${encodeURIComponent(q.toLowerCase())}`);
  const hit = await cache.match(key);
  if (hit) return hit;
  const kind = type === "movie" ? "movie" : "tv";
  let results = [];
  try {
    const pages = await Promise.all([1, 2].map((page) => tmdb(env, `/search/${kind}`, { query: q, include_adult: "false", page: String(page) }).catch(() => null)));
    results = pages.flatMap((p) => (p && p.results) || []);
  } catch {}
  // Keep TMDB's order, but lift exact title matches and drop titles nobody has rated or pictured.
  const lower = q.toLowerCase();
  results = results.filter((t) => t.poster_path || t.vote_count > 0);
  results.sort((a, b) => ((b.title || b.name || "").toLowerCase() === lower) - ((a.title || a.name || "").toLowerCase() === lower));
  results = results.slice(0, 40);
  const ids = await Promise.all(results.map((t) => tmdb(env, `/${kind}/${t.id}/external_ids`).then((j) => j.imdb_id || null).catch(() => null)));
  const metas = results.map((t, i) => ids[i] ? {
    id: ids[i], type, name: t.title || t.name,
    poster: t.poster_path ? IMG + "w500" + t.poster_path : undefined,
    background: t.backdrop_path ? IMG + "w1280" + t.backdrop_path : undefined,
    description: t.overview || undefined,
    releaseInfo: (t.release_date || t.first_air_date || "").slice(0, 4) || undefined,
  } : null).filter(Boolean);
  const res = out({ metas }, 3600);
  if (metas.length) ctx.waitUntil(cache.put(key, new Response(JSON.stringify({ metas }), {
    headers: { "Content-Type": "application/json; charset=utf-8", "Access-Control-Allow-Origin": "*", "Cache-Control": `public, max-age=${HOURS6}` },
  })));
  return res;
}

/** Adds app_extras.cast (name, character, photo, tmdbId) for the whole cast, plus directors/writers. */
async function addCast(env, type, id, meta) {
  const kind = type === "movie" ? "movie" : "tv";
  let tmdbId = id.startsWith("tmdb:") ? id.slice(5) : null;
  if (!tmdbId) {
    const f = await tmdb(env, `/find/${id}`, { external_source: "imdb_id" });
    const hit = (kind === "movie" ? f.movie_results : f.tv_results)?.[0];
    if (!hit) return;
    tmdbId = hit.id;
  }
  // Shows: every season's cast (aggregate_credits), ordered by how many episodes they're in.
  const credits = await tmdb(env, kind === "movie" ? `/movie/${tmdbId}/credits` : `/tv/${tmdbId}/aggregate_credits`);
  const cast = (credits.cast || []).slice(0, 60).map((c) => ({
    name: c.name,
    character: c.character || (c.roles && c.roles[0] && c.roles[0].character) || undefined,
    photo: c.profile_path ? IMG + "w185" + c.profile_path : undefined,
    tmdbId: c.id,
  })).filter((c) => c.name);
  if (!cast.length) return;
  const crew = credits.crew || [];
  const jobs = (c) => [c.job, ...((c.jobs || []).map((j) => j.job))];
  const person = (c) => ({ name: c.name, photo: c.profile_path ? IMG + "w185" + c.profile_path : undefined, tmdbId: c.id });
  const uniq = (list) => list.filter((c, i) => list.findIndex((x) => x.tmdbId === c.tmdbId) === i);
  const directors = uniq(crew.filter((c) => jobs(c).includes("Director")).map(person)).slice(0, 5);
  const writers = uniq(crew.filter((c) => jobs(c).some((j) => ["Screenplay", "Writer", "Story", "Novel", "Characters", "Creator"].includes(j))).map(person)).slice(0, 6);
  meta.app_extras = { ...(meta.app_extras || {}), cast, ...(directors.length ? { directors } : {}), ...(writers.length ? { writers } : {}) };
  meta.cast = cast.map((c) => c.name);
}
