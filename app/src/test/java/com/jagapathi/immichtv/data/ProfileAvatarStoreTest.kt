package com.jagapathi.immichtv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProfileAvatarStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `saves overwrites and deletes safely using hashed filenames and bumps versions`() = runBlocking {
        val dir = File(tempFolder.root, "avatars")
        val store = ProfileAvatarStore(dir)
        val id = "https://photos.example.com:2283/sub#../user-1"

        assertFalse(store.hasFile(id))
        assertNull(store.existingFileFor(id))

        store.save(id, byteArrayOf(1, 2, 3))
        val file = store.existingFileFor(id)
        assertNotNull(file)
        assertEquals(dir.canonicalPath, file!!.parentFile!!.canonicalPath)
        assertArrayEquals(byteArrayOf(1, 2, 3), file.readBytes())
        assertEquals(1L, store.versions.value[id])

        store.save(id, byteArrayOf(4, 5))
        assertArrayEquals(byteArrayOf(4, 5), store.existingFileFor(id)!!.readBytes())
        assertEquals(2L, store.versions.value[id])

        store.delete(id)
        assertFalse(store.hasFile(id))
        assertNull(store.existingFileFor(id))
        assertEquals(3L, store.versions.value[id])
    }

    @Test
    fun `pruneExcept removes only orphaned avatar files`() = runBlocking {
        val dir = File(tempFolder.root, "avatars")
        val store = ProfileAvatarStore(dir)
        store.save("keep", byteArrayOf(1))
        store.save("drop", byteArrayOf(2))

        store.pruneExcept(setOf("keep"))

        assertTrue(store.hasFile("keep"))
        assertFalse(store.hasFile("drop"))
    }

    @Test
    fun `concurrent saves and prunes do not corrupt kept avatars or leave temp files`() = runBlocking {
        val dir = File(tempFolder.root, "avatars")
        val store = ProfileAvatarStore(dir)
        val payloadA = ByteArray(1024) { 0x1A }
        val payloadB = ByteArray(1024) { 0x2B }

        val jobs = (0 until 30).map { i ->
            async(Dispatchers.Default) {
                when (i % 3) {
                    0 -> store.save("keep", payloadA)
                    1 -> store.save("keep", payloadB)
                    else -> {
                        store.save("ephemeral-$i", byteArrayOf(1, 2, 3))
                        store.pruneExcept(setOf("keep"))
                    }
                }
            }
        }
        jobs.awaitAll()
        store.pruneExcept(setOf("keep"))

        val stored = store.existingFileFor("keep")!!.readBytes()
        assertTrue(stored.contentEquals(payloadA) || stored.contentEquals(payloadB))
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }
}
