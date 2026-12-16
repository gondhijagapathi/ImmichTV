package com.jagapathi.immichtv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Stores each signed-in profile's avatar in app-private storage so the profile picker can display
 * avatars offline, across multiple servers, and before any profile is active — without exposing
 * inactive session tokens to Coil's shared interceptor.
 */
class ProfileAvatarStore(private val directory: File) {

    private val fileMutex = Mutex()
    private val fileNames = ConcurrentHashMap<String, String>()
    private val _versions = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Increments per profile ID whenever its cached avatar is saved or removed, to refresh Coil keys. */
    val versions: StateFlow<Map<String, Long>> = _versions.asStateFlow()

    fun existingFileFor(profileId: String): File? = fileFor(profileId).takeIf { it.isFile && it.length() > 0L }

    fun hasFile(profileId: String): Boolean = existingFileFor(profileId) != null

    suspend fun save(profileId: String, bytes: ByteArray) {
        if (bytes.isEmpty()) {
            delete(profileId)
            return
        }
        fileMutex.withLock {
            withContext(Dispatchers.IO) {
                if (!directory.exists()) directory.mkdirs()
                val target = fileFor(profileId)
                val temp = File.createTempFile("${target.name}.", ".tmp", directory)
                try {
                    temp.writeBytes(bytes)
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                    }
                } finally {
                    if (temp.exists()) temp.delete()
                }
            }
            bumpVersion(profileId)
        }
    }

    suspend fun delete(profileId: String) {
        fileMutex.withLock {
            val removed = withContext(Dispatchers.IO) {
                val file = fileFor(profileId)
                file.exists() && file.delete()
            }
            if (removed) bumpVersion(profileId)
        }
    }

    /** Removes cached avatars whose profiles no longer exist (e.g. after a Keystore reset). */
    suspend fun pruneExcept(profileIds: Set<String>) {
        val keep = profileIds.mapTo(HashSet(profileIds.size)) { fileNameFor(it) }
        fileMutex.withLock {
            withContext(Dispatchers.IO) {
                directory.listFiles()?.forEach { file ->
                    if (file.isFile && file.name !in keep) file.delete()
                }
            }
        }
    }

    private fun fileFor(profileId: String): File = File(directory, fileNameFor(profileId))

    private fun fileNameFor(profileId: String): String = fileNames.computeIfAbsent(profileId) { id ->
        val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
        buildString(digest.size * 2 + 4) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX[value ushr 4])
                append(HEX[value and 0x0F])
            }
            append(".img")
        }
    }

    private fun bumpVersion(profileId: String) {
        _versions.update { current ->
            current + (profileId to (current[profileId] ?: 0L) + 1L)
        }
    }

    private companion object {
        const val HEX = "0123456789abcdef"
    }
}
