package com.litecam.app.capture

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile

class ImageSaver(private val context: Context) {

    /** 優先存到使用者指定資料夾（SAF），失敗則退回 Pictures/LiteCam。 */
    fun save(bytes: ByteArray, displayName: String, treeUri: String?): Uri {
        if (treeUri != null) {
            runCatching { saveToTree(bytes, displayName, Uri.parse(treeUri)) }
                .getOrNull()?.let { return it }
        }
        return saveToMediaStore(bytes, displayName)
    }

    private fun saveToTree(bytes: ByteArray, name: String, tree: Uri): Uri? {
        val dir = DocumentFile.fromTreeUri(context, tree)?.takeIf { it.canWrite() } ?: return null
        val file = dir.createFile("image/jpeg", name.removeSuffix(".jpg")) ?: return null
        context.contentResolver.openOutputStream(file.uri)?.use { it.write(bytes) } ?: return null
        return file.uri
    }

    private fun saveToMediaStore(bytes: ByteArray, name: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/LiteCam")
            put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("無法建立檔案")
        resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("無法寫入檔案")
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }
}
