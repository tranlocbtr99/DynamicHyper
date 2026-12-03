package com.ltm.dynamichyper.billing

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Bộ xác thực chữ ký số Ed25519 thuần Kotlin chuẩn RFC 8032 (dùng BigInteger + SHA-512).
 * Hoàn toàn độc lập với JCA KeyFactory / AndroidKeyStore nên không bao giờ gặp lỗi
 * "To generate a key pair in Android Keystore, use KeyPairGenerator..." trên mọi đời Android & ROM.
 */
object Ed25519PureVerifier {

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))

    private val ZERO = BigInteger.ZERO
    private val ONE = BigInteger.ONE
    private val TWO = BigInteger.valueOf(2)
    private val FOUR = BigInteger.valueOf(4)
    private val FIVE = BigInteger.valueOf(5)
    private val EIGHT = BigInteger.valueOf(8)

    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P))
        .mod(P)
    private val SQRT_M1: BigInteger = TWO.modPow(P.subtract(ONE).divide(FOUR), P)
    private val EXP_P5_8: BigInteger = P.subtract(FIVE).divide(EIGHT)

    // Điểm gốc B = (Bx, By) theo RFC 8032 Section 5.1
    private val BY: BigInteger = FOUR.multiply(FIVE.modInverse(P)).mod(P)
    private val BX: BigInteger = run {
        val x = recoverX(BY, false) ?: error("Invalid Ed25519 base point")
        x
    }

    private val BASE_POINT = ExtPoint(BX, BY, ONE, BX.multiply(BY).mod(P))
    private val NEUTRAL = ExtPoint(ZERO, ONE, ONE, ZERO)

    // Header X.509 SPKI chuẩn 12-byte cho khóa công khai Ed25519 (OID 1.3.101.112)
    private val SPKI_PREFIX = byteArrayOf(
        0x30, 0x2A, 0x30, 0x05, 0x06, 0x03, 0x2B, 0x65, 0x70, 0x03, 0x21, 0x00
    )

    private data class ExtPoint(
        val x: BigInteger,
        val y: BigInteger,
        val z: BigInteger,
        val t: BigInteger
    )

    /**
     * Tách khóa công khai Ed25519 32-byte từ X.509 SPKI 44-byte (hoặc nhận trực tiếp 32-byte).
     */
    fun extractRawPublicKey(spkiOrRaw: ByteArray): ByteArray? {
        if (spkiOrRaw.size == 32) return spkiOrRaw
        if (spkiOrRaw.size == 44) {
            for (i in SPKI_PREFIX.indices) {
                if (spkiOrRaw[i] != SPKI_PREFIX[i]) return null
            }
            return spkiOrRaw.copyOfRange(12, 44)
        }
        return null
    }

    fun verifySpki(spkiOrRawPubKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        val rawPub = extractRawPublicKey(spkiOrRawPubKey) ?: return false
        return verify(rawPub, message, signature)
    }

    /**
     * Xác thực chữ ký Ed25519 theo RFC 8032 Section 5.1.7:
     * kiểm tra [S]B == R + [k]A với k = SHA-512(R || A || M) mod L.
     */
    fun verify(publicKey32: ByteArray, message: ByteArray, signature64: ByteArray): Boolean {
        if (publicKey32.size != 32 || signature64.size != 64) return false

        val rBytes = signature64.copyOfRange(0, 32)
        val sBytes = signature64.copyOfRange(32, 64)

        val s = fromLittleEndianUnsigned(sBytes)
        if (s >= L) return false

        val aPoint = decodePoint(publicKey32) ?: return false
        val rPoint = decodePoint(rBytes) ?: return false

        val digest = MessageDigest.getInstance("SHA-512").apply {
            update(rBytes)
            update(publicKey32)
            update(message)
        }.digest()
        val k = fromLittleEndianUnsigned(digest).mod(L)

        val lhs = scalarMul(BASE_POINT, s)
        val rhs = pointAdd(rPoint, scalarMul(aPoint, k))
        return pointEquals(lhs, rhs)
    }

    private fun fromLittleEndianUnsigned(bytes: ByteArray): BigInteger {
        val be = ByteArray(bytes.size)
        for (i in bytes.indices) {
            be[bytes.size - 1 - i] = bytes[i]
        }
        return BigInteger(1, be)
    }

    private fun decodePoint(enc: ByteArray): ExtPoint? {
        if (enc.size != 32) return null
        val sign = ((enc[31].toInt() and 0x80) != 0)
        val yBytes = enc.copyOf()
        yBytes[31] = (yBytes[31].toInt() and 0x7F).toByte()
        val y = fromLittleEndianUnsigned(yBytes)
        if (y >= P) return null
        val x = recoverX(y, sign) ?: return null
        return ExtPoint(x, y, ONE, x.multiply(y).mod(P))
    }

    private fun recoverX(y: BigInteger, sign: Boolean): BigInteger? {
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(ONE).mod(P)
        val v = D.multiply(y2).add(ONE).mod(P)

        val v2 = v.multiply(v).mod(P)
        val v3 = v2.multiply(v).mod(P)
        val v7 = v3.multiply(v3).mod(P).multiply(v).mod(P)

        var x = u.multiply(v3).mod(P)
            .multiply(u.multiply(v7).mod(P).modPow(EXP_P5_8, P))
            .mod(P)

        val check = v.multiply(x).mod(P).multiply(x).mod(P)
        if (check != u) {
            if (check == P.subtract(u).mod(P)) {
                x = x.multiply(SQRT_M1).mod(P)
            } else {
                return null
            }
        }
        if (x == ZERO && sign) return null
        if (x.testBit(0) != sign) {
            x = P.subtract(x).mod(P)
        }
        return x
    }

    private fun pointAdd(p1: ExtPoint, p2: ExtPoint): ExtPoint {
        val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
        val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
        val c = TWO.multiply(D).mod(P).multiply(p1.t).mod(P).multiply(p2.t).mod(P)
        val d = TWO.multiply(p1.z).mod(P).multiply(p2.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return ExtPoint(
            x = e.multiply(f).mod(P),
            y = g.multiply(h).mod(P),
            z = f.multiply(g).mod(P),
            t = e.multiply(h).mod(P)
        )
    }

    private fun scalarMul(base: ExtPoint, scalar: BigInteger): ExtPoint {
        var acc = NEUTRAL
        var addend = base
        var k = scalar
        while (k.signum() > 0) {
            if (k.testBit(0)) {
                acc = pointAdd(acc, addend)
            }
            addend = pointAdd(addend, addend)
            k = k.shiftRight(1)
        }
        return acc
    }

    private fun pointEquals(p1: ExtPoint, p2: ExtPoint): Boolean {
        val xEq = p1.x.multiply(p2.z).mod(P) == p2.x.multiply(p1.z).mod(P)
        val yEq = p1.y.multiply(p2.z).mod(P) == p2.y.multiply(p1.z).mod(P)
        return xEq && yEq
    }
}
