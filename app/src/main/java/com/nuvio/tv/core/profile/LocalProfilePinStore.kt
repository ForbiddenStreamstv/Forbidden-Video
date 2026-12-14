package com.nuvio.tv.core.profile

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Forbidden Video: profile PINs kept on this TV (salted SHA-256), instead of on Nuvio's account server.
 * After 5 wrong tries the profile is locked for 30 seconds, doubling each time.
 */
@Singleton
class LocalProfilePinStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences("forbidden_profile_pins", Context.MODE_PRIVATE)

    fun hasPin(profileId: Int): Boolean = prefs.contains(hashKey(profileId))

    /** Sets or changes the PIN. Changing one needs the current PIN. */
    fun setPin(profileId: Int, pin: String, currentPin: String?): Result {
        if (hasPin(profileId)) {
            if (currentPin.isNullOrBlank()) return Result.CurrentPinRequired
            if (!matches(profileId, currentPin)) return Result.WrongPin
        }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        prefs.edit()
            .putString(saltKey(profileId), salt)
            .putString(hashKey(profileId), hash(salt, pin))
            .remove(failuresKey(profileId)).remove(lockedUntilKey(profileId))
            .apply()
        return Result.Ok
    }

    fun clearPin(profileId: Int, currentPin: String?): Boolean {
        if (!hasPin(profileId)) return true
        if (currentPin.isNullOrBlank() || !matches(profileId, currentPin)) return false
        prefs.edit()
            .remove(hashKey(profileId)).remove(saltKey(profileId))
            .remove(failuresKey(profileId)).remove(lockedUntilKey(profileId))
            .apply()
        return true
    }

    /** Returns (unlocked, secondsToWaitBeforeTryingAgain). A profile without a PIN is always unlocked. */
    fun verify(profileId: Int, pin: String): Pair<Boolean, Int> {
        if (!hasPin(profileId)) return true to 0
        val now = System.currentTimeMillis()
        val lockedUntil = prefs.getLong(lockedUntilKey(profileId), 0L)
        if (now < lockedUntil) return false to ((lockedUntil - now + 999) / 1000).toInt()
        if (matches(profileId, pin)) {
            prefs.edit().remove(failuresKey(profileId)).remove(lockedUntilKey(profileId)).apply()
            return true to 0
        }
        val failures = prefs.getInt(failuresKey(profileId), 0) + 1
        val edit = prefs.edit().putInt(failuresKey(profileId), failures)
        var wait = 0
        if (failures >= 5) {
            wait = 30 shl ((failures - 5).coerceAtMost(6))
            edit.putLong(lockedUntilKey(profileId), now + wait * 1000L)
        }
        edit.apply()
        return false to wait
    }

    /** "Forgot PIN? → Reset": remember to clear this profile's PIN once the account signs back in. */
    fun resetAfterNextSignIn(profileId: Int) {
        prefs.edit().putBoolean(resetKey(profileId), true).apply()
    }

    /** Called after a successful sign-in: clears the PINs that Reset asked for. Returns their profile ids. */
    fun applyResetsAfterSignIn(): List<Int> {
        val ids = prefs.all.keys.filter { it.startsWith(RESET_PREFIX) }
            .mapNotNull { it.removePrefix(RESET_PREFIX).toIntOrNull() }
        if (ids.isEmpty()) return ids
        val edit = prefs.edit()
        ids.forEach { id ->
            edit.remove(resetKey(id)).remove(hashKey(id)).remove(saltKey(id))
                .remove(failuresKey(id)).remove(lockedUntilKey(id))
        }
        edit.apply()
        return ids
    }

    fun removeProfile(profileId: Int) {
        prefs.edit()
            .remove(hashKey(profileId)).remove(saltKey(profileId))
            .remove(failuresKey(profileId)).remove(lockedUntilKey(profileId))
            .apply()
    }

    private fun matches(profileId: Int, pin: String): Boolean {
        val salt = prefs.getString(saltKey(profileId), null) ?: return false
        val stored = prefs.getString(hashKey(profileId), null) ?: return false
        return MessageDigest.isEqual(stored.toByteArray(), hash(salt, pin).toByteArray())
    }

    private fun hash(salt: String, pin: String): String =
        MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray()).joinToString("") { "%02x".format(it) }

    private fun hashKey(id: Int) = "pin_hash_$id"
    private fun saltKey(id: Int) = "pin_salt_$id"
    private fun failuresKey(id: Int) = "pin_failures_$id"
    private fun lockedUntilKey(id: Int) = "pin_locked_until_$id"
    private fun resetKey(id: Int) = "$RESET_PREFIX$id"

    enum class Result { Ok, CurrentPinRequired, WrongPin }

    private companion object {
        const val RESET_PREFIX = "pin_reset_after_sign_in_"
    }
}
