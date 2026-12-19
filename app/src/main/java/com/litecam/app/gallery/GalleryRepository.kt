package com.litecam.app.gallery

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore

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
                // RELATIVE_PATH 一律以 / 結尾；用 "LiteCam/%" 才不會誤抓到 DCIM/LiteCamera 之類的別人資料夾
                arrayOf("DCIM/LiteCam/%", "Pictures/LiteCam/%"),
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

        if (treeUri != null) listTreeFast(Uri.parse(treeUri), out)
        return out.sortedByDescending { it.dateMs }   // 穩定排序：同一秒內維持查詢順序（新→舊）
    }

    /** 直接透過 DocumentsContract 一次查詢取得資料夾內所有欄位，避免 DocumentFile 逐筆 IPC 查詢拖慢載入。 */
    private fun listTreeFast(tree: Uri, out: MutableList<GalleryItem>) {
        runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(tree)
            val subDirs = mutableListOf<Pair<String, String>>()
            queryChildren(tree, rootDocId, "自訂資料夾", out, subDirs)
            for ((docId, name) in subDirs) {
                queryChildren(tree, docId, "自訂資料夾/$name", out, null)
            }
        }
    }

    private fun queryChildren(
        tree: Uri,
        parentDocId: String,
        label: String,
        out: MutableList<GalleryItem>,
        subDirs: MutableList<Pair<String, String>>?,
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocId)
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        context.contentResolver.query(childrenUri, proj, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: ""
                val mime = c.getString(2) ?: ""
                when {
                    mime == DocumentsContract.Document.MIME_TYPE_DIR -> subDirs?.add(id to name)
                    mime.startsWith("image/") -> {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        out += GalleryItem(uri, name, c.getLong(3), c.getLong(4), label)
                    }
                }
            }
        }
    }

    fun delete(item: GalleryItem): Boolean = runCatching {
        val r = context.contentResolver
        if (item.uri.authority == MediaStore.AUTHORITY) r.delete(item.uri, null, null) > 0
        else DocumentsContract.deleteDocument(r, item.uri)
    }.getOrDefault(false)
}
