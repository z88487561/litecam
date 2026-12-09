package com.litecam.app.filter

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayInputStream
import java.io.File

/** 使用者匯入的 LUT 存在 app 私有資料夾（files/luts/）。濾鏡 id 格式：`lut:名稱`。 */
class LutRepository(private val context: Context) {
    private val dir: File get() = File(context.filesDir, "luts").apply { mkdirs() }
    private val cache = HashMap<String, Lut3D>()

    fun names(): List<String> =
        dir.listFiles { f -> f.extension.equals("cube", true) }
            ?.map { it.nameWithoutExtension }?.sorted() ?: emptyList()

    fun load(id: String?): Lut3D? {
        if (!isLut(id)) return null
        val name = id!!.removePrefix(PREFIX)
        synchronized(cache) { cache[name]?.let { return it } }
        val f = File(dir, "$name.cube")
        if (!f.exists()) return null
        val lut = runCatching { f.inputStream().use { CubeLut.parse(it) } }.getOrNull() ?: return null
        synchronized(cache) { cache[name] = lut }
        return lut
    }

    /** 匯入並驗證；成功回傳濾鏡 id，失敗丟出例外（訊息可直接顯示）。 */
    fun import(uri: Uri): String {
        val resolver = context.contentResolver
        val display = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "lut.cube"
        val name = display.removeSuffix(".cube").removeSuffix(".CUBE")
            .replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "_").trim().take(40).ifBlank { "lut" }

        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("無法讀取檔案")
        CubeLut.parse(ByteArrayInputStream(bytes))   // 先驗證，格式不對就不存
        File(dir, "$name.cube").writeBytes(bytes)
        synchronized(cache) { cache.remove(name) }
        return PREFIX + name
    }

    /** 重新命名；成功回傳新的濾鏡 id。 */
    fun rename(oldId: String, newName: String): String {
        val old = oldId.removePrefix(PREFIX)
        val name = newName.replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "_").trim().take(40)
        require(name.isNotBlank()) { "名稱不能是空的" }
        if (name == old) return oldId
        val target = File(dir, "$name.cube")
        require(!target.exists()) { "已經有同名的 LUT" }
        check(File(dir, "$old.cube").renameTo(target)) { "重新命名失敗" }
        synchronized(cache) { cache.remove(old); cache.remove(name) }
        return PREFIX + name
    }

    fun delete(id: String) {
        val name = id.removePrefix(PREFIX)
        File(dir, "$name.cube").delete()
        synchronized(cache) { cache.remove(name) }
    }

    companion object {
        const val PREFIX = "lut:"
        fun isLut(id: String?): Boolean = id != null && id.startsWith(PREFIX)
    }
}
