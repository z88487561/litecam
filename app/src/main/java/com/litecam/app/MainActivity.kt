package com.litecam.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.litecam.app.ui.camera.CameraScreen
import com.litecam.app.ui.camera.CameraViewModel
import com.litecam.app.ui.settings.SettingsScreen
import com.litecam.app.ui.theme.LiteCamTheme

class MainActivity : ComponentActivity() {
    private val vm: CameraViewModel by viewModels { CameraViewModel.Factory }

    /** 相機權限狀態；onResume 會重新檢查（使用者可能剛從系統設定授權回來）。 */
    private var granted by mutableStateOf(false)
    private val permPrefs by lazy { getSharedPreferences("litecam_perm", MODE_PRIVATE) }
    /** 已經跳出過一次系統授權視窗（持久化，用來判斷「被永久拒絕」）。 */
    private var askedOnce by mutableStateOf(false)

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun hasMicrophonePermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** 長按縮圖：用 REVIEW 開最後一張照片，可在系統相簿左右滑動。 */
    private fun openLatestPhoto() {
        val uri = vm.lastPhoto() ?: return openGalleryApp()
        val type = contentResolver.getType(uri) ?: "image/*"
        for (action in listOf("com.android.camera.action.REVIEW", "android.provider.action.REVIEW", Intent.ACTION_VIEW)) {
            val intent = Intent(action).setDataAndType(uri, type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        openGalleryApp()
    }

    /** 像點桌面圖示一樣開啟相簿 App；依序嘗試，全部失敗才退回「開圖片清單」。 */
    private fun openGalleryApp() {
        val byCategory = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)
        val byViewer = Intent(Intent.ACTION_VIEW)
            .setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
        val packages = listOfNotNull(
            packageManager.resolveActivity(byCategory, 0)?.activityInfo?.packageName,
            packageManager.resolveActivity(byViewer, 0)?.activityInfo?.packageName,
            "com.sec.android.gallery3d",
        )
        val intents = packages.mapNotNull { packageManager.getLaunchIntentForPackage(it) } +
            byCategory +
            Intent(Intent.ACTION_VIEW).setDataAndType(
                Uri.parse("content://media/external/images/media"), "vnd.android.cursor.dir/image"
            )
        val opened = intents.any { runCatching { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
        if (!opened) Toast.makeText(this, "無法開啟相簿 App", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val t0 = SystemClock.elapsedRealtime()
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // 預覽出第一幀就收起啟動畫面；最久 1.2 秒（例如尚未授權時）
        splash.setKeepOnScreenCondition {
            !vm.ui.value.previewReady && SystemClock.elapsedRealtime() - t0 < 1200
        }
        enableEdgeToEdge()
        granted = hasCameraPermission()
        askedOnce = permPrefs.getBoolean("askedCamera", false)
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            LiteCamTheme(settings.themeMode) { Root() }
        }
    }

    @Composable
    private fun Root() {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            granted = it
            askedOnce = true
            permPrefs.edit().putBoolean("askedCamera", true).apply()
        }
        val microphoneLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            vm.startVideo(allowed)
            if (!allowed) Toast.makeText(this@MainActivity, "未授予麥克風，將錄製無聲影片", Toast.LENGTH_SHORT).show()
        }
        LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

        val settings by vm.settings.collectAsStateWithLifecycle()
        var showSettings by remember { mutableStateOf(false) }
        LaunchedEffect(showSettings) { vm.setInSettings(showSettings) }
        // 進相簿或設定頁都要關閉相機：預覽已經看不到，不必讓相機在背景繼續跑（耗電、發熱）
        LaunchedEffect(showSettings) { if (showSettings) vm.releaseCamera() }
        BackHandler(enabled = showSettings) { showSettings = false }

        when {
            !granted -> Column(
                Modifier.fillMaxSize().background(Color.Black),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 被永久拒絕（按過一次、系統不再跳視窗）→ 導到系統的應用程式設定頁
                val permanentlyDenied = askedOnce &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(this@MainActivity, Manifest.permission.CAMERA)
                Text("需要相機權限才能拍照", color = Color.White)
                if (permanentlyDenied) {
                    Text("相機權限已被關閉，請到系統設定開啟", color = Color.White)
                    Button(onClick = {
                        startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
                        )
                    }) { Text("開啟系統設定") }
                } else {
                    Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("授予權限") }
                }
            }
            showSettings -> SettingsScreen(vm = vm, onBack = { showSettings = false })
            else -> Box(Modifier.fillMaxSize()) {
                CameraScreen(
                    vm = vm,
                    onOpenSettings = { if (!vm.ui.value.busyRecording) showSettings = true },
                    onOpenGallery = { if (!vm.ui.value.busyRecording) openGalleryApp() },
                    onLongPressGallery = { if (!vm.ui.value.busyRecording) openLatestPhoto() },
                    onRequestVideo = {
                        if (hasMicrophonePermission()) vm.startVideo(true)
                        else microphoneLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        granted = hasCameraPermission()
        vm.refreshThumb()
        vm.refreshGroup()
    }

    override fun onPause() {
        vm.stopVideoIfRecording()   // 要在相機被系統停掉之前收尾，影片才存得下來
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        vm.onAppStopped()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (vm.onVolumeKeyDown(keyCode == KeyEvent.KEYCODE_VOLUME_UP, event.repeatCount)) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (vm.onVolumeKeyUp()) return true
        }
        return super.onKeyUp(keyCode, event)
    }
}
