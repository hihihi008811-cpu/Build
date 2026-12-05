package com.modstudio.app.data.apk

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

data class InstallEvent(val success: Boolean, val message: String)

/** Gói đã cài trên máy có cùng package với bản mod hay không, và có cùng chữ ký không. */
data class InstalledState(val installed: Boolean, val versionName: String = "", val sameSigner: Boolean = false)

/** Nhận kết quả từ PackageInstaller (khai báo trong AndroidManifest). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> PackageInstallerHelper.post(InstallEvent(true, "Cài đặt thành công. Mở game để thử mod!"))
            else -> PackageInstallerHelper.post(InstallEvent(false, PackageInstallerHelper.explain(status, detail)))
        }
    }
}

/**
 * Cài bản mod bằng PackageInstaller (hỗ trợ cả APK đơn lẫn bộ split của XAPK/APKS) và các tiện ích
 * liên quan: kiểm tra chữ ký bản đã cài, mở màn hình gỡ bản gốc.
 */
class PackageInstallerHelper(private val context: Context, private val signer: ApkSignerHelper) {

    val events: SharedFlow<InstallEvent> = shared.asSharedFlow()

    /** @param bundle true nếu `file` là .xapk/.apks (zip chứa nhiều .apk), false nếu là một .apk. */
    suspend fun install(file: File, bundle: Boolean) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = installer.createSession(params)
        val session = installer.openSession(id)
        try {
            if (!bundle) {
                file.inputStream().use { writeApk(session, "base.apk", it, file.length()) }
            } else {
                var n = 0
                ZipFile(file).use { zip ->
                    for (e in zip.entries()) {
                        if (e.isDirectory || !e.name.endsWith(".apk", ignoreCase = true)) continue
                        zip.getInputStream(e).use { writeApk(session, "split_${n++}.apk", it, e.size) }
                    }
                }
                if (n == 0) throw IOException("Gói không chứa file .apk nào để cài.")
            }
            val cb = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
            val pending = PendingIntent.getBroadcast(
                context, id, cb, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pending.intentSender)
        } catch (t: Throwable) {
            session.abandon()
            throw t
        } finally {
            session.close()
        }
    }

    private fun writeApk(session: PackageInstaller.Session, name: String, input: InputStream, size: Long) {
        session.openWrite(name, 0, if (size > 0) size else -1).use { out ->
            input.copyTo(out, 64 * 1024)
            session.fsync(out)
        }
    }

    // ───────────── Chữ ký / gỡ bản gốc ─────────────

    /** SHA-256 chứng chỉ mà Mod Studio đang dùng để ký. */
    suspend fun ourCertSha256(): String = withContext(Dispatchers.IO) {
        val creds = signer.loadCredentials()
        sha256(creds.chain.first().encoded)
    }

    suspend fun stateOf(pkg: String): InstalledState = withContext(Dispatchers.IO) {
        if (pkg.isBlank() || pkg == "?") return@withContext InstalledState(false)
        val info = try {
            context.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (e: PackageManager.NameNotFoundException) {
            return@withContext InstalledState(false)
        } catch (e: Exception) {
            return@withContext InstalledState(false)
        }
        val ours = ourCertSha256()
        val signers = info.signingInfo?.apkContentsSigners.orEmpty()
        val same = signers.isNotEmpty() && signers.all { sha256(it.toByteArray()) == ours }
        InstalledState(true, info.versionName.orEmpty(), same)
    }

    /** Mở hộp thoại gỡ ứng dụng của hệ thống (cần khi bản đã cài khác chữ ký, vd bản từ CH Play). */
    fun requestUninstall(pkg: String) {
        val i = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
    }

    /** Mở thẳng game vừa cài (nếu có launcher intent). */
    fun launch(pkg: String): Boolean {
        val i = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    private fun sha256(b: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    companion object {
        private val shared = MutableSharedFlow<InstallEvent>(extraBufferCapacity = 8)

        fun post(e: InstallEvent) { shared.tryEmit(e) }

        fun explain(status: Int, detail: String): String {
            val base = when (status) {
                PackageInstaller.STATUS_FAILURE_ABORTED -> "Bạn đã huỷ cài đặt."
                PackageInstaller.STATUS_FAILURE_BLOCKED -> "Hệ thống chặn cài đặt (Play Protect / chính sách thiết bị). Tắt tạm \"Quét ứng dụng\" của Play Protect rồi thử lại."
                PackageInstaller.STATUS_FAILURE_CONFLICT -> "Xung đột với bản đã cài (khác chữ ký). Hãy gỡ bản gốc (CH Play) trước rồi cài lại."
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Gói không tương thích với máy này (ABI / phiên bản Android)."
                PackageInstaller.STATUS_FAILURE_INVALID -> "Gói bị lỗi hoặc ký sai. Thử đóng gói lại; nếu là XAPK/APKS hãy kiểm tra đủ các split."
                PackageInstaller.STATUS_FAILURE_STORAGE -> "Không đủ bộ nhớ trống để cài."
                else -> "Cài đặt thất bại."
            }
            return if (detail.isBlank()) base else "$base ($detail)"
        }
    }
}
