package com.modstudio.app.data.modpack

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.modstudio.app.data.apk.ApkWorkspaceManager
import com.modstudio.app.data.apk.Workspace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/*
 * ĐỊNH DẠNG MOD .ZIP (xem docs/MODPACK_FORMAT.md)
 *
 *   mod.zip
 *   ├─ modpack.json        (tuỳ chọn) mô tả mod + danh sách file + patch hex có kiểm chứng
 *   ├─ README.txt          (tuỳ chọn)
 *   └─ files/<đường dẫn trong APK>     ví dụ files/assets/bin/Data/xxx
 *
 * Zip KHÔNG có modpack.json (mod "thô" do người khác làm) vẫn dùng được: app tự dò xem zip phải
 * đặt vào thư mục nào trong APK bằng cách so khớp đường dẫn với các file đang có.
 */

@Serializable
data class ModFile(
    val path: String,
    /** replace | add | delete */
    val action: String = "replace",
    val sha256: String = "",
)

@Serializable
data class ModManifest(
    val format: Int = 1,
    val name: String = "",
    val author: String = "",
    val version: String = "1.0",
    val description: String = "",
    val game: String = "",
    val packageName: String = "",
    val gameVersionName: String = "",
    val gameVersionCode: Long = 0,
    val files: List<ModFile> = emptyList(),
    val patches: List<HexPatch> = emptyList(),
    val createdBy: String = "Mod Studio",
)

enum class ChangeKind(val label: String) { REPLACE("Thay thế"), ADD("Thêm mới"), DELETE("Xoá") }

data class PlannedFile(val entryName: String, val target: String, val kind: ChangeKind, val size: Long)

data class ModPreview(
    val sourceUri: Uri,
    val pack: File,
    val displayName: String,
    val manifest: ModManifest?,
    val files: List<PlannedFile>,
    val patches: List<HexPatch>,
    val warnings: List<String>,
    /** Zip này thực chất là một gói APK/XAPK chứ không phải mod. */
    val looksLikePackage: Boolean,
)

data class ApplyReport(
    val replaced: Int,
    val added: Int,
    val deleted: Int,
    val patchesApplied: Int,
    val patchProblems: List<String>,
    val errors: List<String>,
)

data class WorkspaceDiff(val modified: List<String>, val added: List<String>, val deleted: List<String>) {
    val total: Int get() = modified.size + added.size + deleted.size
}

data class PackInfo(val name: String, val author: String, val version: String, val description: String)

data class ExportResult(val file: File, val files: Int, val patches: Int, val skippedUnchanged: Int)

@Serializable
data class AppliedMod(val name: String, val version: String, val at: Long, val files: Int, val patches: Int)

class ModPackManager(
    private val context: Context,
    private val workspace: ApkWorkspaceManager,
    private val engine: PatchEngine,
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    // ═════════════════════════ Xem trước (chưa ghi gì) ═════════════════════════

    fun displayName(uri: Uri): String {
        var name = "mod.zip"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { name = it }
        }
        return name
    }

    suspend fun inspect(uri: Uri, ws: Workspace): ModPreview = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "modpacks").apply { mkdirs() }
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { if (now - it.lastModified() > 24L * 3600 * 1000) it.delete() }

        val name = displayName(uri)
        val copy = File(dir, "pack_$now.zip")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Không mở được file đã chọn")
            input.use { i -> copy.outputStream().buffered(BUF).use { o -> i.copyTo(o, BUF) } }
            ZipFile(copy).use { zip -> plan(uri, copy, name, zip, ws) }
        } catch (e: java.util.zip.ZipException) {
            copy.delete()
            throw IOException("Đây không phải file .zip hợp lệ (${e.message}).")
        } catch (t: Throwable) {
            copy.delete()
            throw t
        }
    }

    private fun plan(uri: Uri, copy: File, displayName: String, zip: ZipFile, ws: Workspace): ModPreview {
        val warnings = ArrayList<String>()
        val all = zip.entries().asSequence().filter { !it.isDirectory }.toList()

        val manifest: ModManifest? = zip.getEntry(MANIFEST)?.let { e ->
            try {
                json.decodeFromString<ModManifest>(zip.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) })
            } catch (ex: Exception) {
                warnings += "modpack.json bị lỗi (${ex.message?.take(80)}) – chuyển sang chế độ tự nhận diện."
                null
            }
        }

        val planned = LinkedHashMap<String, PlannedFile>()
        var skipped = 0
        var stripped = 0

        if (manifest != null) {
            for (mf in manifest.files) {
                val rel = cleanPath(mf.path)
                if (rel == null) { skipped++; continue }
                if (mf.action.equals("delete", ignoreCase = true)) {
                    if (File(ws.src, rel).isFile) planned[rel] = PlannedFile("", rel, ChangeKind.DELETE, 0L)
                    continue
                }
                val entry = zip.getEntry(PAYLOAD + rel) ?: zip.getEntry(rel)
                if (entry == null) { warnings += "Thiếu file trong zip: $rel"; continue }
                planned[rel] = PlannedFile(entry.name, rel, kindFor(ws, rel), entry.size)
            }
        } else {
            val cand = all.map { it.name.replace('\\', '/').trimStart('/') to it }.filter { (n, _) -> !isIgnored(n) }
            val k = bestStrip(cand.map { it.first }, ws)
            stripped = k
            for ((name, entry) in cand) {
                val rel = cleanPath(name.split('/').drop(k).joinToString("/"))
                if (rel == null) { skipped++; continue }
                planned[rel] = PlannedFile(entry.name, rel, kindFor(ws, rel), entry.size)
            }
        }
        val files = planned.values.toList()

        // ───── cảnh báo thân thiện ─────
        val hasRootManifest = zip.getEntry("AndroidManifest.xml") != null
        val hasInnerApk = all.any { it.name.endsWith(".apk", ignoreCase = true) }
        val looksLikePackage = manifest == null && (hasRootManifest || hasInnerApk)
        if (looksLikePackage) {
            warnings += "File này giống một gói APK/XAPK chứ không phải mod. Hãy dùng \"Mở như gói APK\" bên dưới."
        }
        if (manifest != null) {
            if (manifest.packageName.isNotBlank() && ws.meta.packageName != "?" && manifest.packageName != ws.meta.packageName) {
                warnings += "Mod này làm cho \"${manifest.packageName}\" nhưng APK đang mở là \"${ws.meta.packageName}\"."
            }
            if (manifest.gameVersionCode != 0L && ws.meta.versionCode != 0L && manifest.gameVersionCode != ws.meta.versionCode) {
                warnings += "Mod viết cho phiên bản mã ${manifest.gameVersionCode} (${manifest.gameVersionName}); " +
                    "APK của bạn là ${ws.meta.versionCode} (${ws.meta.versionName}). File có thể không tương thích."
            }
        } else if (!looksLikePackage) {
            if (files.isNotEmpty() && files.none { it.kind == ChangeKind.REPLACE }) {
                warnings += "Không file nào trong zip trùng với file trong APK – mod có thể dành cho phiên bản/bản game khác. Mọi file sẽ chỉ được THÊM MỚI."
            }
            if (stripped > 0) warnings += "Đã tự bỏ $stripped thư mục bao ngoài trong zip để khớp cấu trúc APK."
        }
        val abis = ws.meta.abis
        if (abis.isNotEmpty()) {
            val modAbis = files.mapNotNull { f -> f.target.takeIf { it.startsWith("lib/") }?.split('/')?.getOrNull(1) }.toSet()
            val missing = modAbis.filter { it !in abis }
            if (missing.isNotEmpty()) warnings += "Mod có thư viện cho ABI ${missing.joinToString()} nhưng APK của bạn có ${abis.joinToString()}."
        }
        val core = files.filter { it.kind != ChangeKind.ADD && (it.target == "AndroidManifest.xml" || it.target == "resources.arsc" || it.target.matches(DEX)) }
        if (core.isNotEmpty()) {
            warnings += "Mod ghi đè file lõi (${core.joinToString { it.target }}). Chỉ dùng nếu tin tưởng nguồn mod."
        }
        if (skipped > 0) warnings += "Bỏ qua $skipped mục có đường dẫn không an toàn."

        return ModPreview(
            sourceUri = uri, pack = copy, displayName = displayName, manifest = manifest, files = files,
            patches = manifest?.patches.orEmpty(), warnings = warnings, looksLikePackage = looksLikePackage,
        )
    }

    private fun kindFor(ws: Workspace, rel: String) = if (File(ws.src, rel).isFile) ChangeKind.REPLACE else ChangeKind.ADD

    /** Zip "thô": thử bỏ 0..3 thư mục đầu, chọn mức khớp nhiều file có sẵn trong APK nhất (hoà thì chọn mức ít nhất). */
    private fun bestStrip(names: List<String>, ws: Workspace): Int {
        if (names.isEmpty()) return 0
        val topDirs = ws.src.list()?.toSet().orEmpty()
        var best = 0
        var bestScore = -1
        for (k in 0..3) {
            var score = 0
            for (n in names.take(3000)) {
                val segs = n.split('/')
                if (segs.size <= k) continue
                val rel = segs.drop(k).joinToString("/")
                score += when {
                    File(ws.src, rel).isFile -> 3
                    segs.size - k > 1 && segs[k] in topDirs -> 1
                    else -> 0
                }
            }
            if (score > bestScore) { bestScore = score; best = k }
        }
        return best
    }

    private fun isIgnored(n: String): Boolean {
        val lower = n.lowercase()
        return n == MANIFEST || lower.startsWith("__macosx/") || lower.endsWith(".ds_store") || lower.endsWith("thumbs.db") ||
            isOldSignature(n) || (!n.contains('/') && lower in ROOT_DOCS)
    }

    private fun cleanPath(raw: String): String? {
        val p = raw.replace('\\', '/').trim().trimStart('/')
        if (p.isEmpty() || p.split('/').any { it == ".." || it.isEmpty() }) return null
        return p
    }

    // ═════════════════════════ Áp dụng ═════════════════════════

    suspend fun apply(
        ws: Workspace,
        preview: ModPreview,
        selected: Set<String>,
        withPatches: Boolean,
        onProgress: (Float) -> Unit,
    ): ApplyReport = withContext(Dispatchers.IO) {
        var replaced = 0
        var added = 0
        var deleted = 0
        val errors = ArrayList<String>()
        val todo = preview.files.filter { it.target in selected }

        ZipFile(preview.pack).use { zip ->
            todo.forEachIndexed { i, pf ->
                ensureActive()
                val f = engine.resolve(ws, pf.target)
                if (f == null) {
                    errors += "Đường dẫn không an toàn: ${pf.target}"
                } else {
                    try {
                        when (pf.kind) {
                            ChangeKind.DELETE -> if (f.isFile) {
                                workspace.backupOnce(ws, f)
                                f.delete()
                                deleted++
                            }
                            ChangeKind.REPLACE, ChangeKind.ADD -> {
                                val entry = zip.getEntry(pf.entryName) ?: throw IOException("thiếu trong zip")
                                if (pf.kind == ChangeKind.REPLACE) workspace.backupOnce(ws, f)
                                f.parentFile?.mkdirs()
                                val tmp = File(f.parentFile, f.name + ".ms_tmp")
                                zip.getInputStream(entry).use { ins -> tmp.outputStream().buffered(BUF).use { ins.copyTo(it, BUF) } }
                                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                                if (pf.kind == ChangeKind.REPLACE) replaced++ else added++
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        errors += "${pf.target}: ${e.message}"
                    }
                }
                onProgress((i + 1f) / todo.size.coerceAtLeast(1))
            }
        }

        var okPatches = 0
        val problems = ArrayList<String>()
        if (withPatches && preview.patches.isNotEmpty()) {
            val done = engine.apply(ws, engine.verify(ws, preview.patches))
            for (c in done) {
                when (c.status) {
                    PatchStatus.APPLIED, PatchStatus.ALREADY_APPLIED -> okPatches++
                    else -> problems += "${c.patch.file} @0x%X – ${c.status.label}".format(c.patch.offset) +
                        (if (c.detail.isNotBlank()) ": ${c.detail}" else "")
                }
            }
        }

        val total = replaced + added + deleted
        if (total > 0 || okPatches > 0) {
            logApplied(ws, AppliedMod(
                name = preview.manifest?.name?.ifBlank { null } ?: preview.displayName,
                version = preview.manifest?.version.orEmpty(),
                at = System.currentTimeMillis(), files = total, patches = okPatches,
            ))
        }
        ApplyReport(replaced, added, deleted, okPatches, problems, errors)
    }

    // ═════════════════════════ Thay đổi hiện tại / hoàn tác ═════════════════════════

    suspend fun diff(ws: Workspace): WorkspaceDiff = withContext(Dispatchers.IO) {
        val modified = ArrayList<String>()
        val deleted = ArrayList<String>()
        if (ws.backup.isDirectory) {
            for (b in ws.backup.walkTopDown()) {
                if (!b.isFile) continue
                val rel = b.relativeTo(ws.backup).invariantSeparatorsPath
                if (File(ws.src, rel).isFile) modified += rel else deleted += rel
            }
        }
        val added = ws.src.walkTopDown().filter { it.isFile }.map { ws.rel(it) }
            .filter { it !in ws.meta.entryMethods && !it.endsWith(".ms_tmp") && !isOldSignature(it) }
            .toList()
        WorkspaceDiff(modified.sorted(), added.sorted(), deleted.sorted())
    }

    suspend fun revertAll(ws: Workspace): Int = withContext(Dispatchers.IO) {
        val d = diff(ws)
        var n = 0
        for (rel in d.modified + d.deleted) if (workspace.restore(ws, File(ws.src, rel))) n++
        for (rel in d.added) if (File(ws.src, rel).delete()) n++
        engine.clearRecipes(ws)
        File(ws.root, APPLIED_LOG).delete()
        n
    }

    // ═════════════════════════ Xuất mod .zip ═════════════════════════

    suspend fun export(ws: Workspace, info: PackInfo, onProgress: (String, Float) -> Unit): ExportResult =
        withContext(Dispatchers.IO) {
            val d = diff(ws)
            if (d.total == 0) throw IOException("Chưa có thay đổi nào để đóng gói.")
            val recipes = engine.loadRecipes(ws)

            val payload = ArrayList<Pair<String, File>>()
            val listed = ArrayList<ModFile>()
            val patches = ArrayList<HexPatch>()
            var unchanged = 0
            val total = (d.modified.size + d.added.size).coerceAtLeast(1)
            var step = 0

            for (rel in d.modified) {
                ensureActive()
                onProgress("Đang so sánh: $rel", 0.5f * step++ / total)
                val cur = File(ws.src, rel)
                val bak = File(ws.backup, rel)
                val curSha = sha256(cur)
                if (curSha == sha256(bak)) { unchanged++; continue }          // đã khôi phục về y như gốc
                val mine = recipes.filter { it.file == rel }
                if (mine.isNotEmpty() && cur.length() > BIG_FILE && engine.coveredBy(bak, cur, mine)) {
                    patches += mine                                            // chỉ xuất công thức, không xuất cả file .so
                    continue
                }
                payload += rel to cur
                listed += ModFile(rel, "replace", curSha)
            }
            for (rel in d.added) {
                ensureActive()
                onProgress("Đang đọc: $rel", 0.5f * step++ / total)
                val f = File(ws.src, rel)
                payload += rel to f
                listed += ModFile(rel, "add", sha256(f))
            }
            for (rel in d.deleted) listed += ModFile(rel, "delete")

            if (payload.isEmpty() && patches.isEmpty() && d.deleted.isEmpty()) {
                throw IOException("Mọi file đã sửa đều được khôi phục như bản gốc – không có gì để xuất.")
            }

            val manifest = ModManifest(
                name = info.name.ifBlank { "Mod ${ws.meta.appName}" },
                author = info.author.trim(),
                version = info.version.ifBlank { "1.0" },
                description = info.description.trim(),
                game = ws.meta.appName,
                packageName = ws.meta.packageName,
                gameVersionName = ws.meta.versionName,
                gameVersionCode = ws.meta.versionCode,
                files = listed,
                patches = patches,
            )

            val outDir = File(context.cacheDir, "modpacks_out").apply { deleteRecursively(); mkdirs() }
            val safe = manifest.name.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifBlank { "mod" }
            val out = File(outDir, "${safe}_v${manifest.version.replace(Regex("[^A-Za-z0-9._-]+"), "_")}.zip")

            ZipOutputStream(out.outputStream().buffered(BUF)).use { z ->
                z.setLevel(6)
                z.putNextEntry(ZipEntry(MANIFEST))
                z.write(json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
                z.closeEntry()
                z.putNextEntry(ZipEntry("README.txt"))
                z.write(readme(manifest).toByteArray(Charsets.UTF_8))
                z.closeEntry()
                payload.forEachIndexed { i, (rel, f) ->
                    ensureActive()
                    onProgress("Đang nén: $rel", 0.5f + 0.5f * (i + 1f) / payload.size.coerceAtLeast(1))
                    z.putNextEntry(ZipEntry(PAYLOAD + rel))
                    f.inputStream().use { it.copyTo(z, BUF) }
                    z.closeEntry()
                }
            }
            ExportResult(out, payload.size, patches.size, unchanged)
        }

    private fun readme(m: ModManifest): String = buildString {
        appendLine("${m.name} v${m.version}")
        if (m.author.isNotBlank()) appendLine("Tác giả: ${m.author}")
        appendLine("Game: ${m.game} (${m.packageName}) – bản ${m.gameVersionName} / ${m.gameVersionCode}")
        if (m.description.isNotBlank()) { appendLine(); appendLine(m.description) }
        appendLine()
        appendLine("CÁCH DÙNG (Mod Studio):")
        appendLine("1. Mở tab Mod → chọn APK gốc (trích từ CH Play).")
        appendLine("2. Bấm \"Chọn file mod (.zip)\" → chọn file này → Áp dụng.")
        appendLine("3. Bấm \"Đóng gói & Ký\" → \"Cài đặt\".")
        appendLine()
        appendLine("Mod chỉnh sửa file của game, không liên kết với nhà phát hành. Hãy ủng hộ bản gốc.")
    }

    // ═════════════════════════ Nhật ký mod đã áp dụng ═════════════════════════

    fun applied(ws: Workspace): List<AppliedMod> =
        runCatching { json.decodeFromString<List<AppliedMod>>(File(ws.root, APPLIED_LOG).readText()) }.getOrDefault(emptyList())

    private fun logApplied(ws: Workspace, m: AppliedMod) {
        File(ws.root, APPLIED_LOG).writeText(json.encodeToString(applied(ws) + m))
    }

    // ═════════════════════════ Helpers ═════════════════════════

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(BUF)
        f.inputStream().use { i ->
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isOldSignature(name: String): Boolean {
        if (!name.startsWith("META-INF/", ignoreCase = true)) return false
        val n = name.uppercase()
        return n == "META-INF/MANIFEST.MF" || n.endsWith(".SF") || n.endsWith(".RSA") || n.endsWith(".DSA") || n.endsWith(".EC")
    }

    private companion object {
        const val MANIFEST = "modpack.json"
        const val PAYLOAD = "files/"
        const val APPLIED_LOG = "applied_mods.json"
        const val BUF = 64 * 1024
        const val BIG_FILE = 256L * 1024
        val DEX = Regex("classes\\d*\\.dex")
        val ROOT_DOCS = setOf("readme.txt", "readme.md", "readme", "changelog.txt", "license", "license.txt", "credits.txt")
    }
}
