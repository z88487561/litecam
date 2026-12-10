package com.litecam.app.camera

/** num/den = 直向時的 寬/高。FULL 由 UI 依實際螢幕比例決定。 */
enum class AspectMode(val label: String, val num: Int, val den: Int) {
    R4_3("4:3", 3, 4),
    R16_9("16:9", 9, 16),
    R1_1("1:1", 1, 1),
    FULL("全螢幕", 0, 0);

    /** 感光元件實際取像用 16:9 還是 4:3（1:1 由 4:3 裁切、全螢幕由 16:9 裁切）。 */
    val use169: Boolean get() = this == R16_9 || this == FULL
}

enum class FlashSetting(val label: String) {
    OFF("⚡關"), AUTO("⚡自動"), ON("⚡開"), TORCH("🔦常亮")
}
