package com.jagapathi.immichtv.data

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

class MediaCacheManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `formatByteSize formats bytes, KB, MB, and GB cleanly and clamps negative values`() {
        val locale = Locale.US
        assertEquals("0 B", CoilMediaCacheManager.formatByteSize(-10L, locale))
        assertEquals("0 B", CoilMediaCacheManager.formatByteSize(0L, locale))
        assertEquals("512 B", CoilMediaCacheManager.formatByteSize(512L, locale))
        assertEquals("1.5 KB", CoilMediaCacheManager.formatByteSize(1_536L, locale))
        assertEquals("2.5 MB", CoilMediaCacheManager.formatByteSize(2_621_440L, locale))
        assertEquals("1.50 GB", CoilMediaCacheManager.formatByteSize(1_610_612_736L, locale))
    }

    @Test
    fun `directorySizeBytes sums cached files recursively and ignores DiskLruCache journal files`() {
        val root = tempFolder.newFolder("image_cache")
        File(root, "journal").writeBytes(ByteArray(4_096))
        File(root, "journal.tmp").writeBytes(ByteArray(1_024))
        File(root, "journal.bkp").writeBytes(ByteArray(2_048))

        // Only journal metadata exists -> cleared cache reports 0 B.
        assertEquals(0L, CoilMediaCacheManager.directorySizeBytes(root))

        // Real cached images in root and subdirectories are counted.
        File(root, "abc123.0").writeBytes(ByteArray(1_500))
        val nested = File(root, "nested").apply { mkdirs() }
        File(nested, "def456.1").writeBytes(ByteArray(2_500))
        assertEquals(4_000L, CoilMediaCacheManager.directorySizeBytes(root))

        // Missing directory safely reports 0 B.
        assertEquals(0L, CoilMediaCacheManager.directorySizeBytes(File(root, "does_not_exist")))
    }
}
