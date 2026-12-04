package com.nuvio.tv.domain.model

data class UserProfile(
    val id: Int,
    val name: String,
    val avatarColorHex: String,
    val usesPrimaryAddons: Boolean = false,
    val usesPrimaryPlugins: Boolean = false,
    val avatarId: String? = null,
    val avatarUrl: String? = null,
    val profileBackgroundId: String? = null,
    val profileBackgroundUrl: String? = null,
    /** Forbidden Video kids profiles: the child's age, or null for an adult profile. */
    val kidsAge: Int? = null
) {
    val isPrimary: Boolean get() = id == 1
    val isKids: Boolean get() = kidsAge != null
}
