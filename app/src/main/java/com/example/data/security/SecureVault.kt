package com.example.data.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Multi-layer hardware-backed encrypted vault storing ALL keys, access state, profiles,
 * watch regions, TeamCode coordinates, and preferences merged inside a single opaque sealed
 * binary file (noBackupFilesDir/.sys_core.bin):
 *
 * Layer 1: GZIP compression of payload
 * Layer 2: Device & APK-signature bound AES-256-GCM inner encryption
 * Layer 3: Android Keystore hardware-backed AES-256-GCM outer encryption
 * Layer 4: HMAC-SHA256 full-envelope tamper seal (magic + version + salt + HMAC + IV + ciphertext)
 *
 * Any byte tampering, file replacement, or cross-device file copy fails verification and
 * triggers automatic vault wipe & clean reset.
 */
class SecureVault(context: Context) {
    private val appContext = context.applicationContext
    private val vaultFile: File = File(appContext.noBackupFilesDir, VAULT_FILE_NAME).also {
        it.parentFile?.mkdirs()
    }
    private val secureRandom = SecureRandom()
    private val lock = Any()

    // Split obfuscated vault pepper shards (never stored as plain string constants)
    private val pepperA = intArrayOf(
        0x72, 0x3D, 0xA9, 0x41, 0xE5, 0x18, 0x8C, 0x55,
        0x2A, 0x91, 0x67, 0xDF, 0x34, 0xB8, 0x0E, 0x79
    )
    private val pepperB = intArrayOf(
        0x3F, 0x76, 0xEA, 0x05, 0xB1, 0x5E, 0xCD, 0x14,
        0x6B, 0xD2, 0x28, 0x9A, 0x77, 0xFE, 0x49, 0x32
    )

    @Synchronized
    fun readStateJson(): JSONObject = synchronized(lock) {
        if (!vaultFile.exists()) return JSONObject()
        val raw = runCatching { vaultFile.readBytes() }.getOrNull() ?: return JSONObject()
        val minSize = MAGIC_HEADER.size + 1 + SALT_LEN + HMAC_LEN + IV_LENGTH + 16
        if (raw.size < minSize) {
            wipeVaultFileLocked()
            return JSONObject()
        }

        // Verify magic header & version
        for (i in MAGIC_HEADER.indices) {
            if (raw[i] != MAGIC_HEADER[i]) {
                wipeVaultFileLocked()
                return JSONObject()
            }
        }
        val version = raw[MAGIC_HEADER.size]
        if (version != FORMAT_VERSION) {
            wipeVaultFileLocked()
            return JSONObject()
        }

        val saltOffset = MAGIC_HEADER.size + 1
        val hmacOffset = saltOffset + SALT_LEN
        val outerOffset = hmacOffset + HMAC_LEN

        val salt = raw.copyOfRange(saltOffset, hmacOffset)
        val expectedHmac = raw.copyOfRange(hmacOffset, outerOffset)
        val outerPayload = raw.copyOfRange(outerOffset, raw.size)

        // Verify full-envelope HMAC-SHA256 before attempting decryption
        val integrityKey = deriveSubKey(salt, DOMAIN_HMAC)
        val actualHmac = computeHmac(integrityKey, salt, outerPayload)
        integrityKey.fill(0)
        if (!MessageDigest.isEqual(expectedHmac, actualHmac)) {
            wipeVaultFileLocked()
            return JSONObject()
        }

        if (outerPayload.size <= IV_LENGTH) {
            wipeVaultFileLocked()
            return JSONObject()
        }

        val outerIv = outerPayload.copyOfRange(0, IV_LENGTH)
        val outerCipher = outerPayload.copyOfRange(IV_LENGTH, outerPayload.size)

        // Layer 3 decrypt (Android Keystore AES-256-GCM)
        val innerBlob = decryptGcm(getOrCreateHardwareKey(), outerIv, outerCipher) ?: run {
            wipeVaultFileLocked()
            return JSONObject()
        }

        if (innerBlob.size <= IV_LENGTH) {
            wipeVaultFileLocked()
            return JSONObject()
        }
        val innerIv = innerBlob.copyOfRange(0, IV_LENGTH)
        val innerCipher = innerBlob.copyOfRange(IV_LENGTH, innerBlob.size)

        // Layer 2 decrypt (device + signature bound AES-256-GCM)
        val innerKeyBytes = deriveSubKey(salt, DOMAIN_INNER)
        val compressed = try {
            decryptGcm(SecretKeySpec(innerKeyBytes, "AES"), innerIv, innerCipher)
        } finally {
            innerKeyBytes.fill(0)
        } ?: run {
            wipeVaultFileLocked()
            return JSONObject()
        }

        // Layer 1 decompress (GZIP)
        return try {
            val plainBytes = gunzip(compressed)
            JSONObject(String(plainBytes, Charsets.UTF_8))
        } catch (_: Throwable) {
            wipeVaultFileLocked()
            JSONObject()
        }
    }

    @Synchronized
    fun writeStateJson(json: JSONObject) = synchronized(lock) {
        try {
            val plainBytes = json.toString().toByteArray(Charsets.UTF_8)
            val compressed = gzip(plainBytes)

            val salt = ByteArray(SALT_LEN)
            secureRandom.nextBytes(salt)

            // Layer 2 encrypt (inner device + signature bound key)
            val innerKeyBytes = deriveSubKey(salt, DOMAIN_INNER)
            val (innerIv, innerCipher) = try {
                encryptGcm(SecretKeySpec(innerKeyBytes, "AES"), compressed)
            } finally {
                innerKeyBytes.fill(0)
            } ?: return

            val innerBlob = ByteArray(innerIv.size + innerCipher.size)
            System.arraycopy(innerIv, 0, innerBlob, 0, innerIv.size)
            System.arraycopy(innerCipher, 0, innerBlob, innerIv.size, innerCipher.size)

            // Layer 3 encrypt (outer Android Keystore AES-256-GCM key)
            val (outerIv, outerCipher) = encryptGcm(getOrCreateHardwareKey(), innerBlob) ?: return
            val outerPayload = ByteArray(outerIv.size + outerCipher.size)
            System.arraycopy(outerIv, 0, outerPayload, 0, outerIv.size)
            System.arraycopy(outerCipher, 0, outerPayload, outerIv.size, outerCipher.size)

            // Layer 4 seal (HMAC-SHA256 over salt + outerPayload)
            val integrityKey = deriveSubKey(salt, DOMAIN_HMAC)
            val hmac = try {
                computeHmac(integrityKey, salt, outerPayload)
            } finally {
                integrityKey.fill(0)
            }

            val totalLen = MAGIC_HEADER.size + 1 + SALT_LEN + HMAC_LEN + outerPayload.size
            val finalBlob = ByteBuffer.allocate(totalLen).apply {
                put(MAGIC_HEADER)
                put(FORMAT_VERSION)
                put(salt)
                put(hmac)
                put(outerPayload)
            }.array()

            val tmp = File(vaultFile.parentFile, VAULT_TMP_NAME)
            tmp.writeBytes(finalBlob)
            if (!tmp.renameTo(vaultFile)) {
                vaultFile.writeBytes(finalBlob)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun wipeVaultFile() = synchronized(lock) {
        wipeVaultFileLocked()
    }

    private fun wipeVaultFileLocked() {
        runCatching {
            if (vaultFile.exists()) {
                val len = vaultFile.length().toInt().coerceIn(0, 16384)
                if (len > 0) {
                    val noise = ByteArray(len)
                    secureRandom.nextBytes(noise)
                    vaultFile.writeBytes(noise)
                }
                vaultFile.delete()
            }
            File(vaultFile.parentFile, VAULT_TMP_NAME).delete()
        }
    }

    private fun deriveSubKey(salt: ByteArray, domain: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(decodePepper())
        md.update(salt)
        md.update(domain)
        md.update(resolveDeviceBindingMaterial())
        return md.digest()
    }

    private fun decodePepper(): ByteArray {
        return ByteArray(pepperA.size) { i ->
            (pepperA[i] xor pepperB[i] xor ((i * 19 + 0x4D) and 0xFF)).toByte()
        }
    }

    private fun resolveDeviceBindingMaterial(): ByteArray {
        val deviceId = DeviceInfoHelper.getStableDeviceId(appContext)
        val pkg = appContext.packageName
        val sigDigest = resolveSigningDigest()
        return "$pkg|$deviceId|$sigDigest".toByteArray(Charsets.UTF_8)
    }

    @Suppress("DEPRECATION")
    private fun resolveSigningDigest(): String {
        return runCatching {
            val pm = appContext.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val pkgInfo = pm.getPackageInfo(appContext.packageName, flags)
            val sigBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            } ?: return@runCatching "nosig"
            MessageDigest.getInstance("SHA-256")
                .digest(sigBytes)
                .joinToString("") { "%02x".format(it) }
                .take(24)
        }.getOrDefault("nosig")
    }

    private fun computeHmac(key: ByteArray, salt: ByteArray, payload: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        mac.update(MAGIC_HEADER)
        mac.update(FORMAT_VERSION)
        mac.update(salt)
        mac.update(payload)
        return mac.doFinal()
    }

    private fun getOrCreateHardwareKey(): SecretKey {
        try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
            ks.load(null)
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setKeySize(256)
                .build()
            gen.init(spec)
            return gen.generateKey()
        } catch (_: Throwable) {
            // Deterministic JVM fallback only when AndroidKeyStore is absent (Robolectric tests)
            val seed = "${appContext.packageName}::hw_fallback::v3".toByteArray(Charsets.UTF_8)
            val hash = MessageDigest.getInstance("SHA-256").digest(seed)
            return SecretKeySpec(hash, "AES")
        }
    }

    private fun encryptGcm(key: SecretKey, plain: ByteArray): Pair<ByteArray, ByteArray>? {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val cipherText = cipher.doFinal(plain)
            iv to cipherText
        } catch (_: Throwable) {
            null
        }
    }

    private fun decryptGcm(key: SecretKey, iv: ByteArray, cipherText: ByteArray): ByteArray? {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(cipherText)
        } catch (_: Throwable) {
            null
        }
    }

    private fun gzip(input: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream(input.size)
        GZIPOutputStream(baos).use { it.write(input) }
        return baos.toByteArray()
    }

    private fun gunzip(input: ByteArray): ByteArray {
        GZIPInputStream(ByteArrayInputStream(input)).use { return it.readBytes() }
    }

    companion object {
        private const val VAULT_FILE_NAME = ".sys_core.bin"
        private const val VAULT_TMP_NAME = ".sys_core.tmp"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "mycodehub_vault_aes256_v3"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
        private const val TAG_BITS = 128
        private const val SALT_LEN = 16
        private const val HMAC_LEN = 32
        private const val FORMAT_VERSION: Byte = 0x03
        private val MAGIC_HEADER = byteArrayOf(0x4D, 0x43, 0x48, 0x56) // MCHV
        private val DOMAIN_INNER = "inner-aes-256-v3".toByteArray(Charsets.UTF_8)
        private val DOMAIN_HMAC = "hmac-sha256-v3".toByteArray(Charsets.UTF_8)
    }
}
