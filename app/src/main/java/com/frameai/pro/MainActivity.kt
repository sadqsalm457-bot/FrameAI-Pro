package com.frameai.pro

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.frameai.pro.core.permissions.PermissionManager
import com.frameai.pro.ui.screens.CameraScreen
import com.frameai.pro.ui.screens.PermissionScreen
import com.frameai.pro.ui.theme.FrameAITheme
import com.frameai.pro.ui.theme.ObsidianBg

/**
 * Single-activity host using edge-to-edge immersive dark viewfinder styling.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        configureImmersiveBars()

        setContent {
            FrameAITheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = ObsidianBg
                ) {
                    var hasCameraPermission by remember {
                        mutableStateOf(PermissionManager.hasCameraPermission(this))
                    }

                    if (hasCameraPermission) {
                        CameraScreen()
                    } else {
                        PermissionScreen(
                            onPermissionsGranted = {
                                hasCameraPermission = PermissionManager.hasCameraPermission(this)
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        configureImmersiveBars()
    }

    private fun configureImmersiveBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.navigationBars())
    }
}
