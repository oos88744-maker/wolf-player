package com.wolf.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("wolf", Context.MODE_PRIVATE)

    var account: Account?
        get() = p.getString("acc", null)?.let { runCatching { Account.fromJson(JSONObject(it)) }.getOrNull() }
        set(v) {
            val e = p.edit()
            if (v == null) e.remove("acc") else e.putString("acc", v.toJson().toString())
            e.apply()
        }

    fun savedAccounts(): List<Account> {
        val j = runCatching { JSONArray(p.getString("saved", "[]")) }.getOrElse { JSONArray() }
        return (0 until j.length()).mapNotNull { runCatching { Account.fromJson(j.getJSONObject(it)) }.getOrNull() }
    }

    fun addSaved(a: Account) {
        val list = savedAccounts().filterNot { it.host == a.host && it.user == a.user && it.type == a.type }.toMutableList()
        list.add(0, a)
        val j = JSONArray()
        list.take(10).forEach { j.put(it.toJson()) }
        p.edit().putString("saved", j.toString()).apply()
    }

    fun favorites(): MutableList<Item> {
        val j = runCatching { JSONArray(p.getString("fav", "[]")) }.getOrElse { JSONArray() }
        return (0 until j.length()).mapNotNull { runCatching { Item.fromJson(j.getJSONObject(it)) }.getOrNull() }.toMutableList()
    }

    fun isFav(it: Item) = favorites().any { f -> f.key() == it.key() }

    /** يرجع true إذا صار مفضل */
    fun toggleFav(it: Item): Boolean {
        val list = favorites()
        val idx = list.indexOfFirst { f -> f.key() == it.key() }
        val added = idx < 0
        if (added) list.add(it) else list.removeAt(idx)
        val j = JSONArray()
        list.forEach { f -> j.put(f.toJson()) }
        p.edit().putString("fav", j.toString()).apply()
        return added
    }

    var landscape: Boolean
        get() = p.getBoolean("land", false)
        set(v) { p.edit().putBoolean("land", v).apply() }

    var aspect: Int
        get() = p.getInt("aspect", 0)
        set(v) { p.edit().putInt("aspect", v).apply() }

    /** 0 بدون، 1 Cloudflare (افتراضي) ... */
    var dnsMode: Int
        get() = p.getInt("dns", 1)
        set(v) { p.edit().putInt("dns", v).apply() }

    var proxy: String
        get() = p.getString("proxy", "") ?: ""
        set(v) { p.edit().putString("proxy", v).apply() }

    /** لغة الصوت اللي اخترتها آخر مرة — تنطبق على كل القنوات */
    var audioLang: String
        get() = p.getString("audioLang", "") ?: ""
        set(v) { p.edit().putString("audioLang", v).apply() }

    /** -1 = إضاءة تلقائية */
    var bright: Float
        get() = p.getFloat("bright", -1f)
        set(v) { p.edit().putFloat("bright", v).apply() }

    /** 0 تلقائي، 1 جوال، 2 شاشة */
    var deviceMode: Int
        get() = p.getInt("device", 0)
        set(v) { p.edit().putInt("device", v).apply() }

    /** صيغة البث المباشر اللي اشتغلت مع السيرفر */
    var liveExt: String
        get() = p.getString("liveExt", "ts") ?: "ts"
        set(v) { p.edit().putString("liveExt", v).apply() }

    var autoLast: Boolean
        get() = p.getBoolean("autoLast", true)
        set(v) { p.edit().putBoolean("autoLast", v).apply() }

    var lastKey: String
        get() = p.getString("lastKey", "") ?: ""
        set(v) { p.edit().putString("lastKey", v).apply() }

    var updateRepo: String
        get() = p.getString("repo", "oos88744-maker/wolf-player") ?: ""
        set(v) { p.edit().putString("repo", v).apply() }

    var lastUpdateCheck: Long
        get() = p.getLong("updChk", 0L)
        set(v) { p.edit().putLong("updChk", v).apply() }

    // آخر المشاهدات
    fun recents(): List<Item> {
        val j = runCatching { JSONArray(p.getString("recent", "[]")) }.getOrElse { JSONArray() }
        return (0 until j.length()).mapNotNull { runCatching { Item.fromJson(j.getJSONObject(it)) }.getOrNull() }
    }

    fun addRecent(it: Item) {
        val list = recents().filterNot { r -> r.key() == it.key() }.toMutableList()
        list.add(0, it)
        val j = JSONArray()
        list.take(20).forEach { r -> j.put(r.toJson()) }
        p.edit().putString("recent", j.toString()).apply()
    }

    // الأقسام المخفية
    fun hidden(tab: Int): Set<String> = p.getStringSet("hid_$tab", emptySet())?.toSet() ?: emptySet()

    fun setHidden(tab: Int, ids: Set<String>) {
        p.edit().putStringSet("hid_$tab", HashSet(ids)).apply()
    }

    // الترتيب: العناصر المثبتة فوق بالترتيب اللي تختاره
    fun pinned(levelKey: String): List<String> {
        val j = runCatching { JSONArray(p.getString("ord_$levelKey", "[]")) }.getOrElse { JSONArray() }
        return (0 until j.length()).map { j.optString(it) }
    }

    fun setPinned(levelKey: String, keys: List<String>) {
        val j = JSONArray()
        keys.forEach { j.put(it) }
        p.edit().putString("ord_$levelKey", j.toString()).apply()
    }

    fun ordered(levelKey: String, items: List<Item>): List<Item> {
        val pins = pinned(levelKey)
        if (pins.isEmpty()) return items
        val byKey = items.associateBy { it.key() }
        val top = pins.mapNotNull { byKey[it] }
        val set = pins.toHashSet()
        return top + items.filterNot { set.contains(it.key()) }
    }

    // فرق المزامنة المحفوظ لكل قناة + صوتية
    fun getOffset(k: String): Long = p.getLong("off_$k", 0L)
    fun setOffset(k: String, ms: Long) { p.edit().putLong("off_$k", ms).apply() }

    /** قوائم M3U للصوتيات (أكثر من قائمة) */
    fun commLists(): List<String> {
        val j = runCatching { JSONArray(p.getString("commLists", "[]")) }.getOrElse { JSONArray() }
        val out = (0 until j.length()).map { j.optString(it) }.filter { it.isNotBlank() }.toMutableList()
        val old = commM3u
        if (old.isNotBlank() && !out.contains(old)) out.add(0, old)
        return out
    }

    fun setCommLists(list: List<String>) {
        val j = JSONArray()
        list.forEach { j.put(it) }
        p.edit().putString("commLists", j.toString()).putString("commM3u", "").apply()
    }

    /** قائمة الصوتيات (الاسم، الرابط) */
    fun comms(): List<Pair<String, String>> {
        val j = runCatching { JSONArray(p.getString("comms", "[]")) }.getOrElse { JSONArray() }
        val out = ArrayList<Pair<String, String>>()
        for (i in 0 until j.length()) {
            val o = j.optJSONObject(i) ?: continue
            val u = o.optString("u", "")
            if (u.isNotBlank()) out.add(o.optString("n", "صوت") to u)
        }
        return out
    }

    fun setComms(list: List<Pair<String, String>>) {
        val j = JSONArray()
        for (pr in list) j.put(JSONObject().put("n", pr.first).put("u", pr.second))
        p.edit().putString("comms", j.toString()).apply()
    }

    var commM3u: String
        get() = p.getString("commM3u", "") ?: ""
        set(v) { p.edit().putString("commM3u", v).apply() }

    fun syncSince(uid: String): Long = p.getLong("syncSince_$uid", 0L)
    fun setSyncSince(uid: String, v: Long) { p.edit().putLong("syncSince_$uid", v).apply() }

    /** حلقة / فيلم انتهت مشاهدته */
    fun isDone(key: String): Boolean = p.getBoolean("done_$key", false)
    fun setDone(key: String) { p.edit().putBoolean("done_$key", true).apply() }

    /** آخر حلقة اتفرجت عليها في المسلسل */
    fun lastEp(seriesId: String): String = p.getString("lastEp_$seriesId", "") ?: ""
    fun setLastEp(seriesId: String, epKey: String) { p.edit().putString("lastEp_$seriesId", epKey).apply() }

    fun getPos(key: String): Long = p.getLong("pos_$key", 0L)
    fun setPos(key: String, ms: Long) {
        val e = p.edit()
        if (ms <= 0) e.remove("pos_$key") else e.putLong("pos_$key", ms)
        e.apply()
    }
}

/** بيانات مشتركة بين الشاشات */
object Session {
    /** رقم المسلسل لو الحلقات مفتوحة من صفحة مسلسل */
    var seriesId: String? = null
    var series: Item? = null
    var playlist: List<Item> = emptyList()
    var index: Int = 0
}
