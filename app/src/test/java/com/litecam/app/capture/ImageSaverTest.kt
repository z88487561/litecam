package com.litecam.app.capture

import android.net.Uri
import android.app.Application
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImageSaverTest {
    @Test
    fun savesToCustomFolderWhenAvailable() {
        val storage = FakeImageStorage()

        val result = ImageSaver(storage).save(BYTES, "photo.jpg", TREE_URI.toString())

        assertEquals(TREE_FILE_URI, result.uri)
        assertFalse(result.usedFallback)
        assertEquals(1, storage.treeWrites)
        assertEquals(0, storage.mediaInserts)
    }

    @Test
    fun cleansPartialCustomFileAndReportsFallback() {
        val storage = FakeImageStorage().apply {
            treeWriteFailure = IOException("tree unavailable")
        }

        val result = ImageSaver(storage).save(BYTES, "photo.jpg", TREE_URI.toString())

        assertEquals(MEDIA_URI, result.uri)
        assertTrue(result.usedFallback)
        assertEquals(1, storage.treeDeletes)
        assertEquals(1, storage.mediaWrites)
        assertEquals(1, storage.mediaPublishes)
    }

    @Test
    fun deletesPendingMediaStoreItemWhenWriteFails() {
        val failure = IOException("disk full")
        val storage = FakeImageStorage().apply {
            mediaWriteFailure = failure
            mediaDeleteResult = false
        }

        val thrown = try {
            ImageSaver(storage).save(BYTES, "photo.jpg", null)
            throw AssertionError("Expected save to fail")
        } catch (error: IOException) {
            error
        }

        assertSame(failure, thrown)
        assertEquals(1, storage.mediaDeletes)
        assertEquals(0, storage.mediaPublishes)
        assertEquals(1, thrown.suppressed.size)
    }

    @Test
    fun deletesPendingMediaStoreItemWhenPublishFails() {
        val storage = FakeImageStorage().apply { publishResult = false }

        val thrown = try {
            ImageSaver(storage).save(BYTES, "photo.jpg", null)
            throw AssertionError("Expected save to fail")
        } catch (error: IOException) {
            error
        }

        assertTrue(thrown.message!!.contains("完成"))
        assertEquals(1, storage.mediaDeletes)
    }

    @Test
    fun passesSanitizedSubFolderToStorage() {
        val storage = FakeImageStorage()

        ImageSaver(storage).save(BYTES, "photo.jpg", null, "20261211-2")
        assertEquals("20261211-2", storage.lastMediaFolder)

        ImageSaver(storage).save(BYTES, "photo.jpg", TREE_URI.toString(), "a/b:c")
        assertEquals("a_b_c", storage.lastTreeFolder)

        ImageSaver(storage).save(BYTES, "photo.jpg", null, null)
        assertEquals(null, storage.lastMediaFolder)
    }

    @Test
    fun savesFileViaStreamToTreeAndFallsBackOnError() {
        val tmp = java.io.File.createTempFile("litecam-stream-", ".mp4").apply {
            writeBytes(BYTES)
            deleteOnExit()
        }
        val okStorage = FakeImageStorage()
        val okResult = ImageSaver(okStorage).saveFile(tmp, "video.mp4", TREE_URI.toString(), "20261222-1")
        assertEquals(TREE_FILE_URI, okResult.uri)
        assertFalse(okResult.usedFallback)
        assertEquals(1, okStorage.treeWrites)

        val failStorage = FakeImageStorage().apply { treeWriteFailure = IOException("tree down") }
        val fallbackResult = ImageSaver(failStorage).saveFile(tmp, "video.mp4", TREE_URI.toString(), null)
        assertEquals(MEDIA_URI, fallbackResult.uri)
        assertTrue(fallbackResult.usedFallback)
        assertEquals(1, failStorage.mediaWrites)
        assertEquals(1, failStorage.mediaPublishes)
        tmp.delete()
    }

    private class FakeImageStorage : ImageStorage {
        var treeAvailable = true
        var treeWriteFailure: Exception? = null
        var mediaWriteFailure: Exception? = null
        var publishResult = true
        var mediaDeleteResult = true
        var treeWrites = 0
        var treeDeletes = 0
        var mediaInserts = 0
        var mediaWrites = 0
        var mediaPublishes = 0
        var mediaDeletes = 0

        var lastTreeFolder: String? = null
        var lastMediaFolder: String? = null

        override fun createTreeFile(tree: Uri, name: String, folder: String?): Uri? {
            lastTreeFolder = folder
            return if (treeAvailable) TREE_FILE_URI else null
        }

        override fun writeTreeFile(uri: Uri, bytes: ByteArray) {
            treeWrites++
            treeWriteFailure?.let { throw it }
        }

        override fun deleteTreeFile(uri: Uri): Boolean {
            treeDeletes++
            return true
        }

        override fun insertMediaStore(name: String, folder: String?): Uri {
            mediaInserts++
            lastMediaFolder = folder
            return MEDIA_URI
        }

        override fun writeMediaStore(uri: Uri, bytes: ByteArray) {
            mediaWrites++
            mediaWriteFailure?.let { throw it }
        }

        override fun publishMediaStore(uri: Uri): Boolean {
            mediaPublishes++
            return publishResult
        }

        override fun deleteMediaStore(uri: Uri): Boolean {
            mediaDeletes++
            return mediaDeleteResult
        }
    }

    private companion object {
        val BYTES = byteArrayOf(1, 2, 3)
        val TREE_URI: Uri = Uri.parse("content://documents/tree/photos")
        val TREE_FILE_URI: Uri = Uri.parse("content://documents/document/photo.jpg")
        val MEDIA_URI: Uri = Uri.parse("content://media/external/images/1")
    }
}
