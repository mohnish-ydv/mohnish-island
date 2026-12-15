package com.mohnish.island

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 100
            )
        }
        if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(
                arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), 101
            )
        }
        if (Prefs.masterEnabled) {
            // Belt-and-braces for force-stop-then-reopen: torch
            // callback registers on this manual launch.
            FlashlightSource.start(this, from = "activity-create")
            IslandService.start(this)
            OverlayController.attach(this)
        }
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = Color.White) {
                    SettingsRoot()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (Prefs.masterEnabled) {
            FlashlightSource.start(this, from = "activity-resume")
            IslandService.start(this)
            OverlayController.attach(this)
            HeadsUpBlock.reapply(this, "app-open")
        }
    }
}
