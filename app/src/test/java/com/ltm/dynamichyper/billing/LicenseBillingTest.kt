package com.ltm.dynamichyper.billing

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class LicenseBillingTest {

    private val gson = Gson()

    private fun generateEd25519Pair(): Pair<java.security.PrivateKey, String> {
        val kpg = KeyPairGenerator.getInstance("Ed25519")
        val pair = kpg.generateKeyPair()
        val pubB64 = Base64.getEncoder().encodeToString(pair.public.encoded)
        return pair.private to pubB64
    }

    private fun sign(payload: LicensePayload, privateKey: java.security.PrivateKey): String {
        val payloadB64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(gson.toJson(payload).toByteArray(Charsets.UTF_8))
        val sig = Signature.getInstance("Ed25519")
        sig.initSign(privateKey)
        sig.update(payloadB64.toByteArray(Charsets.UTF_8))
        val sigB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(sig.sign())
        return "$payloadB64.$sigB64"
    }

    @Test
    fun verifyToken_acceptsValidEd25519AndRejectsTamperedOrExpired() {
        val (priv, pubB64) = generateEd25519Pair()
        val now = 1_800_000_000_000L
        val dev = "abcdef1234567890abcdef1234567890"

        val validPayload = LicensePayload(
            v = 1,
            plan = "LIFETIME",
            deviceHash = dev,
            licenseKey = "DH-AAAA-BBBB-CCCC",
            issuedAt = now - 1000L,
            expiresAt = 0L
        )
        val token = sign(validPayload, priv)

        val ok = LicenseCryptoVerifier.verifyToken(token, dev, pubB64, nowMs = now, lastTrustedTimeMs = now - 5000L)
        assertTrue(ok is LicenseCryptoVerifier.VerifyResult.Valid)
        assertEquals(PlanType.LIFETIME, (ok as LicenseCryptoVerifier.VerifyResult.Valid).planType)

        // Tampered 1 real byte in the middle of the signature (avoid trailing base64url padding bits)
        val dotIdx = token.indexOf('.')
        val flipPos = dotIdx + 10
        val flippedChar = if (token[flipPos] == 'A') 'B' else 'A'
        val tampered = token.substring(0, flipPos) + flippedChar + token.substring(flipPos + 1)
        assertTrue(LicenseCryptoVerifier.verifyToken(tampered, dev, pubB64, nowMs = now) is LicenseCryptoVerifier.VerifyResult.Invalid)

        // Wrong device
        assertTrue(LicenseCryptoVerifier.verifyToken(token, "other_device_hash_1234567890", pubB64, nowMs = now) is LicenseCryptoVerifier.VerifyResult.Invalid)

        // Clock rollback attack
        assertTrue(
            LicenseCryptoVerifier.verifyToken(token, dev, pubB64, nowMs = now - 3_600_000L, lastTrustedTimeMs = now)
                is LicenseCryptoVerifier.VerifyResult.Invalid
        )

        // Expired trial
        val expiredTrial = sign(
            LicensePayload(v = 1, plan = "TRIAL", deviceHash = dev, issuedAt = now - 400_000_000L, expiresAt = now - 1000L),
            priv
        )
        assertTrue(LicenseCryptoVerifier.verifyToken(expiredTrial, dev, pubB64, nowMs = now) is LicenseCryptoVerifier.VerifyResult.Invalid)
    }

    @Test
    fun licenseManager_enforcesFreeMessZaloAndProGates() {
        LicenseManager.setStateForTest(LicenseState(planType = PlanType.FREE, isVerified = false))
        assertTrue(LicenseManager.canFixNotificationFor("com.facebook.orca"))
        assertTrue(LicenseManager.canFixNotificationFor("com.zing.zalo"))
        assertFalse(LicenseManager.canFixNotificationFor("org.telegram.messenger"))
        assertFalse(LicenseManager.hasAccess(ProFeature.HIDE_IDLE_SHADE_AND_TILE))
        assertFalse(LicenseManager.hasAccess(ProFeature.ANIMATED_IDLE_STYLES))

        LicenseManager.setStateForTest(LicenseState(planType = PlanType.LIFETIME, isVerified = true))
        assertTrue(LicenseManager.canFixNotificationFor("org.telegram.messenger"))
        assertTrue(LicenseManager.hasAccess(ProFeature.HIDE_IDLE_SHADE_AND_TILE))
        assertTrue(LicenseManager.hasAccess(ProFeature.ANIMATED_IDLE_STYLES))

        // Expired timed license must auto-lock even while process stays alive
        LicenseManager.setStateForTest(
            LicenseState(planType = PlanType.MONTHLY, expiresAt = System.currentTimeMillis() - 5000L, isVerified = true)
        )
        assertFalse(LicenseManager.isProActive)
        LicenseManager.setStateForTest(LicenseState())
    }

    @Test
    fun appIntegrityGuard_decodesObfuscatedKeysAccurately() {
        assertEquals(
            "MCowBQYDK2VwAyEAsBstxd+gC2PmlQo6FhsnMfdC9t5VGBZWRTGJfGSOdfU=",
            AppIntegrityGuard.decodePublicKey()
        )
        assertEquals(
            "a364e84156ffcf3e6553f82f5280d1e74d484184d82ffefc973cdef310a8befb",
            AppIntegrityGuard.decodeExpectedCertSha256()
        )
    }
}
