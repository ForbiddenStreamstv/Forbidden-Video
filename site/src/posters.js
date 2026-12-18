// Forbidden Video poster proxy: GET /poster?<Posters+ query> — the apps' poster style.
// Fetches the poster from the public Posters+ server once and keeps it in Cloudflare's cache for a
// day, so every account shares it and Posters+ sees few requests. If Posters+ is slow or fails, it
// answers with the plain TMDB poster instead of leaving the app's tile blank.

const UPSTREAM = "https://postersplus.slokker.cc/poster";
const DAY = 86400;

export async function handlePoster(request, env, ctx, url) {
  const params = new URLSearchParams(url.search);
  params.sort();
  const cache = caches.default;
  const key = new Request(`https://forbiddentv.com/poster-cache/v1?${params}`);
  const hit = await cache.match(key);
  if (hit) return hit;

  try {
    const r = await fetch(`${UPSTREAM}?${params}`, { signal: AbortSignal.timeout(7000), cf: { cacheTtl: DAY, cacheEverything: true } });
    const type = r.headers.get("content-type") || "";
    if (r.ok && type.startsWith("image/")) {
      const res = new Response(await r.arrayBuffer(), {
        headers: { "Content-Type": type, "Cache-Control": `public, max-age=${DAY}`, "Access-Control-Allow-Origin": "*" },
      });
      ctx.waitUntil(cache.put(key, res.clone()));
      return res;
    }
  } catch {}

  // Fallback: the plain TMDB poster (or backdrop for landscape), kept for an hour so Posters+ is retried later.
  const landscape = params.get("shape") === "landscape";
  const img = await tmdbImage(env, params, landscape).catch(() => null);
  if (!img) return new Response("Poster unavailable", { status: 502 });
  const r2 = await fetch(img);
  if (!r2.ok) return new Response("Poster unavailable", { status: 502 });
  const res = new Response(await r2.arrayBuffer(), {
    headers: { "Content-Type": r2.headers.get("content-type") || "image/jpeg", "Cache-Control": "public, max-age=3600", "Access-Control-Allow-Origin": "*" },
  });
  ctx.waitUntil(cache.put(key, res.clone()));
  return res;
}

async function tmdbImage(env, params, landscape) {
  const key = env.TMDB_API_KEY;
  if (!key) return null;
  const v4 = key.startsWith("eyJ");
  const headers = v4 ? { Authorization: `Bearer ${key}` } : {};
  const withKey = (u) => (v4 ? u : `${u}${u.includes("?") ? "&" : "?"}api_key=${encodeURIComponent(key)}`);
  const kind = params.get("type") === "movie" ? "movie" : "tv";
  let data = null;
  const tmdbId = params.get("tmdb_id");
  const imdbId = params.get("imdb_id") || (/^tt\d+$/.test(params.get("stremio_id") || "") ? params.get("stremio_id") : null);
  if (tmdbId && /^\d+$/.test(tmdbId)) {
    const r = await fetch(withKey(`https://api.themoviedb.org/3/${kind}/${tmdbId}`), { headers });
    if (r.ok) data = await r.json();
  } else if (imdbId && /^tt\d+$/.test(imdbId)) {
    const r = await fetch(withKey(`https://api.themoviedb.org/3/find/${imdbId}?external_source=imdb_id`), { headers });
    if (r.ok) {
      const f = await r.json();
      data = (kind === "movie" ? f.movie_results : f.tv_results)?.[0] || f.movie_results?.[0] || f.tv_results?.[0] || null;
    }
  }
  if (!data) return null;
  const path = landscape ? (data.backdrop_path || data.poster_path) : (data.poster_path || data.backdrop_path);
  return path ? `https://image.tmdb.org/t/p/${landscape ? "w780" : "w500"}${path}` : null;
}
