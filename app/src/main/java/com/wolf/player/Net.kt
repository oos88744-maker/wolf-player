package com.wolf.player

import android.app.Activity
import android.app.Application
import android.content.Context
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import coil.ImageLoader
import coil.ImageLoaderFactory
import okhttp3.Call
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class WolfApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Net.init(this)
    }

    // الصور تمر بنفس الاتصال (تجاوز الحجب + User-Agent)
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .callFactory(Net.callFactory)
        .crossfade(false)
        .respectCacheHeaders(false)
        .build()
}

object Net {
    private lateinit var app: Context
    @Volatile private var client: OkHttpClient? = null

    val DNS_NAMES = arrayOf(
        "بدون (DNS الجهاز)",
        "Cloudflare 1.1.1.1",
        "Google 8.8.8.8",
        "AdGuard",
        "Quad9"
    )

    fun init(ctx: Context) { app = ctx.applicationContext }

    fun get(): OkHttpClient {
        client?.let { return it }
        synchronized(this) {
            val c = client ?: build()
            client = c
            return c
        }
    }

    fun reset() {
        synchronized(this) { client = null }
    }

    val callFactory = object : Call.Factory {
        override fun newCall(request: Request): Call = get().newCall(request)
    }

    private fun build(): OkHttpClient {
        val s = Store(app)
        val b = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
        parseProxy(s.proxy)?.let { b.proxy(it) }
        val boot = b.build()
        b.dns(CachedDns(doh(s.dnsMode, boot)))
        b.addInterceptor(Interceptor { ch ->
            val r = ch.request()
            ch.proceed(if (r.header("User-Agent") == null) r.newBuilder().header("User-Agent", Xtream.UA).build() else r)
        })
        return b.build()
    }

    private fun doh(mode: Int, boot: OkHttpClient): Dns? {
        val (url, ips) = when (mode) {
            1 -> "https://cloudflare-dns.com/dns-query" to listOf("1.1.1.1", "1.0.0.1")
            2 -> "https://dns.google/dns-query" to listOf("8.8.8.8", "8.8.4.4")
            3 -> "https://dns.adguard-dns.com/dns-query" to listOf("94.140.14.14", "94.140.15.15")
            4 -> "https://dns.quad9.net/dns-query" to listOf("9.9.9.9", "149.112.112.112")
            else -> return null
        }
        return runCatching {
            DnsOverHttps.Builder()
                .client(boot)
                .url(url.toHttpUrl())
                .bootstrapDnsHosts(ips.map { InetAddress.getByName(it) })
                .includeIPv6(false)
                .build()
        }.getOrNull()
    }

    /** يقبل 1.2.3.4:8080 أو http://.. أو socks://.. */
    fun parseProxy(raw: String): Proxy? {
        var t = raw.trim()
        if (t.isEmpty()) return null
        val socks = t.startsWith("socks", true)
        t = t.substringAfter("://")
        val host = t.substringBeforeLast(":").trim()
        val port = t.substringAfterLast(":").trim().trimEnd('/').toIntOrNull() ?: return null
        if (host.isEmpty()) return null
        return Proxy(if (socks) Proxy.Type.SOCKS else Proxy.Type.HTTP, InetSocketAddress.createUnresolved(host, port))
    }

    private class CachedDns(private val doh: Dns?) : Dns {
        private val cache = ConcurrentHashMap<String, Pair<Long, List<InetAddress>>>()

        override fun lookup(hostname: String): List<InetAddress> {
            val isIp = hostname.all { it.isDigit() || it == '.' } || hostname.contains(':')
            if (isIp || doh == null) return Dns.SYSTEM.lookup(hostname)
            cache[hostname]?.let { if (System.currentTimeMillis() - it.first < 600_000) return it.second }
            var res: List<InetAddress> = emptyList()
            try { res = doh.lookup(hostname) } catch (e: Exception) { }
            if (res.isEmpty()) res = Dns.SYSTEM.lookup(hostname)
            cache[hostname] = System.currentTimeMillis() to res
            return res
        }
    }
}

/** نافذة إعدادات الاتصال (تجاوز الحجب) */
fun showNetSettings(act: Activity, onSaved: () -> Unit = {}) {
    val s = Store(act)
    val d = act.resources.displayMetrics.density
    val pad = (18 * d).toInt()
    val box = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pad, pad / 2, pad, 0)
    }
    box.addView(TextView(act).apply {
        text = "إذا الاشتراك محجوب عندك، اختر DNS آمن (يتجاوز حجب الشركة):"
        setTextColor(act.getColor(R.color.mut))
    })
    val rg = RadioGroup(act)
    Net.DNS_NAMES.forEachIndexed { i, n ->
        rg.addView(RadioButton(act).apply { id = 1000 + i; text = n })
    }
    rg.check(1000 + s.dnsMode)
    box.addView(rg)
    box.addView(TextView(act).apply {
        text = "\nبروكسي (اختياري) إذا الحجب أقوى:\nمثال 1.2.3.4:8080 أو socks://1.2.3.4:1080"
        setTextColor(act.getColor(R.color.mut))
    })
    val et = EditText(act).apply {
        setText(s.proxy)
        hint = "بدون بروكسي"
        isSingleLine = true
    }
    box.addView(et)

    AlertDialog.Builder(act)
        .setTitle("⚙ تجاوز الحجب")
        .setView(ScrollView(act).apply { addView(box) })
        .setPositiveButton("حفظ") { _, _ ->
            val m = rg.checkedRadioButtonId - 1000
            if (m in Net.DNS_NAMES.indices) s.dnsMode = m
            val px = et.text.toString().trim()
            if (px.isNotEmpty() && Net.parseProxy(px) == null) {
                Toast.makeText(act, "صيغة البروكسي غلط — تم تجاهله", Toast.LENGTH_LONG).show()
                s.proxy = ""
            } else s.proxy = px
            Net.reset()
            Toast.makeText(act, "تم الحفظ ✔", Toast.LENGTH_SHORT).show()
            onSaved()
        }
        .setNegativeButton("إلغاء", null)
        .show()
}
