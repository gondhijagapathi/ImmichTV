package com.jagapathi.immichtv.data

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
}
