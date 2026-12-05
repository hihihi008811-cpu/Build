package com.modstudio.app

import android.app.Application
import android.content.Context
import android.net.Uri
import com.modstudio.app.data.apk.ApkSignerHelper
import com.modstudio.app.data.apk.PackageInstallerHelper
import com.modstudio.app.data.apk.ApkWorkspaceManager
import com.modstudio.app.data.export.OutputExporter
import com.modstudio.app.data.modpack.ModPackManager
import com.modstudio.app.data.modpack.PatchEngine
import com.modstudio.app.data.preset.PresetStore
import com.modstudio.app.data.remote.GeminiRepository
import com.modstudio.app.data.remote.GeneratedImage
import com.modstudio.app.data.security.ApiKeyManager
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** DI thủ công: đủ gọn cho app 1 module, thay bằng Hilt/Koin khi dự án lớn hơn. */
class AppContainer(val context: Context) {
    val keys = ApiKeyManager(context)

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)   // tạo ảnh có thể mất vài chục giây
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    val gemini = GeminiRepository(http, keys)
    val signer = ApkSignerHelper(context, keys)
    val workspace = ApkWorkspaceManager(context, signer)
    val presets = PresetStore(context)
    val exporter = OutputExporter(context)
    val patches = PatchEngine(workspace)
    val modpacks = ModPackManager(context, workspace, patches)
    val installer = PackageInstallerHelper(context, signer)

    /** File .zip/.apk/.xapk được mở từ app khác ("Mở bằng Mod Studio") – tab Mod sẽ nhận và xử lý. */
    val incoming = MutableStateFlow<Uri?>(null)

    /** Ảnh Gemini vừa tạo gần nhất – Editor có thể dùng lại để thay vào asset. */
    val lastGenerated = MutableStateFlow<GeneratedImage?>(null)
}

class ModStudioApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
