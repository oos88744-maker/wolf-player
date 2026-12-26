package com.wolf.player

import android.content.Intent
import android.os.Bundle
import android.os.Parcelable
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.concurrent.Executors

/** مستوى في القائمة: يحفظ مكان التمرير والبحث عشان ترجع لنفس المكان */
class Level(
    val title: String,
    val key: String,
    var raw: List<Item>,
    var state: Parcelable? = null,
    var query: String = ""
)

class MainActivity : AppCompatActivity() {
    private lateinit var store: Store
    private lateinit var acc: Account
    private lateinit var adapter: ItemAdapter
    private lateinit var list: RecyclerView
    private lateinit var lm: LinearLayoutManager
    private lateinit var progress: ProgressBar
    private lateinit var empty: TextView
    private lateinit var search: EditText
    private lateinit var back: TextView
    private lateinit var path: TextView
    private lateinit var subinfo: TextView
    private lateinit var tabs: Map<Int, TextView>
    private var tv = false

    private val exec = Executors.newSingleThreadExecutor()
    private val bg = Executors.newSingleThreadExecutor()
    private var tab = Kind.LIVE
    private val stacks = HashMap<Int, ArrayList<Level>>()
    private val stack: ArrayList<Level> get() = stacks.getOrPut(tab) { ArrayList() }
    private var shown: List<Item> = emptyList()
    private var reqId = 0
    private var muteSearch = false
    private val allCache = HashMap<Int, List<Item>>()
    private val loadingAll = HashSet<Int>()
    private var lastClicked: String? = null
    private var currentSeries: Item? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        val a = store.account
        if (a == null) {
            startActivity(Intent(this, LoginActivity::class.java)); finish(); return
        }
        acc = a
        tv = Device.isTv(this)
        setContentView(R.layout.activity_main)

        list = findViewById(R.id.list)
        progress = findViewById(R.id.progress)
        empty = findViewById(R.id.empty)
        search = findViewById(R.id.search)
        back = findViewById(R.id.back)
        path = findViewById(R.id.path)
        subinfo = findViewById(R.id.subinfo)

        adapter = ItemAdapter(store, tv, { onItem(it) }, { onLongItem(it) })
        val topKey = stack.lastOrNull()?.key ?: ""
        adapter.activeKey = if (topKey.startsWith("e_")) store.lastEp(topKey.removePrefix("e_")).ifEmpty { null } else store.lastKey
        if (topKey.startsWith("e_")) adapter.activeKey?.let { k -> lastClicked = k }
        lm = LinearLayoutManager(this)
        list.layoutManager = lm
        list.adapter = adapter
        list.setItemViewCacheSize(30)

        tabs = mapOf(
            Kind.LIVE to findViewById(R.id.tabLive),
            Kind.MOVIE to findViewById(R.id.tabVod),
            Kind.SERIES to findViewById(R.id.tabSeries),
            Kind.FAV to findViewById(R.id.tabFav),
            Kind.RECENT to findViewById(R.id.tabRecent)
        )
        tabs.forEach { (k, v) -> v.setOnClickListener { openTab(k) } }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (muteSearch) return
                stack.lastOrNull()?.query = s?.toString() ?: ""
                applyFilter()
                list.scrollToPosition(0)
            }
        })

        back.setOnClickListener { goBack() }
        findViewById<TextView>(R.id.logout).setOnClickListener { logout() }
        findViewById<TextView>(R.id.settings).setOnClickListener { showSettings() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    search.text.isNotEmpty() && search.hasFocus() -> search.setText("")
                    stack.size > 1 -> goBack()
                    else -> finish()
                }
            }
        })

        loadInfo()
        openTab(Kind.LIVE)
        checkUpdate(false)

        // تشغيل آخر قناة عند فتح التطبيق
        if (savedInstanceState == null && store.autoLast && store.lastKey.isNotEmpty()) {
            val pl = ListCache.get(this, ListCache.key(acc, "last_playlist"))
            val idx = pl?.indexOfFirst { it.key() == store.lastKey } ?: -1
            if (pl != null && idx >= 0) {
                Session.playlist = pl
                Session.index = idx
                startActivity(Intent(this, PlayerActivity::class.java))
            }
        }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun loadInfo() {
        subinfo.text = "جاري جلب معلومات الاشتراك..."
        Thread {
            val r = runCatching { Xtream.login(acc) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                subinfo.text = r.fold({ it.text() }, { "تعذر جلب الاشتراك: ${it.message}" })
            }
        }.start()
    }

    // ---------------- التبويبات والمستويات ----------------

    private fun saveScroll() {
        stack.lastOrNull()?.state = lm.onSaveInstanceState()
    }

    private fun openTab(t: Int) {
        if (stacks.containsKey(tab)) saveScroll()
        tab = t
        reqId++
        progress.visibility = View.GONE
        tabs.forEach { (k, v) ->
            v.setTextColor(getColor(if (k == t) R.color.acc else R.color.mut))
            v.paint.isFakeBoldText = k == t
            v.invalidate()
        }
        when {
            t == Kind.FAV -> {
                val s = stack
                if (s.isEmpty()) s.add(Level("المفضلة", "fav", store.favorites())) else s[0].raw = store.favorites()
                showLevel(true)
            }
            t == Kind.RECENT -> {
                stack.clear()
                stack.add(Level("آخر المشاهدات", "recent", store.recents()))
                showLevel(false)
            }
            stack.isNotEmpty() -> showLevel(true)
            else -> {
                val title = when (t) { Kind.LIVE -> "مباشر"; Kind.MOVIE -> "أفلام"; else -> "مسلسلات" }
                load(title, "cats_$t") {
                    val c = Xtream.categories(acc, t)
                    if (t == Kind.LIVE && c.isNotEmpty()) {
                        listOf(c[0], Item(Kind.CAT, "__now", "⚽ مباريات الحين")) + c.drop(1)
                    } else c
                }
            }
        }
    }

    /** يعرض المحفوظ فوراً ويحدّث من السيرفر بالخلفية */
    private fun load(title: String, key: String, fn: () -> List<Item>) {
        val id = ++reqId
        val target = stack
        val ck = ListCache.key(acc, key)
        val cached = ListCache.get(this, ck)
        if (cached != null) {
            progress.visibility = View.GONE
            target.add(Level(title, key, cached))
            showLevel(false)
        } else {
            progress.visibility = View.VISIBLE
            empty.visibility = View.GONE
        }
        exec.execute {
            val r = runCatching(fn)
            r.getOrNull()?.let { ListCache.put(this, ck, it) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (cached != null) {
                    val fresh = r.getOrNull() ?: return@runOnUiThread
                    val lv = target.lastOrNull { it.key == key } ?: return@runOnUiThread
                    if (fresh != lv.raw) {
                        lv.raw = fresh
                        if (target === stack && stack.lastOrNull() === lv) refreshKeepScroll()
                    }
                    return@runOnUiThread
                }
                if (id != reqId) return@runOnUiThread
                progress.visibility = View.GONE
                r.onSuccess {
                    target.add(Level(title, key, it))
                    showLevel(false)
                }.onFailure {
                    empty.text = "خطأ: ${it.message}\n\nاضغط هنا لإعادة المحاولة"
                    empty.visibility = View.VISIBLE
                    empty.isFocusable = true
                    empty.setOnClickListener { _ -> empty.setOnClickListener(null); load(title, key, fn) }
                    if (tv) empty.requestFocus()
                }
            }
        }
    }

    private fun levelItems(lv: Level): List<Item> {
        val ordered = store.ordered(lv.key, lv.raw)
        if (!lv.key.startsWith("cats_")) return ordered
        val hid = store.hidden(tab)
        if (hid.isEmpty()) return ordered
        return ordered.filter { it.id.isEmpty() || it.id.startsWith("__") || !hid.contains(it.id) }
    }

    private fun showLevel(restore: Boolean) {
        val lv = stack.lastOrNull() ?: return
        back.visibility = if (stack.size > 1) View.VISIBLE else View.GONE
        muteSearch = true
        search.setText(lv.query)
        muteSearch = false
        applyFilter()
        val st = lv.state
        if (restore && st != null) lm.onRestoreInstanceState(st) else list.scrollToPosition(0)
        // صفحة مسلسل: نوقف على آخر حلقة اتفرجت عليها
        if (!restore && lv.key.startsWith("e_")) {
            val last = store.lastEp(lv.key.removePrefix("e_"))
            val pos = if (last.isNotEmpty()) shown.indexOfFirst { it.key() == last } else -1
            if (pos >= 0) {
                adapter.activeKey = last
                lastClicked = last
                adapter.notifyDataSetChanged()
                list.scrollToPosition(pos)
                toast("▶ آخر حلقة: ${shown[pos].name}")
            }
        }
        if (tv) focusList()
    }

    private fun focusList() {
        list.post {
            val key = lastClicked
            val pos = if (key != null) shown.indexOfFirst { it.key() == key } else -1
            val v = if (pos >= 0) lm.findViewByPosition(pos) else null
            (v ?: lm.findViewByPosition(lm.findFirstVisibleItemPosition()))?.requestFocus()
        }
    }

    private fun applyFilter() {
        val lv = stack.lastOrNull()
        val items = if (lv != null) levelItems(lv) else emptyList()
        val q = search.text.toString().trim()
        val global = q.length >= 2 && stack.size == 1 && (tab == Kind.LIVE || tab == Kind.MOVIE || tab == Kind.SERIES)
        if (global) {
            val all = allCache[tab]
            if (all == null) {
                requestAll(tab)
                shown = emptyList()
                adapter.items = shown
                empty.text = "🔍 جاري البحث في كل الأقسام..."
                empty.visibility = View.VISIBLE
                return
            }
            shown = all.filter { it.name.contains(q, ignoreCase = true) }
            adapter.items = shown
            path.text = "🔍 بحث في كل الأقسام (${shown.size})"
        } else {
            shown = if (q.isEmpty()) items else items.filter { it.name.contains(q, ignoreCase = true) }
            adapter.items = shown
            val count = items.count { it.kind != Kind.CAT }
            path.text = stack.joinToString("  ›  ") { it.title } + if (count > 0) "  ($count)" else ""
        }
        if (shown.isEmpty() && progress.visibility != View.VISIBLE) {
            empty.text = when {
                tab == Kind.FAV && q.isEmpty() -> "ما عندك مفضلة — اضغط ☆ أو اضغط مطوّل على أي قناة"
                tab == Kind.RECENT && q.isEmpty() -> "ما فيه مشاهدات للحين"
                else -> "لا يوجد شي"
            }
            empty.setOnClickListener(null)
            empty.visibility = View.VISIBLE
        } else empty.visibility = View.GONE
    }

    /** يجيب كل قنوات/أفلام/مسلسلات القسم للبحث الشامل */
    private fun requestAll(t: Int) {
        if (allCache.containsKey(t) || loadingAll.contains(t)) return
        loadingAll.add(t)
        bg.execute {
            val ck = ListCache.key(acc, "s_${t}_")
            val list = ListCache.get(this, ck) ?: runCatching { Xtream.streams(acc, t, "") }.getOrNull()?.also {
                ListCache.put(this, ck, it)
            }
            runOnUiThread {
                loadingAll.remove(t)
                if (isFinishing) return@runOnUiThread
                if (list != null) allCache[t] = list
                if (tab == t) applyFilter()
            }
        }
    }

    private fun refreshKeepScroll() {
        val st = lm.onSaveInstanceState()
        applyFilter()
        if (st != null) lm.onRestoreInstanceState(st)
    }

    private fun goBack() {
        if (stack.size > 1) {
            reqId++
            progress.visibility = View.GONE
            stack.removeAt(stack.size - 1)
            showLevel(true)
        }
    }

    private fun onItem(it: Item) {
        saveScroll()
        lastClicked = it.key()
        when (it.kind) {
            Kind.CAT -> {
                if (it.id == "__now") {
                    load(it.name, "now_live") { findMatches() }
                } else {
                    load(it.name, "s_${tab}_${it.id}") { Xtream.streams(acc, tab, it.id) }
                }
            }
            Kind.SERIES -> {
                currentSeries = it
                load(it.name, "e_${it.id}") { Xtream.episodes(acc, it) }
            }
            else -> {
                val playable = shown.filter { x -> x.playable() }
                val top = stack.lastOrNull()?.key ?: ""
                Session.seriesId = if (it.kind == Kind.EPISODE && top.startsWith("e_")) top.removePrefix("e_") else null
                Session.series = currentSeries?.takeIf { s -> s.id == Session.seriesId }
                Session.playlist = playable
                Session.index = playable.indexOfFirst { x -> x.key() == it.key() }.coerceAtLeast(0)
                adapter.activeKey = it.key()
                startActivity(Intent(this, PlayerActivity::class.java))
            }
        }
    }

    /** «مباريات الحين»: أقسام الأحداث + القنوات اللي اسمها يدل على مباراة */
    private fun findMatches(): List<Item> {
        val cats = Xtream.categories(acc, Kind.LIVE)
        val eventIds = cats.filter { it.id.isNotEmpty() && Names.isEventCategory(it.name) }.map { it.id }.toHashSet()
        val ck = ListCache.key(acc, "s_${Kind.LIVE}_")
        val all = runCatching { Xtream.streams(acc, Kind.LIVE, "") }.getOrNull()?.also { ListCache.put(this, ck, it) }
            ?: ListCache.get(this, ck) ?: emptyList()
        return all.filter { (it.ext != null && eventIds.contains(it.ext)) || Names.looksLikeMatch(it.name) }
    }

    // ---------------- الضغط المطوّل: مفضلة / ترتيب / إخفاء ----------------

    private fun onLongItem(it: Item) {
        val lv = stack.lastOrNull() ?: return
        val opts = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        if (it.kind != Kind.CAT && it.kind != Kind.EPISODE) {
            val fav = store.isFav(it)
            opts.add(if (fav) "☆ إزالة من المفضلة" else "★ إضافة للمفضلة")
            acts.add {
                store.toggleFav(it)
                if (tab == Kind.FAV) stack[0].raw = store.favorites()
                refreshKeepScroll()
            }
        }
        val searching = search.text.toString().trim().length >= 2 && stack.size == 1
        val canOrder = !searching && !lv.key.startsWith("e_") && lv.key != "recent" && it.id != "" && !it.id.startsWith("__")
        if (canOrder) {
            val k = it.key()
            val pins = store.pinned(lv.key).toMutableList()
            val isPinned = pins.contains(k)
            opts.add("📌 رفع للأعلى")
            acts.add {
                pins.remove(k); pins.add(0, k)
                store.setPinned(lv.key, pins); refreshKeepScroll()
            }
            if (isPinned) {
                opts.add("⬆ خطوة لفوق")
                acts.add {
                    val i = pins.indexOf(k)
                    if (i > 0) { pins.removeAt(i); pins.add(i - 1, k); store.setPinned(lv.key, pins); refreshKeepScroll() }
                }
                opts.add("⬇ خطوة لتحت")
                acts.add {
                    val i = pins.indexOf(k)
                    if (i >= 0 && i < pins.size - 1) { pins.removeAt(i); pins.add(i + 1, k); store.setPinned(lv.key, pins); refreshKeepScroll() }
                }
                opts.add("✖ إلغاء التثبيت")
                acts.add { pins.remove(k); store.setPinned(lv.key, pins); refreshKeepScroll() }
            }
        }
        if (it.kind == Kind.CAT && it.id.isNotEmpty() && !it.id.startsWith("__") &&
            (tab == Kind.LIVE || tab == Kind.MOVIE || tab == Kind.SERIES)) {
            opts.add("🙈 إخفاء القسم")
            acts.add {
                store.setHidden(tab, store.hidden(tab) + it.id)
                refreshKeepScroll()
                toast("تم الإخفاء — ترجعه من ⚙ ← إدارة الأقسام")
            }
        }
        if (opts.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(it.name)
            .setItems(opts.toTypedArray()) { _, w -> acts[w]() }
            .show()
    }

    // ---------------- الإعدادات ----------------

    private fun showSettings() {
        val modes = arrayOf("تلقائي", "جوال", "شاشة أندرويد")
        val items = arrayOf(
            "🌐 تجاوز الحجب (DNS / بروكسي)",
            "📱 نوع الجهاز: " + modes[store.deviceMode.coerceIn(0, 2)] + (if (tv) "  (الحين: شاشة)" else "  (الحين: جوال)"),
            "🙈 إدارة الأقسام (إظهار / إخفاء)",
            "▶ تشغيل آخر قناة عند الفتح: " + if (store.autoLast) "✓ شغّال" else "✗ مطفي",
            "⬆ التحقق من التحديثات",
            "🗑 مسح ذاكرة القوائم"
        )
        AlertDialog.Builder(this)
            .setTitle("⚙ الإعدادات")
            .setItems(items) { _, w ->
                when (w) {
                    0 -> showNetSettings(this) {
                        loadInfo(); stacks.clear(); allCache.clear(); openTab(tab)
                    }
                    1 -> AlertDialog.Builder(this)
                        .setTitle("نوع الجهاز")
                        .setSingleChoiceItems(modes, store.deviceMode.coerceIn(0, 2)) { d, i ->
                            store.deviceMode = i
                            d.dismiss()
                            recreate()
                        }
                        .show()
                    2 -> manageCategories()
                    3 -> { store.autoLast = !store.autoLast; toast(if (store.autoLast) "✓ بيشغّل آخر قناة عند الفتح" else "✗ تم الإيقاف") }
                    4 -> checkUpdate(true)
                    5 -> {
                        cacheDir.listFiles()?.forEach { f: File -> if (f.name.startsWith("lc_")) f.delete() }
                        stacks.clear(); allCache.clear(); openTab(tab)
                        toast("تم مسح الذاكرة ✔")
                    }
                }
            }
            .show()
    }

    private fun manageCategories() {
        val t = if (tab == Kind.LIVE || tab == Kind.MOVIE || tab == Kind.SERIES) tab else Kind.LIVE
        val cats = (ListCache.get(this, ListCache.key(acc, "cats_$t")) ?: emptyList())
            .filter { it.id.isNotEmpty() && !it.id.startsWith("__") }
        if (cats.isEmpty()) { toast("افتح القسم مرة أول"); return }
        val hid = store.hidden(t)
        val checked = BooleanArray(cats.size) { !hid.contains(cats[it].id) }
        AlertDialog.Builder(this)
            .setTitle("الأقسام الظاهرة ✓")
            .setMultiChoiceItems(cats.map { it.name }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("حفظ") { _, _ ->
                store.setHidden(t, cats.filterIndexed { i, _ -> !checked[i] }.map { it.id }.toSet())
                if (tab == t) refreshKeepScroll()
                toast("تم الحفظ ✔")
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun editRepo() {
        val et = EditText(this).apply { setText(store.updateRepo); isSingleLine = true }
        AlertDialog.Builder(this)
            .setTitle("المستودع (user/repo)")
            .setView(et)
            .setPositiveButton("حفظ") { _, _ -> store.updateRepo = et.text.toString().trim() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ---------------- التحديث من داخل التطبيق ----------------

    private fun checkUpdate(manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!manual && now - store.lastUpdateCheck < 15 * 60_000L) return
        store.lastUpdateCheck = now
        if (manual) toast("جاري التحقق...")
        Thread {
            val r = runCatching { Updater.check(this) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val info = r.getOrNull()
                if (info == null) {
                    if (manual) toast("تعذر التحقق: ${r.exceptionOrNull()?.message ?: "ما فيه إصدارات"}")
                    return@runOnUiThread
                }
                if (info.build <= Updater.currentBuild(this)) {
                    if (manual) toast("عندك آخر نسخة ✔ (${info.tag})")
                    return@runOnUiThread
                }
                AlertDialog.Builder(this)
                    .setTitle("⬆ فيه تحديث جديد (${info.tag})")
                    .setMessage("تبغى تحمّله وتثبّته الحين؟")
                    .setPositiveButton("تحديث") { _, _ -> doUpdate(info) }
                    .setNegativeButton("بعدين", null)
                    .show()
            }
        }.start()
    }

    private fun doUpdate(info: Updater.Info) {
        val dlg = AlertDialog.Builder(this)
            .setTitle("⬇ جاري تحميل التحديث")
            .setMessage("0%")
            .setCancelable(false)
            .show()
        Thread {
            val r = runCatching {
                Updater.download(this, info.url) { pct -> runOnUiThread { dlg.setMessage("$pct%") } }
            }
            runOnUiThread {
                dlg.dismiss()
                if (isFinishing) return@runOnUiThread
                r.onSuccess { f ->
                    if (!Updater.install(this, f)) toast("اسمح لـ OS Player بتثبيت التطبيقات، وبعدها ⚙ ← التحقق من التحديثات")
                }.onFailure { toast("فشل التحديث: ${it.message}") }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        if (!::adapter.isInitialized) return
        refreshState(true)
        // مزامنة: نرسل اللي عندنا ونجيب اللي شافه في الأجهزة الثانية
        Sync.flush(acc)
        Sync.pull(store, acc) { changed ->
            if (changed) runOnUiThread { if (!isFinishing) refreshState(false) }
        }
    }

    private fun refreshState(focus: Boolean) {
        val topKey = stack.lastOrNull()?.key ?: ""
        adapter.activeKey = if (topKey.startsWith("e_")) store.lastEp(topKey.removePrefix("e_")).ifEmpty { null } else store.lastKey
        if (topKey.startsWith("e_")) adapter.activeKey?.let { k -> lastClicked = k }
        if (tab == Kind.FAV && stack.size == 1) {
            stack[0].raw = store.favorites()
            refreshKeepScroll()
        } else if (tab == Kind.RECENT && stack.size == 1) {
            stack[0].raw = store.recents()
            refreshKeepScroll()
        } else adapter.notifyDataSetChanged()
        if (tv && focus) focusList()
    }

    private fun logout() {
        AlertDialog.Builder(this)
            .setMessage("تسجيل خروج من الاشتراك؟")
            .setPositiveButton("خروج") { _, _ ->
                store.account = null
                startActivity(Intent(this, LoginActivity::class.java))
                finish()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        exec.shutdownNow()
        bg.shutdownNow()
    }
}
