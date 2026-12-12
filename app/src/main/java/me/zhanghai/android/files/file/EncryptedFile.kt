package me.zhanghai.android.files.file

import java8.nio.channels.SeekableByteChannel
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-encrypted file format: a 56-byte header (magic, salt, IV, password verifier) followed
 * by the content encrypted with AES-256-CTR, so any byte range can be decrypted independently.
 */
object EncryptedFile {
    const val EXTENSION = ".enc"
    private const val FIXED_SIZE = 8 + 16 + 16 + 16

    private val MAGIC = "MFENC001".toByteArray(Charsets.US_ASCII)
    private val MAGIC2 = "MFENC002".toByteArray(Charsets.US_ASCII)
    private const val MAX_NAME_BYTES = 1024
    private const val ITERATIONS = 50_000

    class Key(
        val keyBytes: ByteArray,
        val iv: ByteArray,
        val dataOffset: Long = FIXED_SIZE.toLong(),
        val originalName: String? = null
    )

    fun isEncryptedName(name: String): Boolean = name.endsWith(EXTENSION, ignoreCase = true)

    private fun deriveKey(password: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256))
            .encoded

    private fun verifier(keyBytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256")
            .digest(keyBytes + "verify".toByteArray(Charsets.US_ASCII))
            .copyOf(16)

    /** Creates a fresh header and the key for encrypting a new file. */
    fun newHeader(password: String, originalName: String? = null): Pair<ByteArray, Key> {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(16).also { random.nextBytes(it) }
        val keyBytes = deriveKey(password, salt)
        val nameBytes = originalName?.toByteArray(Charsets.UTF_8)?.takeIf { it.size <= MAX_NAME_BYTES }
            ?: ByteArray(0)
        val encryptedName = if (nameBytes.isEmpty()) nameBytes else nameCipher(keyBytes, iv).doFinal(nameBytes)
        val header = MAGIC2 + salt + iv + verifier(keyBytes) +
            byteArrayOf((nameBytes.size shr 8).toByte(), nameBytes.size.toByte()) + encryptedName
        return header to Key(
            keyBytes, iv, header.size.toLong(), if (nameBytes.isEmpty()) null else originalName
        )
    }

    private fun nameCipher(keyBytes: ByteArray, iv: ByteArray): Cipher {
        val nameIv = MessageDigest.getInstance("SHA-256")
            .digest(iv + "name".toByteArray(Charsets.US_ASCII)).copyOf(16)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(nameIv))
        return cipher
    }

    /** Returns the key, or null if the password is wrong. */
    @Throws(IOException::class)
    fun readKey(channel: SeekableByteChannel, password: String): Key? {
        channel.position(0)
        val header = readFully(channel, FIXED_SIZE)
        val isV2 = header.copyOfRange(0, 8).contentEquals(MAGIC2)
        if (!isV2 && !header.copyOfRange(0, 8).contentEquals(MAGIC)) {
            throw IOException("Not an encrypted file")
        }
        val salt = header.copyOfRange(8, 24)
        val iv = header.copyOfRange(24, 40)
        val expectedVerifier = header.copyOfRange(40, 56)
        val keyBytes = deriveKey(password, salt)
        if (!MessageDigest.isEqual(verifier(keyBytes), expectedVerifier)) {
            return null
        }
        if (!isV2) {
            return Key(keyBytes, iv)
        }
        val lengthBytes = readFully(channel, 2)
        val nameLength = ((lengthBytes[0].toInt() and 0xFF) shl 8) or (lengthBytes[1].toInt() and 0xFF)
        if (nameLength > MAX_NAME_BYTES) {
            throw IOException("Not an encrypted file")
        }
        val name = if (nameLength == 0) {
            null
        } else {
            String(nameCipher(keyBytes, iv).doFinal(readFully(channel, nameLength)), Charsets.UTF_8)
        }
        return Key(keyBytes, iv, (FIXED_SIZE + 2 + nameLength).toLong(), name)
    }

    @Throws(IOException::class)
    private fun readFully(channel: SeekableByteChannel, size: Int): ByteArray {
        val bytes = ByteArray(size)
        val buffer = ByteBuffer.wrap(bytes)
        while (buffer.hasRemaining()) {
            if (channel.read(buffer) == -1) {
                throw IOException("Not an encrypted file")
            }
        }
        return bytes
    }

    /** A cipher positioned at [position] bytes into the content (CTR is symmetric). */
    fun cipherAt(key: Key, position: Long): Cipher {
        val counter = key.iv.copyOf()
        var carry = position / 16
        var index = 15
        while (carry != 0L && index >= 0) {
            val sum = (counter[index].toInt() and 0xFF) + (carry and 0xFF).toInt()
            counter[index] = sum.toByte()
            carry = (carry ushr 8) + (sum ushr 8)
            --index
        }
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.keyBytes, "AES"), IvParameterSpec(counter))
        val skip = (position % 16).toInt()
        if (skip > 0) {
            cipher.update(ByteArray(skip))
        }
        return cipher
    }

    // Password remembered for this process only, to avoid asking for every file.
    @Volatile
    var rememberedPassword: String? = null
}
