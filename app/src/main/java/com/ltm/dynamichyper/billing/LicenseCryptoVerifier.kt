package com.ltm.dynamichyper.billing

import com.google.gson.Gson
import java.security.KeyFactory
import java.security.Security
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Xác thực chữ ký số Ed25519 (JCA chuẩn Android 13+ / minSdk 33) hoàn toàn offline.
 * Token định dạng: base64url(jsonPayload).base64url(ed25519Signature)
 */
object LicenseCryptoVerifier {

    private val gson = Gson()
    private const val CLOCK_SKEW_GRACE_MS = 10 * 60 * 1000L // 10 phút dung sai đồng hồ

    sealed class VerifyResult {
        data class Valid(val payload: LicensePayload, val planType: PlanType) : VerifyResult()
        data class Invalid(val reason: String) : VerifyResult()
    }

    fun verifyToken(
        token: String,
        expectedDeviceHash: String,
        publicKeySpkiBase64: String,
        nowMs: Long = System.currentTimeMillis(),
        lastTrustedTimeMs: Long = 0L
    ): VerifyResult {
        if (token.isBlank() || publicKeySpkiBase64.isBlank()) {
            return VerifyResult.Invalid("Token hoặc khóa công khai rỗng")
        }
        val parts = token.trim().split('.')
        if (parts.size != 2) {
            return VerifyResult.Invalid("Định dạng token không hợp lệ")
        }

        val payloadB64 = parts[0]
        val sigB64 = parts[1]

        return try {
            val pubBytes = Base64.getDecoder().decode(publicKeySpkiBase64.trim())
            val sigBytes = Base64.getUrlDecoder().decode(sigB64)
            val msgBytes = payloadB64.toByteArray(Charsets.UTF_8)

            if (pubBytes.size < 32) {
                return VerifyResult.Invalid("Khóa công khai không hợp lệ")
            }
            if (sigBytes.size != 64 || !isCanonicalEd25519Signature(sigBytes)) {
                return VerifyResult.Invalid("Chữ ký Ed25519 không đúng chuẩn")
            }

            if (!verifyEd25519Signature(pubBytes, msgBytes, sigBytes)) {
                return VerifyResult.Invalid("Chữ ký Ed25519 không hợp lệ")
            }

            val payloadJson = String(Base64.getUrlDecoder().decode(payloadB64), Charsets.UTF_8)
            val payload = gson.fromJson(payloadJson, LicensePayload::class.java)
                ?: return VerifyResult.Invalid("Không giải mã được payload")

            if (payload.v != 1) {
                return VerifyResult.Invalid("Phiên bản token không được hỗ trợ")
            }
            if (payload.deviceHash.isBlank() ||
                !payload.deviceHash.equals(expectedDeviceHash, ignoreCase = true)
            ) {
                return VerifyResult.Invalid("Token không thuộc thiết bị này")
            }
            if (payload.issuedAt <= 0L) {
                return VerifyResult.Invalid("Thời điểm phát hành token không hợp lệ")
            }

            val planType = PlanType.fromCode(payload.plan)
            if (planType == PlanType.FREE) {
                return VerifyResult.Invalid("Gói không hợp lệ")
            }
            // Gói theo thời gian bắt buộc phải có hạn; chỉ LIFETIME mới được expiresAt = 0.
            if (planType != PlanType.LIFETIME && payload.expiresAt <= 0L) {
                return VerifyResult.Invalid("Gói theo thời gian thiếu hạn sử dụng")
            }

            // Chống tua ngược đồng hồ hệ thống
            val effectiveNow = maxOf(nowMs, lastTrustedTimeMs)
            if (lastTrustedTimeMs > 0L && nowMs + CLOCK_SKEW_GRACE_MS < lastTrustedTimeMs) {
                return VerifyResult.Invalid("Phát hiện đồng hồ hệ thống bị tua ngược")
            }

            if (planType != PlanType.LIFETIME && effectiveNow > payload.expiresAt) {
                return VerifyResult.Invalid("Bản quyền đã hết hạn")
            }

            VerifyResult.Valid(payload, planType)
        } catch (t: Throwable) {
            VerifyResult.Invalid("Lỗi xác thực chữ ký: ${t.message}")
        }
    }

    /**
     * Ed25519 yêu cầu S < L (L = 2^252 + 27742317777372353535851937790883648493).
     * Chặn chữ ký không chuẩn (malleability) trước khi đưa vào provider.
     */
    private fun isCanonicalEd25519Signature(sigBytes: ByteArray): Boolean {
        if (sigBytes.size != 64) return false
        val l = intArrayOf(
            0xed, 0xd3, 0xf5, 0x5c, 0x1a, 0x63, 0x12, 0x58,
            0xd6, 0x9c, 0xf7, 0xa2, 0xde, 0xf9, 0xde, 0x14,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x10
        )
        // S nằm ở 32 byte cuối, little-endian.
        for (i in 31 downTo 0) {
            val s = sigBytes[32 + i].toInt() and 0xFF
            val lv = l[i]
            if (s < lv) return true
            if (s > lv) return false
        }
        // S == L là không hợp lệ.
        return false
    }

    /**
     * Xác thực Ed25519 2 tầng:
     * 1. Thử JCA provider không phải AndroidKeyStore (AndroidOpenSSL / Conscrypt / BC / SunEC).
     * 2. Fallback sang Ed25519PureVerifier thuần Kotlin (RFC 8032) — đảm bảo chạy 100% trên mọi ROM HyperOS/Android.
     */
    private fun verifyEd25519Signature(
        pubSpkiBytes: ByteArray,
        msgBytes: ByteArray,
        sigBytes: ByteArray
    ): Boolean {
        val preferredProviders = listOf("AndroidOpenSSL", "Conscrypt", "BC", "SunEC")
        val candidateProviders = buildList {
            preferredProviders.forEach { name ->
                Security.getProvider(name)?.let { add(it) }
            }
            Security.getProviders()?.forEach { p ->
                if (!p.name.contains("KeyStore", ignoreCase = true) && p !in this) {
                    add(p)
                }
            }
        }
        val keySpec = X509EncodedKeySpec(pubSpkiBytes)
        for (provider in candidateProviders) {
            try {
                val kf = KeyFactory.getInstance("Ed25519", provider)
                val pubKey = kf.generatePublic(keySpec)
                val sig = Signature.getInstance("Ed25519", provider)
                sig.initVerify(pubKey)
                sig.update(msgBytes)
                if (sig.verify(sigBytes)) return true
            } catch (_: Throwable) {
                // Provider không hỗ trợ Ed25519 -> thử provider kế tiếp
            }
        }
        return Ed25519PureVerifier.verifySpki(pubSpkiBytes, msgBytes, sigBytes)
    }
}
