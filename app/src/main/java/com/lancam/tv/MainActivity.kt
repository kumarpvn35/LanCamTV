package com.lancam.tv

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.lancam.tv.data.ConfigStore
import com.lancam.tv.ui.AppRoot
import com.lancam.tv.ui.LanCamTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val store = ConfigStore(applicationContext)
        setContent { LanCamTheme { AppRoot(store) } }
    }
}
