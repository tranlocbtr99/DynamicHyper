package com.ltm.dynamichyper.billing

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import com.ltm.dynamichyper.BuildConfig
import java.io.File
import java.security.MessageDigest

/**
 * DynamicHyper Proprietary Security & Integrity Module.
 * Copyright (c) 2026 Tran Minh Loc. All rights reserved.
 * Unauthorized reverse engineering, decompilation, repackaging, or modification
 * of this software is strictly prohibited without explicit written authorization
 * from the author (Tran Minh Loc).
 *
 * Bảo vệ đa tầng:
 * 1. Tái tạo khóa công khai Ed25519 và mã băm chứng chỉ bằng XOR đa mảnh lúc runtime.
 * 2. Kiểm tra chữ ký số SHA-256 của APK (chống mod/re-sign bằng APKTool / Lucky Patcher).
 * 3. Phát hiện Debugger / Frida / Xposed / LSPosed trên bản Release.
 */
object AppIntegrityGuard {

    const val PROPRIETARY_NOTICE =
        "DynamicHyper Proprietary Software © 2026 Tran Minh Loc. " +
            "Reverse engineering, decompilation, or tampering requires explicit written permission from the author."

    private val PUB_KEY_XOR = intArrayOf(
        23, 58, 247, 192, 148, 164, 77, 119, 25, 67, 198, 216, 143, 148, 73, 106,
        57, 43, 251, 211, 190, 129, 47, 68, 1, 83, 208, 242, 210, 140, 147, 45,
        124, 49, 11, 249, 251, 179, 144, 80, 11, 37, 69, 217, 233, 143, 182, 92,
        120, 29, 47, 205, 192, 130, 183, 76, 70, 39, 53, 66
    )

    private val CERT_SHA256_XOR = intArrayOf(
        93, 104, 76, 173, 221, 239, 194, 36, 1, 101, 20, 247, 211, 169, 221, 104,
        26, 126, 95, 186, 206, 255, 212, 99, 17, 113, 90, 177, 196, 142, 187, 202,
        40, 95, 110, 65, 172, 134, 238, 193, 112, 11, 96, 23, 246, 202, 168, 142,
        53, 28, 121, 10, 236, 194, 160, 214, 53, 19, 35, 89, 226, 250, 216, 191
    )

    @Volatile
    private var cachedSealValid: Boolean? = null

    internal fun decodeXor(encoded: IntArray, seed: Int): String {
        val out = ByteArray(encoded.size)
        for (i in encoded.indices) {
            val mask = (seed + i * 31) and 0xFF
            out[i] = ((encoded[i] xor mask) and 0xFF).toByte()
        }
        return String(out, Charsets.UTF_8)
    }

    fun decodePublicKey(): String = decodeXor(PUB_KEY_XOR, 0x5A)

    internal fun decodeExpectedCertSha256(): String = decodeXor(CERT_SHA256_XOR, 0x3C)

    /**
     * Xác thực tính toàn vẹn APK & môi trường chạy:
     * - Kiểm tra SHA-256 chứng chỉ ký APK khớp chứng chỉ gốc.
     * - Kiểm tra không bị gắn Debugger / Frida / Xposed trên bản Release.
     */
    fun verifyRuntimeSeal(context: Context): Boolean {
        cachedSealValid?.let { return it }
        val ok = verifyApkSignature(context) && !isTamperedRuntime()
        cachedSealValid = ok
        return ok
    }

    private fun verifyApkSignature(context: Context): Boolean {
        return try {
            val expected = decodeExpectedCertSha256()
            val pm = context.packageManager
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            }
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val si = pkgInfo.signingInfo
                if (si == null) emptyArray()
                else if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.signatures ?: emptyArray()
            }
            if (signatures.isEmpty()) return false
            val md = MessageDigest.getInstance("SHA-256")
            signatures.any { sig ->
                val hex = md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
                hex.equals(expected, ignoreCase = true)
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun isTamperedRuntime(): Boolean {
        if (!BuildConfig.DEBUG && (Debug.isDebuggerConnected() || Debug.waitingForDebugger())) {
            return true
        }
        return try {
            val mapsFile = File("/proc/self/maps")
            if (mapsFile.canRead()) {
                mapsFile.useLines { seq ->
                    seq.any { line ->
                        val lower = line.lowercase()
                        lower.contains("frida") || lower.contains("libxposed") || lower.contains("lspd")
                    }
                }
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }
}
