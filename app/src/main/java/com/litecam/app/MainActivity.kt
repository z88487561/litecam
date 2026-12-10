package com.litecam.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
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
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.litecam.app.settings.GalleryMode
import com.litecam.app.ui.camera.CameraScreen
import com.litecam.app.ui.camera.CameraViewModel
import com.litecam.app.ui.gallery.GalleryScreen
import com.litecam.app.ui.settings.SettingsScreen
import com.litecam.app.ui.theme.LiteCamTheme

class MainActivity : ComponentActivity() {
    private val vm: CameraViewModel by viewModels { CameraViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        val t0 = SystemClock.elapsedRealtime()
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // 預覽出第一幀就收起啟動畫面；最久 1.2 秒（例如尚未授權時）
        splash.setKeepOnScreenCondition {
            !vm.ui.value.previewReady && SystemClock.elapsedRealtime() - t0 < 1200
        }
        enableEdgeToEdge()
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            LiteCamTheme(settings.themeMode) { Root() }
        }
    }

    @Composable
    private fun Root() {
        var granted by remember {
            mutableStateOf(
                ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
            )
        }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            granted = it
        }
        LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

        val settings by vm.settings.collectAsStateWithLifecycle()
        var showSettings by remember { mutableStateOf(false) }
        var showGallery by remember { mutableStateOf(false) }
        LaunchedEffect(showSettings, showGallery) { vm.setInSettings(showSettings || showGallery) }
        BackHandler(enabled = showSettings || showGallery) { showSettings = false; showGallery = false }

        when {
            !granted -> Column(
                Modifier.fillMaxSize().background(Color.Black),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("需要相機權限才能拍照", color = Color.White)
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("授予權限") }
            }
            showSettings -> SettingsScreen(vm = vm, onBack = { showSettings = false })
            showGallery -> GalleryScreen(vm = vm, onBack = { showGallery = false })
            else -> Box(Modifier.fillMaxSize()) {
                CameraScreen(
                    vm = vm,
                    onOpenSettings = { showSettings = true },
                    onOpenGallery = {
                        when (settings.galleryMode) {
                            GalleryMode.BUILTIN -> showGallery = true
                            GalleryMode.SYSTEM_VIEW -> vm.lastPhotoUri()?.let { openGallery(it) } ?: run { showGallery = true }
                            GalleryMode.SYSTEM_APP -> if (!openGalleryApp()) showGallery = true
                        }
                    },
                )
            }
        }
    }

    private fun openGallery(uri: Uri) {
        runCatching {
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "image/jpeg")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshThumb()
    }

    override fun onStop() {
        super.onStop()
        vm.onAppStopped()
    }

    private fun openGalleryApp(): Boolean = runCatching {
        startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY))
        true
    }.getOrDefault(false)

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
