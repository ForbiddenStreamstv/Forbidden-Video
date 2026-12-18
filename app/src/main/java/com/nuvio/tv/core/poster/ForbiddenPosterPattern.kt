package com.nuvio.tv.core.poster

/**
 * Forbidden Video's default poster style for every account: Posters+ (public instance
 * postersplus.slokker.cc, settings from the owner's configurator link, Dec 15 2026): age rating top
 * left, trending sash, ratings from Letterboxd/Trakt (movies) and Trakt/Rotten Tomatoes (TV),
 * quality badges. Loaded through forbiddentv.com/poster, which keeps each poster in Cloudflare's cache for
 * every account and answers with the plain TMDB poster if Posters+ is slow or down (no blank tiles). Used whenever a profile hasn't set its own custom poster pattern.
 */
const val FORBIDDEN_POSTER_PATTERN =
    "https://forbiddentv.com/poster?tmdb_id={tmdb_id?}&imdb_id={imdb_id?}&stremio_id={id}&type={type}&shape={shape}&primary_client=stremio_tv_nuvio&top_gradient=medium&badge_pos=top_left&fallback_to_imdb=1&movie_weights=letterboxd:0.99,trakt:0.01&tv_weights=trakt:0.80,tomatoes:0.20&fallback_bg_style=photoreal&original_labels=en&sash_length_ratio=1.20&sash_height_ratio=0.135&badge_display_mode=7&badge_min_score=5&hide_rating=1&sash_priority=-trending,-trending_broad&landscape_sash_priority=-trending,-trending_broad&cinema_greyscale_without_sash=1"
