package com.modstudio.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.modstudio.app.ui.navigation.ModStudioRoot
import com.modstudio.app.ui.theme.ModStudioTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as ModStudioApp).container
        setContent {
            ModStudioTheme {
                ModStudioRoot(container)
            }
        }
    }
}
