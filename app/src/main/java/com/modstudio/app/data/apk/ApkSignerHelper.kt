package com.modstudio.app.data.apk

import android.content.Context
import com.android.apksig.ApkSigner
import com.modstudio.app.data.security.ApiKeyManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date

/**
 * Ký APK bằng `com.android.apksig.ApkSigner` (v1 + v2 + v3).
 * - Mặc định: keystore debug tự sinh ở lần chạy đầu (RSA 2048, hạn 30 năm), lưu PKCS#12 trong filesDir.
 * - Tuỳ chọn: keystore riêng của người dùng (PKCS12/BKS/JKS), mật khẩu lưu mã hoá trong [ApiKeyManager].
 */
class ApkSignerHelper(private val context: Context, private val keys: ApiKeyManager) {

    class Credentials(val key: PrivateKey, val chain: List<X509Certificate>, val label: String) {
        /** SHA-256 của chứng chỉ (rút gọn) để người dùng nhận biết đang ký bằng khoá nào. */
        val fingerprint: String
            get() = MessageDigest.getInstance("SHA-256").digest(chain.first().encoded)
                .take(8).joinToString(":") { "%02X".format(it) }
    }

    private val dir: File get() = File(context.filesDir, "keystores").apply { mkdirs() }
    val userKeystoreFile: File get() = File(dir, "user.keystore")
    private val debugFile: File get() = File(dir, "debug.p12")

    fun loadCredentials(): Credentials {
        val cfg = keys.keystoreConfig
        if (cfg != null && userKeystoreFile.exists()) {
            return load(
                userKeystoreFile, cfg.storePass.toCharArray(), cfg.alias,
                cfg.keyPass.ifBlank { cfg.storePass }.toCharArray(), "Keystore của bạn",
            )
        }
        return debugCredentials()
    }

    fun sign(input: File, output: File, creds: Credentials) {
        val signer = ApkSigner.SignerConfig.Builder("MODSTUDIO", creds.key, creds.chain).build()
        ApkSigner.Builder(listOf(signer))
            .setInputApk(input)
            .setOutputApk(output)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setV4SigningEnabled(false)
            .setCreatedBy("ModStudio")
            .build()
            .sign()
    }

    // ───────────── keystore ─────────────

    private fun debugCredentials(): Credentials {
        if (!debugFile.exists()) createDebugKeystore()
        return load(debugFile, DEBUG_PASS, DEBUG_ALIAS, DEBUG_PASS, "Keystore debug tích hợp")
    }

    private fun createDebugKeystore() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val name = X500Name("CN=ModStudio Debug, O=ModStudio, C=VN")
        val holder = JcaX509v3CertificateBuilder(
            name, BigInteger.valueOf(now), Date(now - 60_000), Date(now + 30L * 365 * 24 * 3600 * 1000), name, kp.public,
        ).build(JcaContentSignerBuilder("SHA256withRSA").build(kp.private))
        val cert = JcaX509CertificateConverter().getCertificate(holder)

        val ks = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        ks.setKeyEntry(DEBUG_ALIAS, kp.private, DEBUG_PASS, arrayOf(cert))
        debugFile.outputStream().use { ks.store(it, DEBUG_PASS) }
    }

    private fun load(file: File, storePass: CharArray, alias: String, keyPass: CharArray, label: String): Credentials {
        val ks = openKeystore(file, storePass)
        val a = alias.ifBlank {
            ks.aliases().toList().firstOrNull { ks.isKeyEntry(it) } ?: throw IOException("Keystore không chứa khoá riêng nào")
        }
        val key = ks.getKey(a, keyPass) as? PrivateKey ?: throw IOException("Không lấy được private key (sai alias hoặc mật khẩu khoá?)")
        val chain = ks.getCertificateChain(a)?.map { it as X509Certificate } ?: throw IOException("Alias '$a' không có chuỗi chứng chỉ")
        return Credentials(key, chain, label)
    }

    private fun openKeystore(file: File, pass: CharArray): KeyStore {
        val errors = ArrayList<String>()
        for (type in listOf("PKCS12", "BKS", "JKS")) {
            try {
                return KeyStore.getInstance(type).also { ks -> file.inputStream().use { ks.load(it, pass) } }
            } catch (e: Exception) {
                errors += "$type: ${e.message}"
            }
        }
        throw IOException("Không mở được keystore (sai mật khẩu hoặc định dạng không hỗ trợ). ${errors.joinToString("; ")}")
    }

    private companion object {
        val DEBUG_PASS = "modstudio".toCharArray()
        const val DEBUG_ALIAS = "modstudio"
    }
}
