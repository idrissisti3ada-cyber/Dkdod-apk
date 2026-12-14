package com.example.domain

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class ParsedUserKey(
    val keyId: String,
    val durationSeconds: Long,
    val isUnlimited: Boolean
)

data class GeneratedKeyRecord(
    val key: String,
    val keyId: String,
    val label: String,
    val durationSeconds: Long,
    val createdAtMillis: Long,
    val isRevoked: Boolean = false,
    val claimedByDeviceId: String = ""
)

sealed class KeyValidationResult {
    data object AdminSuccess : KeyValidationResult()
    data class UserSuccess(val parsed: ParsedUserKey) : KeyValidationResult()
    data object AlreadyUsed : KeyValidationResult()
    data object Revoked : KeyValidationResult()
    data object InvalidFormat : KeyValidationResult()
}

object AccessKeyManager {
    private const val KEY_PREFIX = "MCH"
    private const val VERSION_BYTE: Byte = 0x01
    private const val PAYLOAD_BYTES = 10 // 1 byte version + 4 bytes durationSec + 5 bytes nonce
    private const val TAG_BYTES = 5      // 40-bit HMAC-SHA256 tag
    private const val TOTAL_BYTES = PAYLOAD_BYTES + TAG_BYTES // 15 bytes = 24 Base32 chars
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    // Dual-shard position-mixed protected credential bytes (zero plain string constants in DEX)
    private val ADMIN_SHARD_A = intArrayOf(
        0x72, 0x39, 0x8F, 0x05, 0xD2, 0x61, 0x2B, 0x9C, 0x35, 0x4E, 0x1A
    )
    private val ADMIN_SHARD_B = intArrayOf(
        0x18, 0x07, 0x6C, 0xA4, 0x5E, 0x24, 0x68, 0x0A, 0xDE, 0x6C, 0x6B
    )

    private val HMAC_SHARD_A = intArrayOf(
        0xC1, 0x87, 0x3E, 0x59, 0xA4, 0x12, 0x9F, 0x6B, 0x3D, 0xE7,
        0x52, 0x94, 0x08, 0xC6, 0x71, 0xE2, 0x3B, 0xA8, 0x5C, 0x19,
        0x84, 0xF3, 0x2E, 0x97, 0x61, 0xC8, 0x45, 0xB2, 0x1F, 0x8E,
        0x73, 0xD6, 0x2A, 0x99, 0x54, 0xE1, 0x3C, 0x8B, 0x67
    )
    private val HMAC_SHARD_B = intArrayOf(
        0xEC, 0xFA, 0x34, 0x7D, 0xFD, 0x29, 0x60, 0x8A, 0xD6, 0xAE,
        0x1B, 0x9B, 0x62, 0x9A, 0x2A, 0xAF, 0x76, 0x81, 0x37, 0x1D,
        0x98, 0xFB, 0x62, 0xA3, 0x05, 0xFC, 0x7B, 0xDE, 0x77, 0xC9,
        0x0C, 0x9E, 0x57, 0xAC, 0x38, 0xAD, 0x30, 0xC4, 0x75
    )

    private val secureRandom = SecureRandom()

    fun isAdminKey(rawInput: String): Boolean {
        val candidate = rawInput.trim().toByteArray(Charsets.UTF_8)
        val expected = decodeShards(ADMIN_SHARD_A, ADMIN_SHARD_B, seed = 0x23, step = 0x37)
        val match = MessageDigest.isEqual(candidate, expected)
        expected.fill(0)
        return match
    }

    fun generateUserKey(
        durationSeconds: Long,
        label: String = "",
        nowMillis: Long = System.currentTimeMillis()
    ): GeneratedKeyRecord {
        require(durationSeconds >= 0L && durationSeconds <= 0xFFFFFFFFL) {
            "Duration out of supported range"
        }

        val payload = ByteArray(TOTAL_BYTES)
        payload[0] = VERSION_BYTE

        val durBuf = ByteBuffer.allocate(4).putInt(durationSeconds.toInt()).array()
        System.arraycopy(durBuf, 0, payload, 1, 4)

        val nonce = ByteArray(5)
        secureRandom.nextBytes(nonce)
        System.arraycopy(nonce, 0, payload, 5, 5)

        val tag = computeHmacTag(payload, PAYLOAD_BYTES)
        System.arraycopy(tag, 0, payload, PAYLOAD_BYTES, TAG_BYTES)

        val encoded = encodeBase32(payload)
        val formatted = buildString {
            append(KEY_PREFIX)
            for (i in encoded.indices step 4) {
                append('-')
                append(encoded, i, minOf(i + 4, encoded.length))
            }
        }
        val keyId = bytesToHex(payload, 1, 9)

        return GeneratedKeyRecord(
            key = formatted,
            keyId = keyId,
            label = label.trim(),
            durationSeconds = durationSeconds,
            createdAtMillis = nowMillis
        )
    }

    fun validateKey(
        rawInput: String,
        usedKeyIds: Set<String>,
        revokedKeyIds: Set<String> = emptySet()
    ): KeyValidationResult {
        val trimmed = rawInput.trim()
        if (isAdminKey(trimmed)) {
            return KeyValidationResult.AdminSuccess
        }

        val parsed = parseAndVerifyUserKey(trimmed) ?: return KeyValidationResult.InvalidFormat
        if (parsed.keyId in revokedKeyIds) {
            return KeyValidationResult.Revoked
        }
        if (parsed.keyId in usedKeyIds) {
            return KeyValidationResult.AlreadyUsed
        }
        return KeyValidationResult.UserSuccess(parsed)
    }

    fun parseAndVerifyUserKey(rawInput: String): ParsedUserKey? {
        val normalized = rawInput.trim()
            .replace("-", "")
            .replace(" ", "")
            .replace("\n", "")
            .uppercase()

        if (!normalized.startsWith(KEY_PREFIX)) return null
        val body = normalized.removePrefix(KEY_PREFIX)
        if (body.length != 24) return null

        val bytes = decodeBase32(body) ?: return null
        if (bytes.size != TOTAL_BYTES) return null
        if (bytes[0] != VERSION_BYTE) return null

        val expectedTag = computeHmacTag(bytes, PAYLOAD_BYTES)
        val actualTag = bytes.copyOfRange(PAYLOAD_BYTES, TOTAL_BYTES)
        if (!MessageDigest.isEqual(expectedTag, actualTag)) {
            return null
        }

        val durationSeconds = ByteBuffer.wrap(bytes, 1, 4).int.toLong() and 0xFFFFFFFFL
        val keyId = bytesToHex(bytes, 1, 9)

        return ParsedUserKey(
            keyId = keyId,
            durationSeconds = durationSeconds,
            isUnlimited = durationSeconds == 0L
        )
    }

    fun formatDurationLabel(durationSeconds: Long): String {
        if (durationSeconds <= 0L) return "Unlimited"
        val days = durationSeconds / 86_400L
        val hours = (durationSeconds % 86_400L) / 3_600L
        val minutes = (durationSeconds % 3_600L) / 60L
        val seconds = durationSeconds % 60L

        return buildList {
            if (days > 0L) add("${days}d")
            if (hours > 0L) add("${hours}h")
            if (minutes > 0L) add("${minutes}m")
            if (seconds > 0L && days == 0L && hours == 0L) add("${seconds}s")
        }.joinToString(" ").ifEmpty { "${durationSeconds}s" }
    }

    fun formatRemainingMillis(remainingMillis: Long): String {
        if (remainingMillis <= 0L) return "Expired"
        val totalSeconds = (remainingMillis + 999L) / 1000L
        val days = totalSeconds / 86_400L
        val hours = (totalSeconds % 86_400L) / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L

        return when {
            days > 0L -> "${days}d ${hours}h ${minutes}m"
            hours > 0L -> "${hours}h ${minutes}m ${seconds}s"
            minutes > 0L -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    private fun decodeShards(a: IntArray, b: IntArray, seed: Int, step: Int): ByteArray {
        return ByteArray(a.size) { i ->
            (a[i] xor b[i] xor ((i * step + seed) and 0xFF)).toByte()
        }
    }

    private fun computeHmacTag(data: ByteArray, length: Int): ByteArray {
        val secretBytes = decodeShards(HMAC_SHARD_A, HMAC_SHARD_B, seed = 0x62, step = 0x1D)
        return try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secretBytes, "HmacSHA256"))
            mac.update(data, 0, length)
            val full = mac.doFinal()
            full.copyOfRange(0, TAG_BYTES)
        } finally {
            secretBytes.fill(0)
        }
    }

    private fun encodeBase32(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                out.append(BASE32_ALPHABET[(buffer ushr bitsLeft) and 0x1F])
            }
        }
        if (bitsLeft > 0) {
            out.append(BASE32_ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        }
        return out.toString()
    }

    private fun decodeBase32(encoded: String): ByteArray? {
        val out = ArrayList<Byte>((encoded.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0
        for (ch in encoded) {
            val valIdx = BASE32_ALPHABET.indexOf(ch)
            if (valIdx == -1) return null
            buffer = (buffer shl 5) or valIdx
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out.add(((buffer ushr bitsLeft) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    private fun bytesToHex(bytes: ByteArray, offset: Int, length: Int): String {
        val hexChars = "0123456789ABCDEF"
        val sb = StringBuilder(length * 2)
        for (i in offset until (offset + length)) {
            val v = bytes[i].toInt() and 0xFF
            sb.append(hexChars[v ushr 4])
            sb.append(hexChars[v and 0x0F])
        }
        return sb.toString()
    }
}
