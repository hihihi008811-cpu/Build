package com.modstudio.app

import android.content.Intent
import android.net.Uri
import android.os.Build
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
        // Chỉ nhận file khi mở app mới; xoay màn hình (savedInstanceState != null) không nhận lại lần nữa.
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            ModStudioTheme {
                ModStudioRoot(container)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** "Mở bằng Mod Studio" / "Chia sẻ" một file .zip, .apk, .xapk từ trình quản lý file hay trình duyệt. */
    private fun handleIntent(i: Intent?) {
        if (i == null) return
        val uri: Uri? = when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri != null) (application as ModStudioApp).container.incoming.value = uri
    }
}
