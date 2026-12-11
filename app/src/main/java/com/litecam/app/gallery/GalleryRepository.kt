package com.litecam.app.gallery

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile

class GalleryItem(
    val uri: Uri,
    val name: String,
    val dateMs: Long,
    val sizeBytes: Long,
    /** 顯示用的位置（例如 DCIM/LiteCam/）。 */
    val folder: String = "",
)

/** 列出 LiteCam 拍的照片：預設資料夾（DCIM/LiteCam，也包含舊版存在 Pictures/LiteCam 的照片）＋使用者指定的資料夾，新的在前。 */
class GalleryRepository(private val context: Context) {

    fun list(treeUri: String?): List<GalleryItem> {
        val out = mutableListOf<GalleryItem>()

        runCatching {
            val base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val proj = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.RELATIVE_PATH,
            )
            context.contentResolver.query(
                base, proj,
                "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
                arrayOf("DCIM/LiteCam%", "Pictures/LiteCam%"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    out += GalleryItem(
                        ContentUris.withAppendedId(base, c.getLong(0)),
                        c.getString(1) ?: "",
                        c.getLong(2) * 1000L,
                        c.getLong(3),
                        c.getString(4) ?: "",
                    )
                }
            }
        }

        if (treeUri != null) {
            runCatching {
                val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
                // 分組資料夾：根目錄＋底下一層子資料夾（例如 20261211-1）
                fun addImages(dir: DocumentFile, label: String) {
                    dir.listFiles()
                        .filter { it.isFile && it.type?.startsWith("image/") == true }
                        .forEach { out += GalleryItem(it.uri, it.name ?: "", it.lastModified(), it.length(), label) }
                }
                if (root != null) {
                    addImages(root, "自訂資料夾")
                    root.listFiles().filter { it.isDirectory }.forEach { addImages(it, "自訂資料夾/${it.name ?: ""}") }
                }
            }
        }
        return out.sortedByDescending { it.dateMs }   // 穩定排序：同一秒內維持查詢順序（新→舊）
    }

    fun delete(item: GalleryItem): Boolean = runCatching {
        val r = context.contentResolver
        if (item.uri.authority == MediaStore.AUTHORITY) r.delete(item.uri, null, null) > 0
        else DocumentsContract.deleteDocument(r, item.uri)
    }.getOrDefault(false)
}
