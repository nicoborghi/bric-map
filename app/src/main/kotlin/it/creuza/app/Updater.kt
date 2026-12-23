package it.creuza.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.serialization.json.*
import java.io.File

class Release(val version: String, val notes: String, val apk: String, val sha: String, val size: Long)

/** Aggiornamenti dalle release GitHub: al massimo una volta al giorno e mai in cammino. */
object Updater {
    fun newer(a: String, b: String): Boolean {
        fun p(s: String) = s.removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        val x = p(a); val y = p(b)
        for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
        return false
    }

    fun parse(json: String): Release? {
        for (r in Json.parseToJsonElement(json).jsonArray.map { it.jsonObject }) {
            val tag = r["tag_name"]!!.jsonPrimitive.content
            if (!Regex("v\\d+(\\.\\d+)*").matches(tag) || r["draft"]?.jsonPrimitive?.booleanOrNull == true || r["prerelease"]?.jsonPrimitive?.booleanOrNull == true) continue
            val a = r["assets"]!!.jsonArray.map { it.jsonObject }
            fun url(s: String) = a.firstOrNull { it["name"]!!.jsonPrimitive.content.endsWith(s) }
            val apk = url(".apk") ?: continue; val sum = url(".apk.sha256") ?: continue
            return Release(tag.removePrefix("v"), r["body"]?.jsonPrimitive?.contentOrNull.orEmpty(), apk["browser_download_url"]!!.jsonPrimitive.content, sum["browser_download_url"]!!.jsonPrimitive.content, apk["size"]!!.jsonPrimitive.long)
        }
        return null
    }

    /** Nuova versione, se c'è. Con [manual] ignora il limite giornaliero. Lancia eccezione senza rete. */
    fun check(manual: Boolean): Release? {
        if (HikeControl.active.value != null) return null
        val now = System.currentTimeMillis()
        if (!manual && now - (G.db.get("lastUpdateCheck")?.toLongOrNull() ?: 0) < 86_400_000) return null
        G.db.put("lastUpdateCheck", "$now")
        val r = http("https://api.github.com/repos/${BuildConfig.REPO}/releases?per_page=15").use { it.stream.readBytes().toString(Charsets.UTF_8) }.let(::parse)
        return r?.takeIf { newer(it.version, BuildConfig.VERSION_NAME) }
    }

    fun download(r: Release, onProgress: (Float) -> Unit): File {
        val dir = File(G.ctx.cacheDir, "update").apply { deleteRecursively(); mkdirs() }; val f = File(dir, "creuza-${r.version}.apk")
        val want = http(r.sha).use { it.stream.readBytes().toString(Charsets.UTF_8) }.trim().substringBefore(' ').lowercase()
        http(r.apk).use { c -> f.outputStream().use { o -> val b = ByteArray(1 shl 16); var n = 0L; while (true) { val k = c.stream.read(b); if (k < 0) break; o.write(b, 0, k); n += k; onProgress(n.toFloat() / r.size) } } }
        if (sha(f) != want || !sameSigner(G.ctx, f)) { f.delete(); throw SecurityException() }
        return f
    }

    private fun certs(p: PackageInfo?): Set<String> = (if (Build.VERSION.SDK_INT >= 28) p?.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") p?.signatures).orEmpty().map { it.toCharsString() }.toSet()

    @Suppress("DEPRECATION")
    private fun sameSigner(c: Context, f: File): Boolean {
        val fl = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val a = c.packageManager.getPackageArchiveInfo(f.path, fl); val b = c.packageManager.getPackageInfo(c.packageName, fl)
        return a?.packageName == c.packageName && certs(a).isNotEmpty() && certs(a) == certs(b)
    }

    fun install(c: Context, f: File) = c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(c, c.packageName + ".files", f), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
}
