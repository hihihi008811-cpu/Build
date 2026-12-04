package com.modstudio.app.data.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Lưu vào `Download/ModStudio_Output/` bằng MediaStore (không cần quyền lưu trữ trên Android 10+). */
class OutputExporter(private val context: Context) {

    suspend fun saveToDownloads(file: File, displayName: String, mime: String, subDir: String = ROOT): Uri =
        write(displayName, mime, subDir) { out -> file.inputStream().use { it.copyTo(out, 64 * 1024) } }

    suspend fun saveBytes(bytes: ByteArray, displayName: String, mime: String, subDir: String = ROOT): Uri =
        write(displayName, mime, subDir) { out -> out.write(bytes) }

    private suspend fun write(name: String, mime: String, subDir: String, body: (java.io.OutputStream) -> Unit): Uri =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$subDir")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Không tạo được file trong Download/$subDir")
            try {
                (resolver.openOutputStream(uri) ?: throw IOException("Không mở được file đích")).use(body)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }

    fun share(uri: Uri, mime: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Chia sẻ").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun install(uri: Uri) {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(view)
    }

    companion object {
        const val ROOT = "ModStudio_Output"
    }
}
