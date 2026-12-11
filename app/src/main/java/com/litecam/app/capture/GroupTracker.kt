package com.litecam.app.capture

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 目前這一組的資訊：folder = 資料夾名稱（yyyyMMdd-序號），shots = 這組已拍張數。 */
data class GroupInfo(val folder: String, val seq: Int, val shots: Int)

/**
 * 分組資料夾：每天從 1 開始編號，拍第一張時才建立該組資料夾，
 * 按「下一組」後下一張才會落到新的資料夾。狀態存在 [Store]，重開 App 也會接續。
 */
class GroupTracker(private val store: Store) {
    interface Store {
        var day: String
        var seq: Int
        var shots: Int
    }

    private val _state = MutableStateFlow(read(null))
    val state: StateFlow<GroupInfo> = _state.asStateFlow()

    /** 日期跨日時把狀態歸零（回到今天的第 1 組）。 */
    @Synchronized
    fun refresh(today: String) {
        rollIfNewDay(today)
        _state.value = read(today)
    }

    /** 為「這一張」配置資料夾並把這組張數 +1。 */
    @Synchronized
    fun claim(today: String): String {
        rollIfNewDay(today)
        val folder = folderName(store.day, store.seq)
        store.shots += 1
        _state.value = read(today)
        return folder
    }

    /** 開始下一組。這組還沒有照片時不動作並回傳 false（避免產生空組）。 */
    @Synchronized
    fun next(today: String): Boolean {
        rollIfNewDay(today)
        if (store.shots <= 0) return false
        store.seq += 1
        store.shots = 0
        _state.value = read(today)
        return true
    }

    private fun rollIfNewDay(today: String) {
        if (store.day != today) {
            store.day = today
            store.seq = 1
            store.shots = 0
        }
    }

    private fun read(today: String?): GroupInfo {
        val day = store.day
        // 還沒有任何紀錄（或已跨日）時，預告的是今天的第 1 組
        if (today != null && day != today) return GroupInfo(folderName(today, 1), 1, 0)
        if (day.isEmpty()) return GroupInfo("", 1, 0)
        return GroupInfo(folderName(day, store.seq), store.seq, store.shots)
    }

    companion object {
        fun folderName(day: String, seq: Int) = "$day-$seq"
    }
}
