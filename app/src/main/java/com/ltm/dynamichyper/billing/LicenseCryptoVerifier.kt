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

            if (!verifyEd25519Signature(pubBytes, msgBytes, sigBytes)) {
                return VerifyResult.Invalid("Chữ ký Ed25519 không hợp lệ")
            }

            val payloadJson = String(Base64.getUrlDecoder().decode(payloadB64), Charsets.UTF_8)
            val payload = gson.fromJson(payloadJson, LicensePayload::class.java)
                ?: return VerifyResult.Invalid("Không giải mã được payload")

            if (!payload.deviceHash.equals(expectedDeviceHash, ignoreCase = true)) {
                return VerifyResult.Invalid("Token không thuộc thiết bị này")
            }

            val planType = PlanType.fromCode(payload.plan)
            if (planType == PlanType.FREE) {
                return VerifyResult.Invalid("Gói không hợp lệ")
            }

            // Chống tua ngược đồng hồ hệ thống
            val effectiveNow = maxOf(nowMs, lastTrustedTimeMs)
            if (lastTrustedTimeMs > 0L && nowMs + CLOCK_SKEW_GRACE_MS < lastTrustedTimeMs) {
                return VerifyResult.Invalid("Phát hiện đồng hồ hệ thống bị tua ngược")
            }

            if (planType != PlanType.LIFETIME && payload.expiresAt > 0L && effectiveNow > payload.expiresAt) {
                return VerifyResult.Invalid("Bản quyền đã hết hạn")
            }

            VerifyResult.Valid(payload, planType)
        } catch (t: Throwable) {
            VerifyResult.Invalid("Lỗi xác thực chữ ký: ${t.message}")
        }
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
                return sig.verify(sigBytes)
            } catch (_: Throwable) {
                // Provider không hỗ trợ Ed25519 -> thử provider kế tiếp
            }
        }
        return Ed25519PureVerifier.verifySpki(pubSpkiBytes, msgBytes, sigBytes)
    }
}
