package com.litecam.app.capture

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import java.io.InputStream

data class SaveResult(val uri: Uri, val usedFallback: Boolean)

internal interface ImageStorage {
    fun createTreeFile(tree: Uri, name: String, folder: String?): Uri?
    fun writeTreeFile(uri: Uri, bytes: ByteArray)
    fun writeTreeStream(uri: Uri, input: InputStream) { writeTreeFile(uri, input.readBytes()) }
    fun deleteTreeFile(uri: Uri): Boolean
    fun insertMediaStore(name: String, folder: String?): Uri?
    fun writeMediaStore(uri: Uri, bytes: ByteArray)
    fun writeMediaStream(uri: Uri, input: InputStream) { writeMediaStore(uri, input.readBytes()) }
    fun publishMediaStore(uri: Uri): Boolean
    fun deleteMediaStore(uri: Uri): Boolean
}

class ImageSaver internal constructor(private val storage: ImageStorage) {
    constructor(context: Context) : this(AndroidImageStorage(context))

    /**
     * 優先存到使用者指定資料夾；該位置無法寫入時回傳已改存預設資料夾的結果。
     * folder：要存進的子資料夾（例如 20261211-1），null = 直接存在根目錄。
     */
    fun save(bytes: ByteArray, displayName: String, treeUri: String?, folder: String? = null): SaveResult {
        val sub = folder?.let(::sanitizeFolder)?.takeIf { it.isNotEmpty() }
        if (treeUri != null) {
            try {
                val uri = saveToTree(displayName, Uri.parse(treeUri), sub) { storage.writeTreeFile(it, bytes) }
                return SaveResult(uri, usedFallback = false)
            } catch (treeError: Exception) {
                Log.w(TAG, "Custom folder save failed; falling back to DCIM/LiteCam", treeError)
                try {
                    return SaveResult(saveToMediaStore(displayName, sub) { storage.writeMediaStore(it, bytes) }, usedFallback = true)
                } catch (fallbackError: Exception) {
                    fallbackError.addSuppressed(treeError)
                    throw fallbackError
                }
            }
        }
        return SaveResult(saveToMediaStore(displayName, sub) { storage.writeMediaStore(it, bytes) }, usedFallback = false)
    }

    /** 串流寫入檔案（適用於原圖保留、影片等大檔，避免一次讀進記憶體）。 */
    fun saveFile(file: File, displayName: String, treeUri: String?, folder: String? = null): SaveResult {
        val sub = folder?.let(::sanitizeFolder)?.takeIf { it.isNotEmpty() }
        if (treeUri != null) {
            try {
                val uri = saveToTree(displayName, Uri.parse(treeUri), sub) { dst ->
                    file.inputStream().use { input -> storage.writeTreeStream(dst, input) }
                }
                return SaveResult(uri, usedFallback = false)
            } catch (treeError: Exception) {
                Log.w(TAG, "Custom folder save failed; falling back to DCIM/LiteCam", treeError)
                try {
                    val uri = saveToMediaStore(displayName, sub) { dst ->
                        file.inputStream().use { input -> storage.writeMediaStream(dst, input) }
                    }
                    return SaveResult(uri, usedFallback = true)
                } catch (fallbackError: Exception) {
                    fallbackError.addSuppressed(treeError)
                    throw fallbackError
                }
            }
        }
        val uri = saveToMediaStore(displayName, sub) { dst ->
            file.inputStream().use { input -> storage.writeMediaStream(dst, input) }
        }
        return SaveResult(uri, usedFallback = false)
    }

    private inline fun saveToTree(name: String, tree: Uri, folder: String?, writeFn: (Uri) -> Unit): Uri {
        val uri = storage.createTreeFile(tree, name, folder)
            ?: throw IOException("無法在自訂資料夾建立檔案")
        try {
            writeFn(uri)
            return uri
        } catch (error: Exception) {
            try {
                if (!storage.deleteTreeFile(uri)) throw IOException("無法清理自訂資料夾中的未完成檔案")
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
    }

    private inline fun saveToMediaStore(name: String, folder: String?, writeFn: (Uri) -> Unit): Uri {
        val uri = storage.insertMediaStore(name, folder) ?: throw IOException("無法建立照片檔案")
        try {
            writeFn(uri)
            if (!storage.publishMediaStore(uri)) throw IOException("無法完成照片存檔")
            return uri
        } catch (error: Exception) {
            try {
                if (!storage.deleteMediaStore(uri)) throw IOException("無法清理未完成的照片檔案")
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
    }

    private class AndroidImageStorage(private val context: Context) : ImageStorage {
        private val resolver = context.contentResolver

        private fun mimeFor(name: String): String = when {
            name.endsWith(".png", ignoreCase = true) -> "image/png"
            name.endsWith(".webp", ignoreCase = true) -> "image/webp"
            name.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
            else -> "image/jpeg"
        }

        override fun createTreeFile(tree: Uri, name: String, folder: String?): Uri? {
            val root = DocumentFile.fromTreeUri(context, tree)?.takeIf { it.canWrite() } ?: return null
            val dir = if (folder == null) root else {
                root.findFile(folder)?.takeIf { it.isDirectory } ?: root.createDirectory(folder) ?: return null
            }
            val mime = mimeFor(name)
            val baseName = name.substringBeforeLast('.', name)
            return dir.createFile(mime, baseName)?.uri
        }

        override fun writeTreeFile(uri: Uri, bytes: ByteArray) {
            val output = resolver.openOutputStream(uri) ?: throw IOException("無法開啟自訂資料夾檔案")
            output.use { it.write(bytes) }
        }

        override fun writeTreeStream(uri: Uri, input: InputStream) {
            val output = resolver.openOutputStream(uri) ?: throw IOException("無法開啟自訂資料夾檔案")
            output.use { input.copyTo(it) }
        }

        override fun deleteTreeFile(uri: Uri): Boolean = DocumentsContract.deleteDocument(resolver, uri)

        override fun insertMediaStore(name: String, folder: String?): Uri? {
            val mime = mimeFor(name)
            val isVideo = mime.startsWith("video/")
            val relPath = if (folder == null) "DCIM/LiteCam" else "DCIM/LiteCam/$folder"
            val values = ContentValues().apply {
                if (isVideo) {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, mime)
                    put(MediaStore.Video.Media.RELATIVE_PATH, relPath)
                    put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis())
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                } else {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    put(MediaStore.Images.Media.RELATIVE_PATH, relPath)
                    put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val table = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            return resolver.insert(table, values)
        }

        override fun writeMediaStore(uri: Uri, bytes: ByteArray) {
            val output = resolver.openOutputStream(uri) ?: throw IOException("無法開啟照片檔案")
            output.use { it.write(bytes) }
        }

        override fun writeMediaStream(uri: Uri, input: InputStream) {
            val output = resolver.openOutputStream(uri) ?: throw IOException("無法開啟媒體檔案")
            output.use { input.copyTo(it) }
        }

        override fun publishMediaStore(uri: Uri): Boolean {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            return resolver.update(uri, values, null, null) > 0
        }

        override fun deleteMediaStore(uri: Uri): Boolean = resolver.delete(uri, null, null) > 0
    }

    /** 資料夾名稱不能含路徑符號與檔案系統保留字元。 */
    private fun sanitizeFolder(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trim('.')

    private companion object {
        const val TAG = "ImageSaver"
    }
}
