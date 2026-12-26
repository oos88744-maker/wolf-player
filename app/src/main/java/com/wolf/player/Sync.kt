package com.wolf.player

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * مزامنة المشاهدة بين الجوال والشاشة واللاب توب (نفس الاشتراك = نفس البيانات).
 * المفاتيح:  p:<kind:id> مكان التوقف  •  l:<seriesId> آخر حلقة  •  r:<kind:id> الأخيرة
 */
object Sync {
    private const val BASE = "https://os-player-sync.oos88744.workers.dev/v1/"
    private val pending = ConcurrentHashMap<String, Pair<String, Long>>()
    private val exec = Executors.newSingleThreadExecutor()
    private val JSON = "application/json".toMediaType()

    fun uid(a: Account): String {
        val src = if (a.isM3u) a.host else a.host.lowercase() + "|" + a.user
        val d = MessageDigest.getInstance("SHA-256").digest(src.toByteArray())
        return d.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun queue(k: String, v: JSONObject) { pending[k] = v.toString() to System.currentTimeMillis() }

    fun pos(key: String, posMs: Long, durMs: Long, done: Boolean) =
        queue("p:$key", JSONObject().put("pos", posMs / 1000).put("dur", durMs / 1000).put("done", done))

    fun lastEp(seriesId: String, epKey: String) = queue("l:$seriesId", JSONObject().put("ep", epKey))

    fun recent(it: Item) = queue("r:${it.key()}", JSONObject().put("n", it.name).put("i", it.icon ?: "").put("e", it.ext ?: ""))

    /** يرسل التغييرات للسيرفر */
    fun flush(a: Account) {
        if (pending.isEmpty()) return
        val snap = HashMap(pending)
        exec.execute {
            try {
                val arr = JSONArray()
                snap.forEach { (k, v) -> arr.put(JSONObject().put("k", k).put("v", v.first).put("t", v.second)) }
                val req = Request.Builder().url(BASE + uid(a))
                    .post(JSONObject().put("items", arr).toString().toRequestBody(JSON)).build()
                Net.get().newCall(req).execute().use { r ->
                    if (r.isSuccessful) snap.forEach { (k, v) -> if (pending[k]?.second == v.second) pending.remove(k) }
                }
            } catch (e: Exception) { }
        }
    }

    /** يجيب التغييرات من الأجهزة الثانية ويطبقها. onDone(true) لو تغيّر شي */
    fun pull(store: Store, a: Account, onDone: (Boolean) -> Unit) {
        exec.execute {
            var changed = false
            try {
                val id = uid(a)
                val since = store.syncSince(id)
                val req = Request.Builder().url(BASE + id + "?since=" + since).build()
                Net.get().newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@use
                    val o = JSONObject(r.body?.string() ?: "{}")
                    val items = o.optJSONArray("items") ?: JSONArray()
                    val recents = ArrayList<Pair<Long, Item>>()
                    for (i in 0 until items.length()) {
                        val it = items.getJSONObject(i)
                        val k = it.getString("k")
                        if (pending.containsKey(k)) continue
                        val v = runCatching { JSONObject(it.getString("v")) }.getOrNull() ?: continue
                        val t = it.optLong("t")
                        when {
                            k.startsWith("p:") -> {
                                val key = k.substring(2)
                                if (v.optBoolean("done")) { store.setDone(key); store.setPos(key, 0) }
                                else store.setPos(key, v.optLong("pos") * 1000)
                            }
                            k.startsWith("l:") -> store.setLastEp(k.substring(2), v.optString("ep"))
                            k.startsWith("r:") -> {
                                val parts = k.substring(2).split(":", limit = 2)
                                val kind = parts.getOrNull(0)?.toIntOrNull() ?: continue
                                val sid = parts.getOrNull(1) ?: continue
                                recents.add(t to Item(kind, sid, v.optString("n"),
                                    v.optString("i").ifBlank { null }, v.optString("e").ifBlank { null }))
                            }
                        }
                        changed = true
                    }
                    recents.sortedBy { it.first }.forEach { store.addRecent(it.second) }
                    store.setSyncSince(id, o.optLong("now", since))
                }
            } catch (e: Exception) { }
            onDone(changed)
        }
    }
}
