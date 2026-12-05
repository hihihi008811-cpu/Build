package com.modstudio.app.data.apk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.OpenableColumns
import com.modstudio.app.data.image.SpriteProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private const val BUF = 64 * 1024
private const val FIXED_TIME = 1_230_768_000_000L // 2009-01-01: build lặp lại cho cùng kết quả

val IMAGE_EXTS = setOf("png", "webp", "jpg", "jpeg")

enum class PackageKind { APK, XAPK, APKS }

@Serializable
data class WorkspaceMeta(
    val id: String,
    val sourceName: String,
    val kind: PackageKind,
    /** Đường dẫn (trong bundle) của APK gốc đã được bung vào `src/`; null nếu gói là APK đơn. */
    val innerApk: String? = null,
    /** Tên entry -> kiểu nén gốc (0 = STORED, 8 = DEFLATED) để đóng gói lại đúng như bản gốc. */
    val entryMethods: Map<String, Int> = emptyMap(),
    val appName: String = "",
    val packageName: String = "",
    val versionName: String = "",
    val versionCode: Long = 0,
    val abis: List<String> = emptyList(),
    val sizeBytes: Long = 0,
)

/**
 * Cấu trúc thư mục một workspace:
 *   root/meta.json   thông tin gói
 *   root/src/        nội dung APK đã giải nén (nơi chỉnh sửa)
 *   root/bundle/     (XAPK/APKS) các split, OBB, manifest.json… giữ nguyên
 *   root/backup/     bản gốc của từng file đã sửa (để khôi phục)
 */
class Workspace(val root: File, val meta: WorkspaceMeta) {
    val src = File(root, "src")
    val bundle = File(root, "bundle")
    val backup = File(root, "backup")
    fun rel(f: File): String = f.relativeTo(src).invariantSeparatorsPath
}

data class FileNode(val file: File, val isDir: Boolean, val size: Long) {
    val name: String get() = file.name
}

data class BuildResult(val file: File, val name: String, val mime: String, val isApk: Boolean)

class ApkWorkspaceManager(private val context: Context, private val signer: ApkSignerHelper) {

    private val baseDir = File(context.filesDir, "workspaces").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val _current = MutableStateFlow<Workspace?>(null)
    val current: StateFlow<Workspace?> = _current.asStateFlow()

    // ═════════════════════════ Import / giải nén ═════════════════════════

    /**
     * Sao chép URI (SAF) vào cache theo luồng 64 KB rồi giải nén bằng ZipFile (truy cập ngẫu nhiên,
     * không nạp cả file vào RAM). Với XAPK/APKS: giải nén toàn bộ vào bundle/ rồi bung APK gốc vào src/.
     */
    suspend fun import(uri: Uri, onProgress: (String, Float) -> Unit): Workspace = withContext(Dispatchers.IO) {
        val (name, size) = queryNameAndSize(uri)
        ensureSpace(size * 3)
        val id = java.lang.Long.toString(System.currentTimeMillis(), 36)
        val root = File(baseDir, id).apply { mkdirs() }
        val tmp = File(context.cacheDir, "import_$id.pkg")
        val ws = try {
            onProgress("Đang sao chép gói…", 0f)
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Không mở được file đã chọn")
            input.use { i ->
                tmp.outputStream().buffered(BUF).use { o -> copy(i, o, size) { onProgress("Đang sao chép gói…", it * 0.25f) } }
            }
            ZipFile(tmp).use { zip ->
                if (zip.getEntry("AndroidManifest.xml") != null) {
                    val info = readInfo(tmp, name, emptyList())
                    val methods = extractZip(zip, File(root, "src")) { onProgress("Giải nén APK…", 0.25f + it * 0.75f) }
                    Workspace(root, newMeta(id, name, PackageKind.APK, null, methods, info, size))
                } else {
                    val bundle = File(root, "bundle")
                    extractZip(zip, bundle) { onProgress("Giải nén gói…", 0.25f + it * 0.40f) }
                    val base = pickBaseApk(bundle)
                    val splitAbis = bundle.walkTopDown().filter { it.isFile && it.extension.equals("apk", true) }
                        .mapNotNull { ABI_REGEX.find(it.name)?.value }
                        .map { it.replace("arm64_v8a", "arm64-v8a").replace("armeabi_v7a", "armeabi-v7a") }.toList()
                    val info = readInfo(base, name, splitAbis)
                    val methods = ZipFile(base).use { bz ->
                        extractZip(bz, File(root, "src")) { onProgress("Giải nén APK gốc…", 0.65f + it * 0.35f) }
                    }
                    val kind = if (name.endsWith(".apks", true)) PackageKind.APKS else PackageKind.XAPK
                    val inner = base.relativeTo(bundle).invariantSeparatorsPath
                    base.delete() // sẽ được đóng gói lại từ src/
                    Workspace(root, newMeta(id, name, kind, inner, methods, info, size))
                }
            }
        } catch (t: Throwable) {
            root.deleteRecursively()
            throw t
        } finally {
            tmp.delete()
        }
        File(root, "meta.json").writeText(json.encodeToString(ws.meta))
        _current.value = ws
        ws
    }

    private class Info(val appName: String, val pkg: String, val versionName: String, val versionCode: Long, val abis: List<String>)

    private fun newMeta(id: String, src: String, kind: PackageKind, inner: String?, methods: Map<String, Int>, i: Info, size: Long) =
        WorkspaceMeta(id, src, kind, inner, methods, i.appName, i.pkg, i.versionName, i.versionCode, i.abis, size)

    private fun readInfo(apk: File, fallbackName: String, extraAbis: List<String>): Info {
        val pm = context.packageManager
        val pi = runCatching { pm.getPackageArchiveInfo(apk.path, 0) }.getOrNull()
        val ai = pi?.applicationInfo
        ai?.sourceDir = apk.path
        ai?.publicSourceDir = apk.path
        val label = runCatching { ai?.loadLabel(pm)?.toString() }.getOrNull() ?: fallbackName.substringBeforeLast('.')
        val abis = ZipFile(apk).use { z ->
            z.entries().asSequence().map { it.name }.filter { it.startsWith("lib/") }
                .mapNotNull { it.split('/').getOrNull(1) }.toSortedSet().toList()
        }
        return Info(label, pi?.packageName ?: "?", pi?.versionName ?: "?", pi?.longVersionCode ?: 0L, (abis + extraAbis).distinct())
    }

    private fun pickBaseApk(bundle: File): File {
        val manifest = File(bundle, "manifest.json")
        if (manifest.exists()) {
            runCatching {
                val arr = JSONObject(manifest.readText()).optJSONArray("split_apks")
                for (i in 0 until (arr?.length() ?: 0)) {
                    val o = arr!!.getJSONObject(i)
                    if (o.optString("id") == "base") File(bundle, o.getString("file")).takeIf { it.exists() }?.let { return it }
                }
            }
        }
        val apks = bundle.walkTopDown().filter { it.isFile && it.extension.equals("apk", true) }.toList()
        return apks.firstOrNull { it.name.contains("base-master") }
            ?: apks.maxByOrNull { it.length() }
            ?: throw IOException("Không tìm thấy file .apk nào trong gói")
    }

    /** Giải nén có chống zip-slip; trả về map tên entry -> kiểu nén gốc. */
    private suspend fun extractZip(zip: ZipFile, dest: File, onProgress: (Float) -> Unit): Map<String, Int> {
        val methods = LinkedHashMap<String, Int>()
        val entries = zip.entries().toList()
        val total = entries.sumOf { it.size.coerceAtLeast(0L) }.coerceAtLeast(1L)
        val destPrefix = dest.apply { mkdirs() }.canonicalFile.path + File.separator
        val buf = ByteArray(BUF)
        var done = 0L
        var lastReported = 0f
        for (e in entries) {
            currentCoroutineContext().ensureActive()
            val out = File(dest, e.name).canonicalFile
            if (!out.path.startsWith(destPrefix)) throw SecurityException("Entry không hợp lệ: ${e.name}")
            if (e.isDirectory) { out.mkdirs(); continue }
            out.parentFile?.mkdirs()
            zip.getInputStream(e).use { i ->
                out.outputStream().buffered(BUF).use { o ->
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                    }
                }
            }
            methods[e.name] = if (e.method == ZipEntry.STORED) ZipEntry.STORED else ZipEntry.DEFLATED
            val p = done.toFloat() / total
            if (p - lastReported >= 0.01f) { lastReported = p; onProgress(p) }
        }
        onProgress(1f)
        return methods
    }

    private suspend fun copy(i: InputStream, o: OutputStream, total: Long, onProgress: (Float) -> Unit) {
        val buf = ByteArray(BUF)
        var done = 0L
        var last = 0f
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            o.write(buf, 0, n)
            done += n
            currentCoroutineContext().ensureActive()
            if (total > 0) {
                val p = done.toFloat() / total
                if (p - last >= 0.01f) { last = p; onProgress(p) }
            }
        }
    }

    private fun queryNameAndSize(uri: Uri): Pair<String, Long> {
        var name = "package.apk"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        return name to size
    }

    private fun ensureSpace(needed: Long) {
        if (needed <= 0) return
        val free = StatFs(context.filesDir.path).availableBytes
        if (free < needed) throw IOException("Không đủ bộ nhớ trống: cần ~${needed shr 20} MB, còn ${free shr 20} MB")
    }

    // ═════════════════════════ Workspace đã lưu ═════════════════════════

    suspend fun recents(): List<Workspace> = withContext(Dispatchers.IO) {
        baseDir.listFiles().orEmpty().mapNotNull { d ->
            runCatching { Workspace(d, json.decodeFromString<WorkspaceMeta>(File(d, "meta.json").readText())) }.getOrNull()
        }.sortedByDescending { it.root.lastModified() }
    }

    fun open(ws: Workspace) { _current.value = ws }
    fun close() { _current.value = null }

    suspend fun delete(ws: Workspace) = withContext(Dispatchers.IO) {
        if (_current.value?.root == ws.root) _current.value = null
        ws.root.deleteRecursively()
    }

    // ═════════════════════════ Duyệt cây / tìm kiếm ═════════════════════════

    suspend fun list(dir: File): List<FileNode> = withContext(Dispatchers.IO) {
        dir.listFiles().orEmpty()
            .map { FileNode(it, it.isDirectory, if (it.isFile) it.length() else 0L) }
            .sortedWith(compareByDescending<FileNode> { it.isDir }.thenBy { it.name.lowercase() })
    }

    /** Tìm theo tên file (không phân biệt hoa/thường). Nếu truyền `extensions`, query rỗng sẽ liệt kê mọi file loại đó. */
    suspend fun search(root: File, query: String, extensions: Set<String>? = null, limit: Int = 300): List<FileNode> =
        withContext(Dispatchers.IO) {
            val q = query.trim().lowercase()
            if (q.isEmpty() && extensions == null) return@withContext emptyList()
            val out = ArrayList<FileNode>()
            for (f in root.walkTopDown()) {
                ensureActive()
                if (!f.isFile) continue
                if (extensions != null && f.extension.lowercase() !in extensions) continue
                if (q.isNotEmpty() && !f.name.lowercase().contains(q)) continue
                out += FileNode(f, false, f.length())
                if (out.size >= limit) break
            }
            out
        }

    // ═════════════════════════ Đọc / ghi / backup ═════════════════════════

    /** Có vẻ là text: không có byte NUL trong 4 KB đầu và không phải binary XML của Android (magic 03 00 08 00). */
    fun isLikelyText(f: File): Boolean = runCatching {
        f.inputStream().use { i ->
            val b = ByteArray(4096)
            val n = i.read(b).coerceAtLeast(0)
            val axml = n >= 4 && b[0] == 3.toByte() && b[1] == 0.toByte() && b[2] == 8.toByte() && b[3] == 0.toByte()
            !axml && (0 until n).none { b[it] == 0.toByte() }
        }
    }.getOrDefault(false)

    suspend fun readText(f: File): String = withContext(Dispatchers.IO) { f.readText(Charsets.UTF_8) }

    fun backupOnce(ws: Workspace, f: File) {
        val b = File(ws.backup, ws.rel(f))
        if (!b.exists()) {
            b.parentFile?.mkdirs()
            f.copyTo(b)
        }
    }

    fun isModified(ws: Workspace, f: File): Boolean = File(ws.backup, ws.rel(f)).exists()

    fun restore(ws: Workspace, f: File): Boolean {
        val b = File(ws.backup, ws.rel(f))
        if (!b.exists()) return false
        b.copyTo(f, overwrite = true)
        b.delete()
        return true
    }

    /** Lưu an toàn: backup bản gốc, ghi ra file tạm cùng thư mục rồi đổi tên nguyên tử. */
    suspend fun writeText(ws: Workspace, f: File, text: String) = withContext(Dispatchers.IO) {
        backupOnce(ws, f)
        val tmp = File(f.parentFile, f.name + ".ms_tmp")
        tmp.writeText(text, Charsets.UTF_8)
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Backup trước khi Hex patcher ghi xuống file. */
    suspend fun prepareBinaryWrite(ws: Workspace, f: File) = withContext(Dispatchers.IO) { backupOnce(ws, f) }

    /**
     * Thay ảnh asset. `keepSize` = resize đúng kích thước gốc của asset; định dạng đầu ra theo đuôi file gốc.
     */
    suspend fun replaceImage(
        ws: Workspace, target: File, newImage: ByteArray, keepSize: Boolean, lockAlpha: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(target.path, bounds)
        var bmp = BitmapFactory.decodeByteArray(newImage, 0, newImage.size) ?: throw IOException("Không đọc được ảnh mới")
        var locked = false
        if (lockAlpha && bounds.outWidth > 0) {
            // Giữ nguyên viền/độ trong suốt của sprite gốc -> nhân vật mới khớp khung hình cũ.
            val original = BitmapFactory.decodeFile(target.path)
            if (original != null && original.hasAlpha()) {
                bmp = SpriteProcessor.lockAlpha(bmp, original)
                original.recycle()
                locked = true
            }
        }
        if (!locked && keepSize && bounds.outWidth > 0 && (bmp.width != bounds.outWidth || bmp.height != bounds.outHeight)) {
            bmp = Bitmap.createScaledBitmap(bmp, bounds.outWidth, bounds.outHeight, true)
        }
        val (format, quality) = when (target.extension.lowercase()) {
            "png" -> Bitmap.CompressFormat.PNG to 100
            "webp" -> (if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP) to 100
            "jpg", "jpeg" -> Bitmap.CompressFormat.JPEG to 95
            else -> throw IOException("Không hỗ trợ định dạng .${target.extension}")
        }
        backupOnce(ws, target)
        val tmp = File(target.parentFile, target.name + ".ms_tmp")
        tmp.outputStream().buffered(BUF).use { bmp.compress(format, quality, it) }
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Kiểm tra JSON/XML text của các file *đã sửa* trước khi đóng gói. */
    suspend fun validateAll(ws: Workspace, limit: Int = 50): List<String> = withContext(Dispatchers.IO) {
        val errs = ArrayList<String>()
        for (f in ws.src.walkTopDown()) {
            ensureActive()
            if (!f.isFile || f.length() > (5L shl 20)) continue
            val ext = f.extension.lowercase()
            if ((ext != "json" && ext != "xml") || !isModified(ws, f) || !isLikelyText(f)) continue
            val err = SyntaxValidator.validate(f.name, f.readText())
            if (err != null) {
                errs += "${ws.rel(f)}: $err"
                if (errs.size >= limit) break
            }
        }
        errs
    }

    // ═════════════════════════ Đóng gói + zipalign + ký ═════════════════════════

    /**
     * Đóng gói src/ -> APK chưa ký:
     *  - bỏ chữ ký cũ (các file .SF/.RSA/.DSA/.EC trong META-INF, và MANIFEST.MF) – apksig sẽ tạo lại;
     *  - giữ nguyên kiểu nén gốc từng entry; `resources.arsc` luôn STORED (bắt buộc với targetSdk >= 30);
     *  - entry STORED được căn lề (zipalign): 4 byte, riêng `.so` là 16 KB (hợp với thiết bị page 16 KB lẫn 4 KB).
     */
    suspend fun repack(ws: Workspace, out: File, level: Int = Deflater.DEFAULT_COMPRESSION, onProgress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val files = ws.src.walkTopDown().filter { it.isFile }
                .map { it to ws.rel(it) }
                .filterNot { (_, n) -> isOldSignature(n) || n.endsWith(".ms_tmp") }
                .sortedWith(compareBy<Pair<File, String>>({ if (it.second == "AndroidManifest.xml") 0 else 1 }, { it.second }))
                .toList()
            val total = files.sumOf { it.first.length() }.coerceAtLeast(1L)
            var done = 0L
            val counting = CountingOutputStream(BufferedOutputStream(FileOutputStream(out), BUF))
            ZipOutputStream(counting).use { zos ->
                zos.setLevel(level)
                for ((f, name) in files) {
                    ensureActive()
                    val e = ZipEntry(name).apply { time = FIXED_TIME }
                    val newNativeLib = name !in ws.meta.entryMethods && name.startsWith("lib/") && name.endsWith(".so")
                    val stored = name == "resources.arsc" || ws.meta.entryMethods[name] == ZipEntry.STORED || newNativeLib
                    if (stored) {
                        e.method = ZipEntry.STORED
                        e.size = f.length()
                        e.compressedSize = f.length()
                        e.crc = crc32(f)
                        alignExtra(counting.count, name, if (name.endsWith(".so")) 16384 else 4)?.let { e.extra = it }
                    } else {
                        e.method = ZipEntry.DEFLATED
                    }
                    zos.putNextEntry(e)
                    f.inputStream().use { it.copyTo(zos, BUF) }
                    zos.closeEntry()
                    done += f.length()
                    onProgress(done.toFloat() / total)
                }
            }
        }

    /** Đóng gói + ký. APK đơn -> .apk; XAPK/APKS -> ký lại *mọi* split rồi nén lại thành .xapk/.apks. */
    suspend fun buildSigned(ws: Workspace, onProgress: (String, Float) -> Unit): BuildResult = withContext(Dispatchers.IO) {
        val outDir = File(context.cacheDir, "build").apply { deleteRecursively(); mkdirs() }
        val unsigned = File(outDir, "unsigned.apk")
        repack(ws, unsigned) { onProgress("Đóng gói + zipalign…", it * 0.6f) }
        onProgress("Ký APK (v1/v2/v3)…", 0.65f)
        val creds = signer.loadCredentials()
        val safe = ws.meta.appName.ifBlank { ws.meta.packageName }.replace(Regex("[^A-Za-z0-9._-]+"), "_")

        if (ws.meta.kind == PackageKind.APK) {
            val signed = File(outDir, "$safe-mod.apk")
            signer.sign(unsigned, signed, creds)
            unsigned.delete()
            return@withContext BuildResult(signed, signed.name, "application/vnd.android.package-archive", true)
        }

        val baseRel = ws.meta.innerApk ?: "base.apk"
        val signedBase = File(outDir, "base_signed.apk")
        signer.sign(unsigned, signedBase, creds)
        unsigned.delete()
        val ext = if (ws.meta.kind == PackageKind.APKS) "apks" else "xapk"
        val outFile = File(outDir, "$safe-mod.$ext")
        val bundleFiles = ws.bundle.walkTopDown().filter { it.isFile }.toList()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile), BUF)).use { z ->
            z.setLevel(Deflater.NO_COMPRESSION) // apk/obb vốn đã nén, đỡ tốn CPU
            fun add(name: String, f: File) {
                z.putNextEntry(ZipEntry(name))
                f.inputStream().use { it.copyTo(z, BUF) }
                z.closeEntry()
            }
            add(baseRel, signedBase)
            for ((idx, f) in bundleFiles.withIndex()) {
                ensureActive()
                onProgress("Ghi gói ${ext.uppercase()}…", 0.7f + 0.25f * idx / bundleFiles.size.coerceAtLeast(1))
                val name = f.relativeTo(ws.bundle).invariantSeparatorsPath
                if (name == baseRel) continue
                if (f.extension.equals("apk", true)) {
                    // Mọi split phải cùng chữ ký với base, nếu không PackageInstaller từ chối.
                    val tmp = File(outDir, "split_$idx.apk")
                    signer.sign(f, tmp, creds)
                    add(name, tmp)
                    tmp.delete()
                } else add(name, f)
            }
        }
        signedBase.delete()
        BuildResult(outFile, outFile.name, "application/octet-stream", false)
    }

    // ═════════════════════════ Helpers đóng gói ═════════════════════════

    private fun isOldSignature(name: String): Boolean {
        if (!name.startsWith("META-INF/", ignoreCase = true)) return false
        val n = name.uppercase()
        return n == "META-INF/MANIFEST.MF" || n.endsWith(".SF") || n.endsWith(".RSA") || n.endsWith(".DSA") || n.endsWith(".EC")
    }

    private fun crc32(f: File): Long {
        val crc = CRC32()
        val buf = ByteArray(BUF)
        f.inputStream().use { i ->
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                crc.update(buf, 0, n)
            }
        }
        return crc.value
    }

    /**
     * Tạo trường `extra` đệm để dữ liệu của entry STORED bắt đầu tại offset chia hết cho `align`.
     * Local header = 30 byte + tên + extra; một extra hợp lệ dài 0 hoặc >= 4 byte.
     */
    private fun alignExtra(offset: Long, name: String, align: Int): ByteArray? {
        val dataStart = offset + 30 + name.toByteArray(Charsets.UTF_8).size
        var pad = ((align - dataStart % align) % align).toInt()
        if (pad == 0) return null
        if (pad < 4) pad += align
        return ByteArray(pad).also {
            it[0] = 0x35; it[1] = 0xD9.toByte() // id 0xD935 (dùng bởi zipalign), little-endian
            val len = pad - 4
            it[2] = (len and 0xFF).toByte(); it[3] = ((len shr 8) and 0xFF).toByte()
        }
    }

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var count = 0L
            private set

        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
    }

    private companion object {
        val ABI_REGEX = Regex("arm64[-_]v8a|armeabi[-_]v7a|x86_64|x86")
    }
}
