package com.ltm.dynamichyper.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class LicenseCryptoVerifierTest {

    @Test
    fun pureEd25519Verifier_andLicenseCryptoVerifier_verifyRealEd25519Signatures() {
        val kpg = KeyPairGenerator.getInstance("Ed25519")
        val kp = kpg.generateKeyPair()
        val pubSpki = kp.public.encoded
        val pubB64 = Base64.getEncoder().encodeToString(pubSpki)

        val now = 1_750_000_000_000L
        val deviceHash = "abcdef0123456789abcdef0123456789"
        val payloadJson = """{"v":1,"plan":"LIFETIME","deviceHash":"$deviceHash","licenseKey":"DH-62MV-MJ5Q-S2S9","issuedAt":$now,"expiresAt":0}"""
        val payloadB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadJson.toByteArray(Charsets.UTF_8))

        val signer = Signature.getInstance("Ed25519")
        signer.initSign(kp.private)
        signer.update(payloadB64.toByteArray(Charsets.UTF_8))
        val sigBytes = signer.sign()
        val sigB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(sigBytes)
        val token = "$payloadB64.$sigB64"

        // 1. Bộ xác thực thuần Kotlin RFC 8032 phải xác thực khớp 100% với chữ ký thật
        assertTrue(Ed25519PureVerifier.verifySpki(pubSpki, payloadB64.toByteArray(Charsets.UTF_8), sigBytes))

        // 2. Sửa 1 bit chữ ký -> phải từ chối
        val badSig = sigBytes.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
        assertFalse(Ed25519PureVerifier.verifySpki(pubSpki, payloadB64.toByteArray(Charsets.UTF_8), badSig))

        // 3. Sửa 1 byte payload -> phải từ chối
        assertFalse(Ed25519PureVerifier.verifySpki(pubSpki, (payloadB64 + "X").toByteArray(Charsets.UTF_8), sigBytes))

        // 4. LicenseCryptoVerifier tổng hợp trả về Valid cho đúng thiết bị
        val valid = LicenseCryptoVerifier.verifyToken(
            token = token,
            expectedDeviceHash = deviceHash,
            publicKeySpkiBase64 = pubB64,
            nowMs = now + 5_000L,
            lastTrustedTimeMs = now
        )
        assertTrue(valid is LicenseCryptoVerifier.VerifyResult.Valid)
        val ok = valid as LicenseCryptoVerifier.VerifyResult.Valid
        assertEquals(PlanType.LIFETIME, ok.planType)
        assertEquals("DH-62MV-MJ5Q-S2S9", ok.payload.licenseKey)

        // 5. Sai deviceHash -> phải Invalid
        val wrongDevice = LicenseCryptoVerifier.verifyToken(
            token = token,
            expectedDeviceHash = "ffffffffffffffffffffffffffffffff",
            publicKeySpkiBase64 = pubB64,
            nowMs = now + 5_000L
        )
        assertTrue(wrongDevice is LicenseCryptoVerifier.VerifyResult.Invalid)
    }

    @Test
    fun normalizeLicenseKey_cleansPastedSpacesDashesAndZeroWidthChars() {
        assertEquals(
            "DH-62MV-MJ5Q-S2S9",
            BillingApiClient.normalizeLicenseKey("  dh–62mv — mj5q_s2s9\u200B \n")
        )
    }

    @Test
    fun licenseState_blocksRuntimeClockRollbackAndEnforcesFreeVsProNotifFix() {
        val t0 = 1_750_000_000_000L
        val exp = t0 + 3 * 24 * 60 * 60 * 1000L
        val state = LicenseState(
            planType = PlanType.TRIAL,
            expiresAt = exp,
            isVerified = true,
            lastTrustedTimeMs = t0
        )
        assertTrue(state.isProActiveAt(t0 + 60_000L))
        // Tua ngược đồng hồ 1 tiếng -> phải bị chặn ngay lúc runtime
        assertFalse(state.isProActiveAt(t0 - 3_600_000L))
        // Quá hạn -> phải hết PRO
        assertFalse(state.isProActiveAt(exp + 1_000L))

        LicenseManager.setStateForTest(LicenseState())
        assertTrue(LicenseManager.canFixNotificationFor("com.facebook.orca"))
        assertTrue(LicenseManager.canFixNotificationFor("com.zing.zalo"))
        assertFalse(LicenseManager.canFixNotificationFor("org.telegram.messenger"))
    }
}
