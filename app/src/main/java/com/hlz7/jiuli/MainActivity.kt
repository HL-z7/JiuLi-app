package com.hlz7.jiuli

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.runtime.RuntimeManager
import com.hlz7.jiuli.ui.AppearancePreferences
import com.hlz7.jiuli.ui.JiuLiApp
import com.hlz7.jiuli.ui.JiuLiTheme
import com.hlz7.jiuli.ui.LaunchTransition

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        val runtime = RuntimeManager.get(applicationContext)
        val protocols = ProtocolController.get(applicationContext)
        val preferences = AppearancePreferences(applicationContext)
        setContent {
            val appearance by preferences.state.collectAsStateWithLifecycle()
            JiuLiTheme(appearance) {
                LaunchTransition(appearance) { JiuLiApp(runtime, protocols, appearance, preferences::update) }
            }
        }
    }
}
