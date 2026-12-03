package com.forbiddenvideo.tv.data

/**
 * Age-based filtering for kids profiles.
 *
 * Tier | Kid's age | Allowed movie ratings | Allowed TV ratings
 * -----|-----------|------------------------|-------------------
 *  0   | under 7   | G                      | TV-Y, TV-G
 *  1   | 7 – 12    | + PG                   | + TV-Y7, TV-Y7-FV, TV-PG
 *  2   | 13 – 16   | + PG-13                | + TV-14
 *  3   | 17+       | everything             | everything
 *
 * Titles with no known rating are hidden on kids profiles unless "Allow unrated" is on for that profile.
 */
object ContentRating {
    const val UNKNOWN = 99

    fun rank(rated: String?): Int {
        val r = rated?.trim()?.uppercase()?.replace(' ', '-') ?: return UNKNOWN
        return when (r) {
            "G", "TV-Y", "TV-G", "U", "E" -> 0
            "PG", "TV-Y7", "TV-Y7-FV", "TV-PG", "GP", "APPROVED", "PASSED" -> 1
            "PG-13", "TV-14", "M", "12", "12A" -> 2
            "R", "NC-17", "TV-MA", "X", "15", "18" -> 3
            else -> UNKNOWN // "NOT-RATED", "UNRATED", "N/A", missing …
        }
    }

    fun maxTierForAge(age: Int): Int = when {
        age < 7 -> 0
        age < 13 -> 1
        age < 17 -> 2
        else -> 3
    }

    fun isAllowed(profile: Profile?, rated: String?): Boolean {
        if (profile == null || !profile.isKids) return true
        val r = rank(rated)
        if (r == UNKNOWN) return profile.allowUnrated
        return r <= maxTierForAge(profile.age)
    }

    fun describe(age: Int): String = when (maxTierForAge(age)) {
        0 -> "G, TV-Y, TV-G"
        1 -> "up to PG and TV-PG"
        2 -> "up to PG-13 and TV-14"
        else -> "all ratings"
    }
}
