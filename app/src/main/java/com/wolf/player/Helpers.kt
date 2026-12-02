package com.wolf.player

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** يتعرف على نوع الجهاز: شاشة أندرويد أو جوال (أو حسب اختيارك من الإعدادات) */
object Device {
    fun isTv(ctx: Context): Boolean {
        when (Store(ctx).deviceMode) {
            1 -> return false
            2 -> return true
        }
        val ui = ctx.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        if (ui.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val pm = ctx.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    }
}

/** حفظ القوائم في الجهاز عشان تفتح فوراً */
object ListCache {
    private fun file(ctx: Context, key: String): File {
        val h = Integer.toHexString(key.hashCode())
        return File(ctx.cacheDir, "lc_${h}_${key.length}.json")
    }

    fun get(ctx: Context, key: String): List<Item>? = try {
        val f = file(ctx, key)
        if (!f.exists()) null else {
            val j = JSONArray(f.readText())
            val out = ArrayList<Item>(j.length())
            for (i in 0 until j.length()) out.add(Item.fromJson(j.getJSONObject(i)))
            out
        }
    } catch (e: Exception) { null }

    fun put(ctx: Context, key: String, list: List<Item>) {
        try {
            val j = JSONArray()
            for (it in list) j.put(it.toJson())
            file(ctx, key).writeText(j.toString())
        } catch (e: Exception) { }
    }

    /** مفتاح خاص بكل اشتراك */
    fun key(acc: Account, k: String) = "${acc.user}@${acc.host}|$k"
}

/** تنظيف أسماء القنوات واستخراج الجودة */
object Names {
    private val tagRe = Regex("""(?i)\b(4K|UHD|FHD|FULL ?HD|HD|SD|HEVC|H\.?265|1080P?|720P?|50FPS|60FPS)\b""")
    private val junkRe = Regex("""[|★☆✪◉●▶►◆■□▪▫♦♢✦✧❖•·_~^]+""")
    private val emptyBr = Regex("""[\[(]\s*[\])]""")
    private val spaces = Regex("""\s{2,}""")
    private val prefixRe = Regex("""^[A-Za-z]{2,3}\s*[:|\-]\s*""")
    private val nonWord = Regex("""[^\p{L}\p{N}]""")

    private fun normTag(t: String): String {
        val u = t.uppercase().replace(" ", "").replace(".", "")
        return when (u) {
            "FULLHD", "1080", "1080P" -> "FHD"
            "UHD" -> "4K"
            "720", "720P" -> "HD"
            "H265" -> "HEVC"
            else -> u
        }
    }

    fun clean(raw: String): Pair<String, String?> {
        val tags = tagRe.findAll(raw).map { normTag(it.value) }.distinct().toList()
        var s = tagRe.replace(raw, " ")
        s = junkRe.replace(s, " ")
        s = emptyBr.replace(s, " ")
        s = spaces.replace(s, " ").trim().trim('-', ':', ' ')
        if (s.isEmpty()) s = raw.trim()
        return s to (if (tags.isEmpty()) null else tags.joinToString(" "))
    }

    /** مفتاح يجمع النسخ المكررة من نفس القناة (HD / FHD / 4K) */
    fun groupKey(name: String): String {
        val base = clean(name).first.lowercase()
        return nonWord.replace(prefixRe.replace(base, ""), "")
    }

    private val matchRe = Regex("""(?i)(\svs\.?\s|\sv\s|\sx\s|ضد|مباراة|\d{1,2}:\d{2})""")
    private val eventCatRe = Regex("""(?i)(event|ppv|match|live ?sport|مباريات|احداث|أحداث)""")

    fun looksLikeMatch(name: String) = matchRe.containsMatchIn(name)
    fun isEventCategory(name: String) = eventCatRe.containsMatchIn(name)
}

/** التحديث من داخل التطبيق عبر GitHub Releases */
object Updater {
    class Info(val tag: String, val build: Long, val url: String)

    fun currentBuild(ctx: Context): Long = try {
        PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))
    } catch (e: Exception) { 0L }

    fun check(ctx: Context): Info? {
        val repo = Store(ctx).updateRepo.trim().trim('/')
        if (repo.isEmpty()) return null
        val o = JSONObject(Xtream.http("https://api.github.com/repos/$repo/releases/latest"))
        val tag = o.optString("tag_name", "")
        val build = tag.filter { it.isDigit() }.toLongOrNull() ?: return null
        val assets = o.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (a.optString("name", "").endsWith(".apk", true)) {
                return Info(tag, build, a.optString("browser_download_url", ""))
            }
        }
        return null
    }

    fun download(ctx: Context, url: String, progress: (Int) -> Unit): File {
        val out = File(ctx.cacheDir, "update.apk")
        val req = okhttp3.Request.Builder().url(url).build()
        Net.get().newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw Exception("فشل التحميل (${r.code})")
            val body = r.body ?: throw Exception("ملف فاضي")
            val total = body.contentLength()
            body.byteStream().use { input ->
                out.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        os.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; progress(pct) }
                        }
                    }
                }
            }
        }
        return out
    }

    /** يرجع false إذا يحتاج يسمح بتثبيت التطبيقات أول */
    fun install(act: Activity, file: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !act.packageManager.canRequestPackageInstalls()) {
            act.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName))
            )
            return false
        }
        val uri = FileProvider.getUriForFile(act, act.packageName + ".files", file)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        act.startActivity(i)
        return true
    }
}
