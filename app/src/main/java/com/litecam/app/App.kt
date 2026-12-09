package com.litecam.app

import android.app.Application
import com.litecam.app.camera.CameraController
import com.litecam.app.camera.CameraXController
import com.litecam.app.capture.ImageSaver
import com.litecam.app.filter.LutGlProvider
import com.litecam.app.gallery.GalleryRepository
import com.litecam.app.filter.LutRepository
import com.litecam.app.capture.PhotoPipeline
import com.litecam.app.sensor.LevelSensor
import com.litecam.app.settings.SettingsRepository
import com.litecam.app.sound.ShutterSound

/** 手動注入容器（不用 Hilt/Koin，減少冷啟動負擔）。 */
class AppContainer(app: Application) {
    val settings = SettingsRepository(app)
    val luts = LutRepository(app)
    val camera: CameraController = CameraXController(app, LutGlProvider())
    val saver = ImageSaver(app)
    val gallery = GalleryRepository(app)
    val pipeline = PhotoPipeline()          // P3/P4：在這裡掛 PhotoProcessor（美化、浮水印…）
    val sound = ShutterSound(app)           // 內部 lazy，第一幀後才真正載入
    val level = LevelSensor(app)
}

class App : Application() {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        // 提早讓 CameraX 在背景初始化，縮短第一幀時間
        container.camera.prewarm()
    }
}
