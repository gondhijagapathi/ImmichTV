package com.jagapathi.immichtv.data

import coil3.ImageLoader
import com.jagapathi.immichtv.ui.timeline.clearThumbHashCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.Locale
import javax.inject.Provider

/** Reports and clears local photo/thumbnail caches used by Coil and ThumbHash. */
interface MediaCacheManager {
    suspend fun diskCacheSizeBytes(): Long
    suspend fun clearCaches()
}

class CoilMediaCacheManager(
    private val imageCacheDir: File,
    private val imageLoader: Provider<ImageLoader>,
    private val mediaHttpClient: Provider<OkHttpClient>
) : MediaCacheManager {

    override suspend fun diskCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        directorySizeBytes(imageCacheDir)
    }

    override suspend fun clearCaches() {
        // Cancel in-flight media requests first so responses for the previous profile or pre-clear
        // requests can't finish and repopulate the caches right after they are cleared.
        mediaHttpClient.get().dispatcher.cancelAll()
        clearThumbHashCache()
        val loader = imageLoader.get()
        loader.memoryCache?.clear()
        withContext(Dispatchers.IO) {
            loader.diskCache?.clear()
        }
    }

    companion object {
        private val JOURNAL_FILES = setOf("journal", "journal.tmp", "journal.bkp")

        internal fun directorySizeBytes(root: File): Long {
            if (!root.exists()) return 0L
            var total = 0L
            val stack = ArrayDeque<File>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val current = stack.removeLast()
                val children = current.listFiles() ?: continue
                for (child in children) {
                    if (child.isDirectory) {
                        stack.add(child)
                    } else if (child.isFile && child.name !in JOURNAL_FILES) {
                        total += child.length()
                    }
                }
            }
            return total
        }

        fun formatByteSize(bytes: Long, locale: Locale = Locale.getDefault()): String {
            val safe = bytes.coerceAtLeast(0L)
            return when {
                safe < 1_024L -> "$safe B"
                safe < 1_024L * 1_024L -> String.format(locale, "%.1f KB", safe / 1_024.0)
                safe < 1_024L * 1_024L * 1_024L -> String.format(locale, "%.1f MB", safe / (1_024.0 * 1_024.0))
                else -> String.format(locale, "%.2f GB", safe / (1_024.0 * 1_024.0 * 1_024.0))
            }
        }
    }
}
