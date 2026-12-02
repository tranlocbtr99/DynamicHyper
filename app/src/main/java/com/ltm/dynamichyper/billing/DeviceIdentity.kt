package com.ltm.dynamichyper.billing

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.security.MessageDigest

object DeviceIdentity {
    private const val APP_SALT = "DynamicHyper::VN::Ed25519::v1"

    @Volatile
    private var cachedHash: String? = null

    @SuppressLint("HardwareIds")
    fun getDeviceHash(context: Context): String {
        cachedHash?.let { return it }
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        } catch (_: Throwable) {
            "unknown"
        }
        val hash = sha256Hex("$androidId|$APP_SALT")
        cachedHash = hash
        return hash
    }

    internal fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
