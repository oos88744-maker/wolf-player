package com.wolf.player

import android.net.Uri

/** دعم قوائم M3U العادية (بدون Xtream) مثل iptv-org */
object M3u {
    class Entry(val name: String, val url: String, val logo: String?, val groups: List<String>, val kind: Int)

    private val cache = HashMap<String, List<Entry>>()
    private val attrRe = Regex("""([\w-]+)="([^"]*)"""")

    /** رابط فيه مسار (مو هوست بس) أو ينتهي بـ m3u */
    fun looksLikePlaylist(raw: String): Boolean {
        val t = raw.trim()
        if (t.isEmpty() || t.contains("username=", true)) return false
        val low = t.lowercase().substringBefore("?")
        if (low.endsWith(".m3u") || low.endsWith(".m3u8") || low.contains("m3u")) return true
        val u = Uri.parse(if (t.startsWith("http", true)) t else "http://$t")
        val path = u.path ?: ""
        return path.length > 1
    }

    fun normUrl(raw: String): String {
        val t = raw.trim()
        return if (t.startsWith("http://", true) || t.startsWith("https://", true)) t else "https://$t"
    }

    fun load(url: String): List<Entry> {
        synchronized(this) {
            cache[url]?.let { return it }
            val body = Xtream.http(url)
            if (!body.contains("#EXTINF", true) && !body.trimStart().startsWith("#EXTM3U", true))
                throw Exception("الرابط ما رجّع قائمة M3U")
            val list = parse(body)
            cache[url] = list
            return list
        }
    }

    private fun kindOf(url: String): Int {
        val low = url.lowercase().substringBefore("?")
        return when {
            low.contains("/series/") -> Kind.EPISODE
            low.contains("/movie/") -> Kind.MOVIE
            low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".avi") -> Kind.MOVIE
            else -> Kind.LIVE
        }
    }

    private fun parse(body: String): List<Entry> {
        val out = ArrayList<Entry>()
        var name: String? = null
        var logo: String? = null
        var groups: List<String> = emptyList()
        for (line0 in body.lineSequence()) {
            val line = line0.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF", true)) {
                val comma = lastTopComma(line)
                val head = if (comma >= 0) line.substring(0, comma) else line
                name = if (comma >= 0) line.substring(comma + 1).trim() else ""
                var lg: String? = null
                var gr = ""
                for (m in attrRe.findAll(head)) {
                    when (m.groupValues[1].lowercase()) {
                        "tvg-logo" -> lg = m.groupValues[2].ifBlank { null }
                        "group-title" -> gr = m.groupValues[2]
                        "tvg-name" -> if (name.isNullOrBlank()) name = m.groupValues[2]
                    }
                }
                logo = lg
                groups = gr.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            } else if (line.startsWith("#EXTGRP:", true)) {
                if (groups.isEmpty()) groups = listOf(line.substringAfter(':').trim()).filter { it.isNotEmpty() }
            } else if (!line.startsWith("#")) {
                val n = name?.ifBlank { null } ?: line.substringAfterLast('/').substringBefore('?')
                out.add(Entry(n, line, logo, groups.ifEmpty { listOf("بدون تصنيف") }, kindOf(line)))
                name = null; logo = null; groups = emptyList()
            }
        }
        return out
    }

    /** آخر فاصلة خارج علامات التنصيص = بداية اسم القناة */
    private fun lastTopComma(s: String): Int {
        var inQ = false
        var idx = -1
        for (i in s.indices) {
            val c = s[i]
            if (c == '"') inQ = !inQ
            else if (c == ',' && !inQ) { idx = i; break }
        }
        return idx
    }

    private fun matches(e: Entry, type: Int) = when (type) {
        Kind.MOVIE -> e.kind == Kind.MOVIE
        Kind.SERIES -> e.kind == Kind.EPISODE
        else -> e.kind == Kind.LIVE
    }

    fun categories(url: String, type: Int): List<Item> {
        val counts = LinkedHashMap<String, Int>()
        var total = 0
        for (e in load(url)) {
            if (!matches(e, type)) continue
            total++
            for (g in e.groups) counts[g] = (counts[g] ?: 0) + 1
        }
        val out = ArrayList<Item>(counts.size + 1)
        if (total == 0) return out
        out.add(Item(Kind.CAT, "", "الكل", sub = "$total"))
        counts.keys.sortedBy { it.lowercase() }.forEach { g ->
            out.add(Item(Kind.CAT, g, g, sub = "${counts[g]}"))
        }
        return out
    }

    fun streams(url: String, type: Int, group: String): List<Item> {
        val out = ArrayList<Item>()
        for (e in load(url)) {
            if (!matches(e, type)) continue
            if (group.isNotEmpty() && group !in e.groups) continue
            out.add(Item(e.kind, e.url, e.name, e.logo, null, null))
        }
        return out
    }
}
