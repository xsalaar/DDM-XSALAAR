package com.dedseec.ddm.engine

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Vault PIN with an optional decoy PIN.
 * - The real PIN opens the real vault; the decoy PIN opens a harmless decoy vault, so nobody can
 *   tell that another vault exists.
 * - PINs are never stored: only a salted PBKDF2-SHA256 hash (120,000 rounds) in DDM's private storage,
 *   never included in backups.
 * - Wrong PINs lock the vault for longer and longer (30 s, 1 min, 2 min … up to 1 hour).
 * - The same PIN, typed into the disguise calculator followed by "=", opens DDM.
 */
object VaultLock {
    enum class Result { REAL, DECOY, WRONG, LOCKED }

    private const val PREFS = "ddm_vault_lock"
    private const val ROUNDS = 120_000

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hasPin(ctx: Context) = prefs(ctx).contains("real_hash")
    fun hasDecoy(ctx: Context) = prefs(ctx).contains("decoy_hash")

    fun isValidPin(pin: String) = pin.length in 4..12 && pin.all { it in '0'..'9' }

    private fun hash(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ROUNDS, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private suspend fun store(ctx: Context, key: String, pin: String) = withContext(Dispatchers.Default) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val h = hash(pin, salt)
        prefs(ctx).edit().putString("${key}_salt", hex(salt)).putString("${key}_hash", hex(h)).commit()
    }

    private fun matches(ctx: Context, key: String, pin: String): Boolean {
        val p = prefs(ctx)
        val salt = p.getString("${key}_salt", null) ?: return false
        val stored = p.getString("${key}_hash", null) ?: return false
        return runCatching { MessageDigest.isEqual(hash(pin, unhex(salt)), unhex(stored)) }.getOrDefault(false)
    }

    /** Sets (or changes) the real PIN. The decoy must be different. */
    suspend fun setPin(ctx: Context, pin: String): Boolean {
        if (!isValidPin(pin)) return false
        if (hasDecoy(ctx) && withContext(Dispatchers.Default) { matches(ctx, "decoy", pin) }) return false
        store(ctx, "real", pin)
        return true
    }

    suspend fun setDecoy(ctx: Context, pin: String): Boolean {
        if (!isValidPin(pin) || !hasPin(ctx)) return false
        if (withContext(Dispatchers.Default) { matches(ctx, "real", pin) }) return false
        store(ctx, "decoy", pin)
        return true
    }

    fun clearDecoy(ctx: Context) {
        prefs(ctx).edit().remove("decoy_salt").remove("decoy_hash").apply()
    }

    /** Removes the PIN (the vault then uses fingerprint / screen lock only) and turns the disguise off. */
    fun clearAll(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }

    /**
     * Seconds left in a lock-out, 0 if none. Checked against both time-since-boot and the wall clock,
     * so neither changing the clock nor restarting the phone ends a lock-out early.
     */
    fun lockedFor(ctx: Context): Long {
        val p = prefs(ctx)
        val now = SystemClock.elapsedRealtime()
        var untilBoot = p.getLong("locked_until", 0)
        // After a reboot elapsedRealtime restarts near 0: a value far ahead belongs to the previous boot.
        if (untilBoot - now > 3_600_000L) untilBoot = 0
        val wall = System.currentTimeMillis()
        val untilWall = p.getLong("locked_until_wall", 0)
        val byWall = (untilWall - wall).takeIf { it in 1..3_600_000L } ?: 0L
        return (maxOf(untilBoot - now, byWall) / 1000).coerceAtLeast(0)
    }

    /** Checks a PIN. [silent] = typed in the calculator (wrong numbers there are normal sums, no lock-out message). */
    suspend fun check(ctx: Context, pin: String, silent: Boolean = false): Result = withContext(Dispatchers.Default) {
        if (lockedFor(ctx) > 0) return@withContext Result.LOCKED
        if (!isValidPin(pin)) return@withContext Result.WRONG
        when {
            matches(ctx, "real", pin) -> {
                prefs(ctx).edit().putInt("fails", 0).apply()
                Result.REAL
            }
            matches(ctx, "decoy", pin) -> {
                prefs(ctx).edit().putInt("fails", 0).apply()
                Result.DECOY
            }
            else -> {
                val p = prefs(ctx)
                val fails = p.getInt("fails", 0) + 1
                val e = p.edit().putInt("fails", fails)
                if (fails >= 5) {
                    val secs = (30L shl (fails - 5).coerceAtMost(7)).coerceAtMost(3600)
                    e.putLong("locked_until", SystemClock.elapsedRealtime() + secs * 1000)
                    e.putLong("locked_until_wall", System.currentTimeMillis() + secs * 1000)
                }
                e.apply()
                if (silent) Result.WRONG else if (fails >= 5) Result.LOCKED else Result.WRONG
            }
        }
    }
}

/**
 * Disguise: swaps DDM's launcher icon for a working calculator. Typing the vault PIN and "=" in the
 * calculator opens DDM. Notifications still say DDM while something downloads.
 */
object Disguise {
    private const val PKG = "com.dedseec.ddm"
    private const val NORMAL = "$PKG.LauncherDefault"
    private const val CALC = "$PKG.LauncherCalculator"

    fun apply(ctx: Context, on: Boolean) {
        val pm = ctx.packageManager
        val enabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val disabled = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        // Enable the new icon first so the app is never without a launcher entry.
        pm.setComponentEnabledSetting(ComponentName(ctx.packageName, if (on) CALC else NORMAL), enabled, PackageManager.DONT_KILL_APP)
        pm.setComponentEnabledSetting(ComponentName(ctx.packageName, if (on) NORMAL else CALC), disabled, PackageManager.DONT_KILL_APP)
    }

    fun isOn(ctx: Context): Boolean =
        ctx.packageManager.getComponentEnabledSetting(ComponentName(ctx.packageName, CALC)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
}
