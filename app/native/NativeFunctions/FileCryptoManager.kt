package com.package.name.nativefunctions

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

class FileCryptoManager {
    private val secureRandom = SecureRandom()

    suspend fun encryptFile(
        inputFile: File,
        outputFile: File,
        password: String,
        onProgress: suspend (Int) -> Unit,
    ) {
        validateFiles(inputFile, outputFile, password)

        val salt = ByteArray(SALT_LENGTH).also { secureRandom.nextBytes(it) }
        val secretKey = deriveAesKey(password, salt)

        val totalBytes = inputFile.length()
        var bytesProcessed = 0L
        var lastProgress = 0
        onProgress(0)

        try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            val buffer = ByteArray(CHUNK_SIZE)
            val iv = ByteArray(GCM_IV_LENGTH)

            FileInputStream(inputFile).use { fis ->
                FileOutputStream(outputFile).use { fos ->
                    DataOutputStream(fos).use { dos ->
                        dos.write(salt)

                        while (true) {
                            coroutineContext.ensureActive()
                            val bytesRead = fis.read(buffer)
                            if (bytesRead == -1) break

                            secureRandom.nextBytes(iv)
                            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                            val encryptedBytes = cipher.doFinal(buffer, 0, bytesRead)

                            dos.writeInt(encryptedBytes.size)
                            dos.write(iv)
                            dos.write(encryptedBytes)

                            bytesProcessed += bytesRead
                            val progress = computeProgress(bytesProcessed, totalBytes)
                            if (progress > lastProgress) {
                                lastProgress = progress
                                onProgress(progress)
                            }
                        }
                    }
                }
            }

            onProgress(100)
        } catch (t: Throwable) {
            deleteQuietly(outputFile)
            throw t
        }
    }

    suspend fun decryptFile(
        inputFile: File,
        outputFile: File,
        password: String,
        onProgress: suspend (Int) -> Unit,
    ) {
        validateFiles(inputFile, outputFile, password)
        onProgress(0)

        try {
            FileInputStream(inputFile).use { fis ->
                DataInputStream(fis).use { dis ->
                    val salt = ByteArray(SALT_LENGTH)
                    try {
                        dis.readFully(salt)
                    } catch (_: EOFException) {
                        throw IllegalArgumentException("Invalid file format")
                    }

                    val secretKey = deriveAesKey(password, salt)
                    val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                    val iv = ByteArray(GCM_IV_LENGTH)
                    val totalBytes = inputFile.length()
                    var bytesProcessed = SALT_LENGTH.toLong()
                    var lastProgress = 0

                    FileOutputStream(outputFile).use { fos ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val chunkSize = try {
                                dis.readInt()
                            } catch (_: EOFException) {
                                break
                            }

                            if (chunkSize <= 0 || chunkSize > MAX_ENCRYPTED_CHUNK_SIZE) {
                                throw IllegalArgumentException("Invalid encrypted chunk size: $chunkSize")
                            }

                            dis.readFully(iv)
                            val encryptedBytes = ByteArray(chunkSize)
                            dis.readFully(encryptedBytes)

                            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                            val decryptedBytes = cipher.doFinal(encryptedBytes)
                            fos.write(decryptedBytes)

                            bytesProcessed += CHUNK_HEADER_BYTES + chunkSize
                            val progress = computeProgress(bytesProcessed, totalBytes)
                            if (progress > lastProgress) {
                                lastProgress = progress
                                onProgress(progress)
                            }
                        }
                    }
                }
            }

            onProgress(100)
        } catch (t: Throwable) {
            deleteQuietly(outputFile)
            throw t
        }
    }

    suspend fun decryptElectronFile(
        inputFile: File,
        outputFile: File,
        password: String,
        onProgress: suspend (Int) -> Unit,
    ) {
        validateFiles(inputFile, outputFile, password)
        onProgress(0)

        try {
            val totalBytes = inputFile.length()
            if (totalBytes < ELECTRON_HEADER_LENGTH) {
                throw IllegalArgumentException("Invalid file header")
            }

            FileInputStream(inputFile).use { fis ->
                val header = ByteArray(ELECTRON_HEADER_LENGTH)
                var headerOffset = 0
                while (headerOffset < ELECTRON_HEADER_LENGTH) {
                    val read = fis.read(header, headerOffset, ELECTRON_HEADER_LENGTH - headerOffset)
                    if (read == -1) throw IllegalArgumentException("Invalid file header")
                    headerOffset += read
                }

                val salt = header.copyOfRange(0, SALT_LENGTH)
                val iv = header.copyOfRange(SALT_LENGTH, SALT_LENGTH + GCM_IV_LENGTH)
                val authTag = header.copyOfRange(SALT_LENGTH + GCM_IV_LENGTH, ELECTRON_HEADER_LENGTH)

                val secretKey = deriveAesKey(password, salt)
                val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))

                val buffer = ByteArray(STREAM_BUFFER_SIZE)
                var bytesProcessed = ELECTRON_HEADER_LENGTH.toLong()
                var lastProgress = 0

                FileOutputStream(outputFile).use { fos ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val bytesRead = fis.read(buffer)
                        if (bytesRead == -1) break

                        val decrypted = cipher.update(buffer, 0, bytesRead)
                        if (decrypted != null && decrypted.isNotEmpty()) {
                            fos.write(decrypted)
                        }

                        bytesProcessed += bytesRead
                        val progress = computeProgress(bytesProcessed, totalBytes)
                        if (progress > lastProgress) {
                            lastProgress = progress
                            onProgress(progress)
                        }
                    }

                    val finalBytes = cipher.doFinal(authTag)
                    if (finalBytes != null && finalBytes.isNotEmpty()) {
                        fos.write(finalBytes)
                    }
                }
            }

            onProgress(100)
        } catch (t: Throwable) {
            deleteQuietly(outputFile)
            throw t
        }
    }

    private fun validateFiles(inputFile: File, outputFile: File, password: String) {
        if (password.isBlank()) {
            throw IllegalArgumentException("Password cannot be empty")
        }
        if (!inputFile.exists() || !inputFile.isFile || !inputFile.canRead()) {
            throw IllegalArgumentException("Input file does not exist or cannot be read")
        }
        if (isSamePath(inputFile.path, outputFile.path)) {
            throw IllegalArgumentException("Input and output path must be different")
        }

        outputFile.parentFile?.mkdirs()
        if (outputFile.exists() && !outputFile.canWrite()) {
            throw IllegalArgumentException("Output file cannot be written")
        }
    }

    private fun deriveAesKey(password: String, salt: ByteArray): SecretKeySpec {
        val passwordChars = password.toCharArray()
        val spec = PBEKeySpec(passwordChars, salt, PBKDF2_ITERATIONS, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
            val encoded = factory.generateSecret(spec).encoded
            SecretKeySpec(encoded, AES_ALGORITHM)
        } finally {
            spec.clearPassword()
            passwordChars.fill('\u0000')
        }
    }

    private fun computeProgress(bytesProcessed: Long, totalBytes: Long): Int {
        if (totalBytes <= 0L) return 100
        return (((bytesProcessed.toDouble() / totalBytes) * 100).toInt()).coerceIn(0, 99)
    }

    private fun isSamePath(pathA: String, pathB: String): Boolean {
        return try {
            File(pathA).canonicalPath == File(pathB).canonicalPath
        } catch (_: Exception) {
            pathA == pathB
        }
    }

    private fun deleteQuietly(file: File) {
        runCatching {
            if (file.exists()) {
                file.delete()
            }
        }
    }

    companion object {
        const val CHUNK_SIZE = 1024 * 1024 * 4
        const val GCM_IV_LENGTH = 12
        const val SALT_LENGTH = 16
        const val GCM_TAG_LENGTH = 16
        const val ELECTRON_HEADER_LENGTH = SALT_LENGTH + GCM_IV_LENGTH + GCM_TAG_LENGTH
        const val STREAM_BUFFER_SIZE = 64 * 1024
        const val MAX_ENCRYPTED_CHUNK_SIZE = CHUNK_SIZE + 64
        private const val CHUNK_HEADER_BYTES = 4 + GCM_IV_LENGTH
        private const val PBKDF2_ITERATIONS = 100_000
        private const val KEY_BITS = 256
        private const val GCM_TAG_BITS = 128
        private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
        private const val AES_ALGORITHM = "AES"
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
