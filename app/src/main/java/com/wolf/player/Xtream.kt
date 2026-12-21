package com.wolf.player

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Account(val host: String, val user: String, val pass: String, val type: String = "xtream") {
    /** حساب قائمة M3U عادية (host = رابط القائمة كامل) */
    val isM3u: Boolean get() = type == "m3u"

    fun toJson(): JSONObject = JSONObject().put("host", host).put("user", user).put("pass", pass).put("type", type)

    companion object {
        fun fromJson(o: JSONObject) = Account(o.getString("host"), o.optString("user"), o.optString("pass"),
            o.optString("type", "xtream").ifBlank { "xtream" })
    }
}

object Kind {
    const val CAT = 0
    const val LIVE = 1
    const val MOVIE = 2
    const val SERIES = 3
    const val EPISODE = 4
    const val FAV = 9
    const val RECENT = 8
}

data class Item(
    val kind: Int,
    val id: String,
    val name: String,
    val icon: String? = null,
    val ext: String? = null,
    val sub: String? = null
) {
    fun key() = "$kind:$id"
    fun playable() = kind == Kind.LIVE || kind == Kind.MOVIE || kind == Kind.EPISODE

    fun toJson(): JSONObject = JSONObject()
        .put("kind", kind).put("id", id).put("name", name)
        .put("icon", icon ?: "").put("ext", ext ?: "").put("sub", sub ?: "")

    companion object {
        fun fromJson(o: JSONObject) = Item(
            o.getInt("kind"), o.getString("id"), o.getString("name"),
            o.optString("icon").ifBlank { null }, o.optString("ext").ifBlank { null },
            o.optString("sub").ifBlank { null }
        )
    }
}

/** معلومات الاشتراك */
data class SubInfo(val status: String, val expiry: Long?, val active: String, val max: String, val note: String? = null) {
    fun text(): String {
        if (note != null) return note
        val exp = if (expiry == null || expiry <= 0) "غير محدود" else {
            val d = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(expiry * 1000))
            val days = ((expiry * 1000 - System.currentTimeMillis()) / 86_400_000L)
            if (days < 0) "$d (منتهي)" else "$d (باقي $days يوم)"
        }
        return "الحالة: $status • ينتهي: $exp • الأجهزة: $active/$max"
    }
}

object Xtream {
    const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"

    /** يقبل هوست بأي شكل ويرجعه http://host:port */
    fun normHost(raw: String): String {
        var h = raw.trim()
        if (h.isEmpty()) return h
        if (!h.startsWith("http://", true) && !h.startsWith("https://", true)) h = "http://$h"
        val u = Uri.parse(h)
        return "${u.scheme}://${u.encodedAuthority}"
    }

    /** يسحب الهوست واليوزر والباسورد من رابط M3U أو رابط player_api */
    fun fromLink(link: String): Account? {
        val t = link.trim()
        if (!t.contains("username=", true)) return null
        val u = Uri.parse(if (t.startsWith("http", true)) t else "http://$t")
        val user = u.getQueryParameter("username") ?: return null
        val pass = u.getQueryParameter("password") ?: return null
        if (u.encodedAuthority.isNullOrBlank()) return null
        return Account("${u.scheme}://${u.encodedAuthority}", user, pass)
    }

    fun http(url: String): String {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", UA).build()
        val body: String
        try {
            val r = Net.get().newCall(req).execute()
            val code = r.code
            val text = r.body?.string() ?: ""
            r.close()
            if (code !in 200..299) throw Exception("السيرفر رد بـ $code")
            body = text
        } catch (e: java.net.UnknownHostException) {
            throw Exception("ما قدر يوصل للسيرفر (غالباً محجوب) — جرّب ⚙ تجاوز الحجب")
        } catch (e: java.net.SocketTimeoutException) {
            throw Exception("السيرفر ما رد (انتهت المهلة) — جرّب ⚙ تجاوز الحجب أو بروكسي")
        } catch (e: java.net.ConnectException) {
            throw Exception("الاتصال مرفوض — ممكن محجوب، جرّب بروكسي من ⚙")
        }
        return body
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun api(a: Account, action: String?, extra: String = ""): String {
        val url = "${a.host}/player_api.php?username=${enc(a.user)}&password=${enc(a.pass)}" +
            (if (action != null) "&action=$action" else "") + extra
        return http(url)
    }

    private fun arr(s: String): JSONArray {
        val t = s.trim()
        return if (t.startsWith("[")) JSONArray(t) else JSONArray()
    }

    private fun str(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k, "")

    fun login(a: Account): SubInfo {
        if (a.isM3u) {
            val n = M3u.load(a.host).size
            if (n == 0) throw Exception("القائمة فاضية أو الرابط مو قائمة M3U")
            return SubInfo("M3U", null, "", "", "قائمة M3U • $n قناة")
        }
        val body = api(a, null)
        val o = try { JSONObject(body) } catch (e: Exception) { throw Exception("الرد مو بصيغة Xtream — تأكد من الهوست") }
        val ui = o.optJSONObject("user_info") ?: throw Exception("السيرفر ما رجّع بيانات اشتراك")
        if (ui.optInt("auth", 0) != 1) throw Exception("اسم المستخدم أو كلمة المرور غلط")
        return SubInfo(
            str(ui, "status").ifBlank { "Active" },
            str(ui, "exp_date").toLongOrNull(),
            str(ui, "active_cons").ifBlank { "0" },
            str(ui, "max_connections").ifBlank { "?" }
        )
    }

    fun categories(a: Account, type: Int): List<Item> {
        if (a.isM3u) return M3u.categories(a.host, type)
        val action = when (type) {
            Kind.LIVE -> "get_live_categories"
            Kind.MOVIE -> "get_vod_categories"
            else -> "get_series_categories"
        }
        val j = arr(api(a, action))
        val out = ArrayList<Item>(j.length() + 1)
        out.add(Item(Kind.CAT, "", "الكل"))
        for (i in 0 until j.length()) {
            val o = j.optJSONObject(i) ?: continue
            out.add(Item(Kind.CAT, str(o, "category_id"), str(o, "category_name")))
        }
        return out
    }

    fun streams(a: Account, type: Int, catId: String): List<Item> {
        if (a.isM3u) return M3u.streams(a.host, type, catId)
        val cat = if (catId.isNotEmpty()) "&category_id=${enc(catId)}" else ""
        val out = ArrayList<Item>()
        when (type) {
            Kind.LIVE -> {
                val j = arr(api(a, "get_live_streams", cat))
                for (i in 0 until j.length()) {
                    val o = j.optJSONObject(i) ?: continue
                    val (nm, tag) = Names.clean(str(o, "name"))
                    out.add(Item(Kind.LIVE, str(o, "stream_id"), nm, str(o, "stream_icon"), str(o, "category_id"), tag))
                }
            }
            Kind.MOVIE -> {
                val j = arr(api(a, "get_vod_streams", cat))
                for (i in 0 until j.length()) {
                    val o = j.optJSONObject(i) ?: continue
                    val rating = str(o, "rating")
                    out.add(Item(Kind.MOVIE, str(o, "stream_id"), str(o, "name"), str(o, "stream_icon"),
                        str(o, "container_extension").ifBlank { "mp4" },
                        if (rating.isNotBlank() && rating != "0") "⭐ $rating" else null))
                }
            }
            else -> {
                val j = arr(api(a, "get_series", cat))
                for (i in 0 until j.length()) {
                    val o = j.optJSONObject(i) ?: continue
                    out.add(Item(Kind.SERIES, str(o, "series_id"), str(o, "name"), str(o, "cover")))
                }
            }
        }
        return out
    }

    fun episodes(a: Account, series: Item): List<Item> {
        val o = JSONObject(api(a, "get_series_info", "&series_id=${enc(series.id)}"))
        val eps = o.optJSONObject("episodes") ?: return emptyList()
        val seasons = eps.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: 0 }
        val out = ArrayList<Item>()
        for (s in seasons) {
            val list = eps.optJSONArray(s) ?: continue
            for (i in 0 until list.length()) {
                val e = list.optJSONObject(i) ?: continue
                val num = str(e, "episode_num")
                val title = str(e, "title")
                val img = e.optJSONObject("info")?.let { str(it, "movie_image") }?.ifBlank { null } ?: series.icon
                out.add(Item(Kind.EPISODE, str(e, "id"), "الموسم $s - الحلقة $num", img,
                    str(e, "container_extension").ifBlank { "mp4" },
                    if (title.isNotBlank()) title else series.name))
            }
        }
        return out
    }

    fun streamUrl(a: Account, it: Item, liveExt: String = "m3u8"): String = if (a.isM3u) it.id else when (it.kind) {
        Kind.LIVE -> "${a.host}/live/${a.user}/${a.pass}/${it.id}.$liveExt"
        Kind.MOVIE -> "${a.host}/movie/${a.user}/${a.pass}/${it.id}.${it.ext ?: "mp4"}"
        else -> "${a.host}/series/${a.user}/${a.pass}/${it.id}.${it.ext ?: "mp4"}"
    }
}
