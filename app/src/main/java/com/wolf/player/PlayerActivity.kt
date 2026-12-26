package com.wolf.player

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.Rational
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

@UnstableApi
class PlayerActivity : AppCompatActivity() {

    private lateinit var store: Store
    private lateinit var acc: Account
    private lateinit var player: ExoPlayer
    private lateinit var pv: PlayerView
    private lateinit var touch: View
    private lateinit var controls: View
    private lateinit var indicator: TextView
    private lateinit var infoPanel: TextView
    private lateinit var badge: TextView
    private lateinit var loading: ProgressBar
    private lateinit var ptitle: TextView
    private lateinit var btnPlay: ImageButton
    private lateinit var btnRew: ImageButton
    private lateinit var btnFwd: ImageButton
    private lateinit var btnPrev: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var seek: SeekBar
    private lateinit var seekRow: View
    private lateinit var tPos: TextView
    private lateinit var tDur: TextView
    private lateinit var liveTag: TextView
    private lateinit var aspectTxt: TextView
    private lateinit var chPanel: View
    private lateinit var chSearch: EditText
    private lateinit var chList: RecyclerView
    private lateinit var chAdapter: ItemAdapter
    private lateinit var lockLayer: View
    private lateinit var lockIcon: TextView
    private lateinit var audio: AudioManager
    private var tv = false

    private val handler = Handler(Looper.getMainLooper())
    private var cur: Item? = null
    private var index = 0
    private var prevIndex = -1
    private var isLive = false
    private var currentUrl = ""
    private var triedOtherExt = false
    private var uaIdx = 0
    private var failCount = 0
    private val triedAlt = HashSet<String>()
    private var bufferingSince = 0L
    private var userSeeking = false
    private var speed = 1f
    private var locked = false
    private var lastNet: Network? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null

    // إحصائيات البث
    private var streamBitrate = 0L
    private var netBitrate = 0L
    private var droppedFrames = 0
    private var lastRendered = -1
    private var lastRenderedAt = 0L
    private var shownFps = 0f

    // الإيماءات
    private var mode = 0          // 0 لا شي، 1 تقديم، 2 صوت، 3 إضاءة، 4 تقليب قناة، -1 تجاهل
    private var startVol = 0
    private var startBright = 0.5f
    private var seekStart = 0L
    private var seekTarget = 0L
    private var zapDx = 0f

    // الصوتيات والمطابقة
    private val chanEnv = EnvCapture()
    private val commEnv = EnvCapture()
    private var cPlayer: ExoPlayer? = null
    private var commName: String? = null
    private var commUrl: String? = null
    private var autoSync = true
    private var syncBusy = false
    private var lockedCount = 0
    private var pendingLag: Long? = null
    private var syncOffsetMs = 0L      // موجب = المعلق مؤخر، سالب = الصورة مؤخرة
    private var markHear = 0L
    private var markSee = 0L
    private val syncExec = Executors.newSingleThreadExecutor()
    private lateinit var httpFactory: OkHttpDataSource.Factory
    private lateinit var syncRow: View
    private lateinit var syncTxt: TextView

    private val aspectModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_FILL,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    )
    private val aspectNames = arrayOf("ملائم", "ملء الشاشة", "تكبير")

    private val hideControls = Runnable { controls.visibility = View.GONE }
    private val hideIndicator = Runnable { indicator.visibility = View.GONE }
    private val hideLockIcon = Runnable { lockIcon.visibility = View.GONE }
    private val tick = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }
    private val statsTick = object : Runnable {
        override fun run() {
            updateStats()
            checkStall()
            handler.postDelayed(this, 1000)
        }
    }
    private val syncTick = object : Runnable {
        override fun run() {
            runSync()
            handler.postDelayed(this, 5000)
        }
    }
    private val retry = Runnable { if (currentUrl.isNotEmpty()) start(currentUrl, if (isLive) 0 else player.currentPosition) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        val a = store.account
        if (a == null || Session.playlist.isEmpty()) { finish(); return }
        acc = a
        tv = Device.isTv(this)
        applyOrientation()
        setContentView(R.layout.activity_player)
        goImmersive()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        pv = findViewById(R.id.pv)
        touch = findViewById(R.id.touch)
        controls = findViewById(R.id.controls)
        indicator = findViewById(R.id.indicator)
        infoPanel = findViewById(R.id.infoPanel)
        badge = findViewById(R.id.badge)
        loading = findViewById(R.id.loading)
        ptitle = findViewById(R.id.ptitle)
        btnPlay = findViewById(R.id.btnPlay)
        btnRew = findViewById(R.id.btnRew)
        btnFwd = findViewById(R.id.btnFwd)
        btnPrev = findViewById(R.id.btnPrev)
        btnNext = findViewById(R.id.btnNext)
        seek = findViewById(R.id.seek)
        seekRow = findViewById(R.id.seekRow)
        tPos = findViewById(R.id.tPos)
        tDur = findViewById(R.id.tDur)
        liveTag = findViewById(R.id.liveTag)
        aspectTxt = findViewById(R.id.aspectTxt)
        syncRow = findViewById(R.id.syncRow)
        syncTxt = findViewById(R.id.syncTxt)
        chPanel = findViewById(R.id.chPanel)
        chSearch = findViewById(R.id.chSearch)
        chList = findViewById(R.id.chList)
        lockLayer = findViewById(R.id.lockLayer)
        lockIcon = findViewById(R.id.lockIcon)

        if (!tv) applyBrightness(store.bright)
        seek.keyProgressIncrement = 10

        // المشغل: بدء سريع + يمر عبر نفس الاتصال (تجاوز الحجب)
        httpFactory = OkHttpDataSource.Factory(Net.callFactory).setUserAgent(UAS[0])
        player = ExoPlayer.Builder(this, TeeRenderersFactory(this, chanEnv))
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(httpFactory))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 50_000, 1_000, 2_000).build())
            .build()
        pv.player = player
        if (store.audioLang.isNotEmpty())
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(store.audioLang).build()
        setAspect(store.aspect, false)

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                loading.visibility = if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (state == Player.STATE_BUFFERING) {
                    if (bufferingSince == 0L) bufferingSince = SystemClock.elapsedRealtime()
                } else bufferingSince = 0L
                if (state == Player.STATE_READY) {
                    failCount = 0
                    if (isLive && triedOtherExt) {
                        val ext = currentUrl.substringAfterLast('.', "m3u8")
                        if (ext == "ts" || ext == "m3u8") store.liveExt = ext
                    }
                }
                if (state == Player.STATE_ENDED) {
                    if (cur?.kind == Kind.EPISODE && index + 1 < Session.playlist.size) playIndex(index + 1)
                    else if (isLive) handler.postDelayed(retry, 1500)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                btnPlay.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) { updateBadge() }

            override fun onTracksChanged(tracks: Tracks) { updateBadge() }

            override fun onPlayerError(error: PlaybackException) {
                val code = httpCode(error)
                // بعض السيرفرات ترفض هوية المتصفح — نجرب هوية مشغل ثانية (VLC / سمارترز / ExoPlayer)
                if (code in 400..499 && uaIdx + 1 < UAS.size) {
                    uaIdx++
                    httpFactory.setUserAgent(UAS[uaIdx])
                    start(currentUrl, if (isLive) 0 else player.currentPosition.coerceAtLeast(0))
                    return
                }
                // جرّب الصيغة الثانية (m3u8 / ts) مرة وحدة — مو لقوائم M3U العادية
                if (isLive && !triedOtherExt && !acc.isM3u) {
                    uaIdx = 0; httpFactory.setUserAgent(UAS[0])
                    triedOtherExt = true
                    val other = if (currentUrl.endsWith(".m3u8")) ".ts" else ".m3u8"
                    start(currentUrl.substringBeforeLast('.') + other, 0)
                    return
                }
                failCount++
                if (failCount >= 2 && tryAlternative()) return
                flash(errText(code, error) + "\nإعادة المحاولة...", 5000)
                handler.removeCallbacks(retry)
                handler.postDelayed(retry, if (code in 400..499) 10000 else 4000)
            }
        })

        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onBandwidthEstimate(
                eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int,
                totalBytesLoaded: Long, bitrateEstimate: Long
            ) { netBitrate = bitrateEstimate }

            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData
            ) {
                if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA) return
                val s = mediaLoadData.mediaStartTimeMs
                val e = mediaLoadData.mediaEndTimeMs
                if (s != C.TIME_UNSET && e != C.TIME_UNSET && e > s && loadEventInfo.bytesLoaded > 0) {
                    val br = loadEventInfo.bytesLoaded * 8 * 1000 / (e - s)
                    streamBitrate = if (streamBitrate == 0L) br else (streamBitrate * 2 + br) / 3
                }
            }

            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, count: Int, elapsedMs: Long) {
                droppedFrames += count
            }
        })

        // الأزرار
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        btnPlay.setOnClickListener { togglePlay(); showControls() }
        btnRew.setOnClickListener { seekBy(-10_000) }
        btnFwd.setOnClickListener { seekBy(10_000) }
        btnPrev.setOnClickListener { playIndex(index - 1) }
        btnNext.setOnClickListener { playIndex(index + 1) }
        val rotate = findViewById<ImageButton>(R.id.btnRotate)
        rotate.setOnClickListener {
            store.landscape = !store.landscape
            applyOrientation()
            flash(if (store.landscape) "أفقي" else "عمودي")
            showControls()
        }
        findViewById<ImageButton>(R.id.btnAspect).setOnClickListener {
            setAspect((store.aspect + 1) % aspectModes.size, true)
            showControls()
        }
        findViewById<TextView>(R.id.btnInfo).setOnClickListener {
            infoPanel.visibility = if (infoPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            updateStats()
            showControls()
        }
        findViewById<TextView>(R.id.btnMenu).setOnClickListener { showMenu() }
        findViewById<TextView>(R.id.btnComm).setOnClickListener { showCommMenu() }
        findViewById<TextView>(R.id.btnList).setOnClickListener { showChannelPanel() }
        findViewById<TextView>(R.id.btnLastCh).setOnClickListener {
            if (prevIndex >= 0) playIndex(prevIndex) else flash("ما فيه قناة سابقة")
        }
        val lockBtn = findViewById<TextView>(R.id.btnLock)
        lockBtn.setOnClickListener { setLocked(true) }
        val pipBtn = findViewById<TextView>(R.id.btnPip)
        pipBtn.setOnClickListener { enterPip() }
        if (tv) {
            rotate.visibility = View.GONE
            lockBtn.visibility = View.GONE
            pipBtn.visibility = View.GONE
        }
        findViewById<TextView>(R.id.btnHear).setOnClickListener { mark(true) }
        findViewById<TextView>(R.id.btnSee).setOnClickListener { mark(false) }
        findViewById<TextView>(R.id.btnAdjust).setOnClickListener { showAdjust() }
        findViewById<TextView>(R.id.btnResync).setOnClickListener {
            autoSync = true
            resetSync()
            flash("🔄 المطابقة التلقائية شغالة...", 1800)
            showControls()
        }

        lockLayer.setOnClickListener {
            lockIcon.visibility = View.VISIBLE
            handler.removeCallbacks(hideLockIcon)
            handler.postDelayed(hideLockIcon, 2000)
        }
        lockLayer.setOnLongClickListener { setLocked(false); true }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val d = player.duration
                if (d <= 0) return
                tPos.text = fmt(d * p / 1000)
                if (!userSeeking) {      // ريموت
                    player.seekTo(d * p / 1000)
                    showControls()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar) {
                userSeeking = true
                handler.removeCallbacks(hideControls)
            }
            override fun onStopTrackingTouch(sb: SeekBar) {
                userSeeking = false
                val d = player.duration
                if (d > 0) player.seekTo(d * sb.progress / 1000)
                showControls()
            }
        })

        addOnPictureInPictureModeChangedListener { info ->
            if (info.isInPictureInPictureMode) {
                controls.visibility = View.GONE
                indicator.visibility = View.GONE
                infoPanel.visibility = View.GONE
                hideChannelPanel()
            }
        }

        setupChannelPanel()
        setupGestures()
        registerNetwork()

        // احفظ القائمة عشان «تشغيل آخر قناة»
        val pl = Session.playlist
        if (pl.isNotEmpty() && pl[0].kind == Kind.LIVE) {
            Thread { ListCache.put(this, ListCache.key(acc, "last_playlist"), pl) }.start()
        }

        playIndex(Session.index)
        showControls()
    }

    // ---------------- التشغيل ----------------

    private fun playIndex(i: Int) {
        val list = Session.playlist
        if (i !in list.indices) {
            flash(if (i < 0) "هذي أول قناة" else "هذي آخر قناة"); return
        }
        saveProgress()
        if (i != index) prevIndex = index
        index = i
        triedAlt.clear()
        playItem(list[i])
    }

    private fun playItem(it: Item) {
        cur = it
        isLive = it.kind == Kind.LIVE
        triedOtherExt = false
        failCount = 0
        uaIdx = 0
        if (::httpFactory.isInitialized) httpFactory.setUserAgent(UAS[0])
        streamBitrate = 0; netBitrate = 0; droppedFrames = 0; lastRendered = -1; shownFps = 0f
        ptitle.text = it.name + (it.sub?.let { s -> "  ·  $s" } ?: "")
        badge.text = ""

        btnRew.visibility = if (isLive) View.GONE else View.VISIBLE
        btnFwd.visibility = if (isLive) View.GONE else View.VISIBLE
        val multi = Session.playlist.size > 1 && it.kind != Kind.MOVIE
        btnPrev.visibility = if (multi) View.VISIBLE else View.GONE
        btnNext.visibility = if (multi) View.VISIBLE else View.GONE
        seekRow.visibility = if (isLive) View.INVISIBLE else View.VISIBLE
        liveTag.visibility = if (isLive) View.VISIBLE else View.GONE

        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()

        // الأخيرة: للحلقات نحفظ المسلسل نفسه عشان ترجع لكل الحلقات
        val ser = Session.series
        if (it.kind == Kind.EPISODE && ser != null) {
            store.addRecent(ser); Sync.recent(ser)
        } else {
            store.addRecent(it)
            if (it.kind == Kind.MOVIE) Sync.recent(it)
        }
        if (isLive) store.lastKey = it.key()
        if (it.kind == Kind.EPISODE) Session.seriesId?.let { sid -> store.setLastEp(sid, it.key()); Sync.lastEp(sid, it.key()) }
        if (::chAdapter.isInitialized) { chAdapter.activeKey = it.key(); chAdapter.notifyDataSetChanged() }

        val resume = if (isLive) 0L else store.getPos(it.key())
        start(Xtream.streamUrl(acc, it, store.liveExt), resume)
        if (resume > 0) flash("استكمال من ${fmt(resume)}")
        if (commUrl != null) onChannelChangedWithComm()
    }

    private fun start(url: String, pos: Long) {
        handler.removeCallbacks(retry)
        currentUrl = url
        bufferingSince = 0L
        val b = MediaItem.Builder().setUri(url)
        if (url.endsWith(".m3u8")) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        player.setMediaItem(b.build(), pos)
        player.prepare()
        player.playWhenReady = true
        player.setPlaybackSpeed(if (isLive) 1f else speed)
    }

    /** إذا القناة علّقت أكثر من 8 ثواني يعيد الاتصال */
    private fun checkStall() {
        if (!isLive || bufferingSince == 0L || !player.playWhenReady) return
        if (SystemClock.elapsedRealtime() - bufferingSince < 8000) return
        bufferingSince = 0L
        failCount++
        if (failCount >= 2 && tryAlternative()) return
        flash("🔄 البث علّق — إعادة الاتصال...", 2000)
        start(currentUrl, 0)
    }

    /** يدور نسخة ثانية من نفس القناة (HD / FHD / 4K) ويحوّل لها */
    private fun tryAlternative(): Boolean {
        val c = cur ?: return false
        if (c.kind != Kind.LIVE) return false
        val g = Names.groupKey(c.name)
        if (g.length < 3) return false
        val pool = Session.playlist + (ListCache.get(this, ListCache.key(acc, "s_${Kind.LIVE}_")) ?: emptyList())
        triedAlt.add(c.id)
        val alt = pool.firstOrNull {
            it.kind == Kind.LIVE && !triedAlt.contains(it.id) && Names.groupKey(it.name) == g
        } ?: return false
        triedAlt.add(alt.id)
        flash("🔁 القناة علّقت — تحويل لنسخة بديلة\n${alt.name} ${alt.sub ?: ""}", 3000)
        playItem(alt)
        return true
    }

    private fun registerNetwork() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread {
                    val prev = lastNet
                    lastNet = network
                    if (prev == null || prev == network || isFinishing || currentUrl.isEmpty()) return@runOnUiThread
                    flash("🌐 تغيّرت الشبكة — إعادة الاتصال", 2000)
                    start(currentUrl, if (isLive) 0 else player.currentPosition)
                    commUrl?.let { u -> playCommUrl(u) }
                }
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            netCb = cb
        } catch (e: Exception) { }
    }

    private fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
            cPlayer?.pause()
        } else {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
            if (commUrl != null) cPlayer?.play()
        }
    }

    private fun seekBy(ms: Long) {
        if (isLive) return
        val d = player.duration
        var t = player.currentPosition + ms
        if (d > 0) t = t.coerceAtMost(d - 1000)
        t = t.coerceAtLeast(0)
        player.seekTo(t)
        flash((if (ms > 0) "⏩ +" else "⏪ -") + "${abs(ms) / 1000} ث\n${fmt(t)}" + if (d > 0) " / ${fmt(d)}" else "")
    }

    private fun saveProgress() {
        val c = cur ?: return
        if (c.kind == Kind.LIVE || !::player.isInitialized) return
        val d = player.duration
        val p = player.currentPosition
        if (d == C.TIME_UNSET || d <= 0) return
        if (p < 5_000) return
        store.setPos(c.key(), if (p > 15_000 && p < d - 60_000) p else 0)
        if (p >= d - 60_000) store.setDone(c.key())
        Sync.pos(c.key(), p, d, p >= d - 60_000)
    }

    private fun updateProgress() {
        if (isLive || userSeeking || controls.visibility != View.VISIBLE) return
        val d = player.duration
        val p = player.currentPosition
        if (d > 0) {
            if (!seek.isFocused) seek.progress = (p * 1000 / d).toInt()
            seek.secondaryProgress = (player.bufferedPosition * 1000 / d).toInt()
            tDur.text = fmt(d)
        }
        if (!seek.isFocused) tPos.text = fmt(p)
    }

    // ---------------- قائمة القنوات فوق البث ----------------

    private fun setupChannelPanel() {
        chAdapter = ItemAdapter(store, tv, { item ->
            val i = Session.playlist.indexOfFirst { it.key() == item.key() }
            if (i >= 0) playIndex(i)
            hideChannelPanel()
        })
        chList.layoutManager = LinearLayoutManager(this)
        chList.adapter = chAdapter
        chAdapter.items = Session.playlist
        chSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim() ?: ""
                chAdapter.items = if (q.isEmpty()) Session.playlist
                else Session.playlist.filter { it.name.contains(q, ignoreCase = true) }
            }
        })
    }

    private fun showChannelPanel() {
        if (Session.playlist.size < 2) { flash("ما فيه قنوات ثانية في هالقسم"); return }
        controls.visibility = View.GONE
        chPanel.visibility = View.VISIBLE
        chAdapter.activeKey = cur?.key()
        val pos = chAdapter.items.indexOfFirst { it.key() == cur?.key() }
        if (pos >= 0) {
            (chList.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(pos, 100)
            chList.post { chList.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus() }
        }
    }

    private fun hideChannelPanel() {
        chPanel.visibility = View.GONE
    }

    // ---------------- قفل اللمس / صورة داخل صورة ----------------

    private fun setLocked(on: Boolean) {
        locked = on
        lockLayer.visibility = if (on) View.VISIBLE else View.GONE
        if (on) {
            controls.visibility = View.GONE
            hideChannelPanel()
            lockIcon.visibility = View.VISIBLE
            handler.removeCallbacks(hideLockIcon)
            handler.postDelayed(hideLockIcon, 2000)
        } else {
            lockIcon.visibility = View.GONE
            flash("🔓 تم فتح القفل")
            showControls()
        }
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) { flash("جهازك ما يدعم صورة داخل صورة"); return }
        val vs = player.videoSize
        var r = Rational(16, 9)
        if (vs.width > 0 && vs.height > 0) {
            val f = vs.width.toFloat() / vs.height
            if (f in 0.42f..2.38f) r = Rational(vs.width, vs.height)
        }
        try {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(r).build())
        } catch (e: Exception) {
            flash("تعذر تفعيل صورة داخل صورة")
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!tv && ::player.isInitialized && player.isPlaying && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) enterPip()
    }

    // ---------------- الريموت ----------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN || !::player.isInitialized) return super.dispatchKeyEvent(event)
        val k = event.keyCode
        // القفل للّمس فقط — بالريموت OK أو رجوع يفك القفل بدل ما تعلق
        if (locked) {
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER ||
                k == KeyEvent.KEYCODE_NUMPAD_ENTER || k == KeyEvent.KEYCODE_BACK) setLocked(false)
            return true
        }

        if (chPanel.visibility == View.VISIBLE) {
            if (k == KeyEvent.KEYCODE_BACK) { hideChannelPanel(); return true }
            return super.dispatchKeyEvent(event)
        }

        when (k) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePlay(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (!player.isPlaying) togglePlay(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (player.isPlaying) togglePlay(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(30_000); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-30_000); return true }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> { playIndex(index + 1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { playIndex(index - 1); return true }
            KeyEvent.KEYCODE_LAST_CHANNEL -> { if (prevIndex >= 0) playIndex(prevIndex); return true }
            KeyEvent.KEYCODE_MENU -> { showMenu(); return true }
            KeyEvent.KEYCODE_INFO -> {
                infoPanel.visibility = if (infoPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                updateStats(); return true
            }
            KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> { showCommMenu(); return true }
            KeyEvent.KEYCODE_CAPTIONS -> { pickTrack(C.TRACK_TYPE_TEXT); return true }
        }

        if (controls.visibility != View.VISIBLE) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (isLive) { showControls(); return true }
                    // يمين / يسار = تقديم وترجيع، ومع الضغط المستمر يسرّع
                    val step = when {
                        event.repeatCount > 12 -> 60_000L
                        event.repeatCount > 4 -> 30_000L
                        else -> 10_000L
                    }
                    seekBy(if (k == KeyEvent.KEYCODE_DPAD_RIGHT) step else -step)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (isLive) playIndex(index - 1) else showControls()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (isLive) playIndex(index + 1) else showControls()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    // OK = يطلع أزرار التحكم والتفاصيل. ضغطة مطوّلة = قائمة القنوات
                    if (event.repeatCount > 0) { if (isLive) showChannelPanel(); return true }
                    if (isLive) showControls() else { togglePlay(); showControls() }
                    return true
                }
            }
        } else {
            if (k == KeyEvent.KEYCODE_BACK) {
                handler.removeCallbacks(hideControls)
                controls.visibility = View.GONE
                return true
            }
            handler.removeCallbacks(hideControls)
            handler.postDelayed(hideControls, 6000)
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------- الصوتيات والمطابقة التلقائية ----------------

    private fun pairKey(): String = "${cur?.key()}|$commUrl"

    private fun showCommMenu() {
        val list = store.comms()
        val labels = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        labels.add("🔈 صوت القناة الأصلي" + if (commUrl == null) " ✓" else "")
        acts.add { stopCommentary() }
        for (pr in list) {
            labels.add("🎙 " + pr.first + if (pr.second == commUrl) " ✓" else "")
            acts.add { startCommentary(pr.first, pr.second) }
        }
        labels.add("➕ إضافة رابط صوت")
        acts.add { addCommDialog() }
        labels.add("📥 إضافة قائمة M3U")
        acts.add { importM3uDialog() }
        val lists = store.commLists()
        if (lists.isNotEmpty()) {
            labels.add("🔄 تحديث كل القوائم (${lists.size})")
            acts.add { refreshLists(lists) }
            labels.add("🗂 حذف قائمة M3U")
            acts.add { deleteListDialog() }
        }
        if (list.isNotEmpty()) {
            labels.add("🗑 حذف صوتية")
            acts.add { deleteCommDialog() }
        }
        AlertDialog.Builder(this)
            .setTitle("🎙 الصوتيات")
            .setItems(labels.toTypedArray()) { _, w -> acts[w]() }
            .show()
    }

    private fun startCommentary(name: String, url: String) {
        val p = cPlayer ?: ExoPlayer.Builder(this, TeeRenderersFactory(this, commEnv))
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(httpFactory))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 120_000, 1_500, 3_000).build())
            .build().also { np ->
                np.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        flash("تعذر تشغيل الصوتية — إعادة المحاولة...", 2000)
                        handler.postDelayed({ commUrl?.let { u -> playCommUrl(u) } }, 3000)
                    }
                })
                cPlayer = np
            }
        commName = name
        commUrl = url
        p.volume = 1f
        playCommUrl(url)
        player.volume = 0f
        syncRow.visibility = View.VISIBLE
        onChannelChangedWithComm()
        flash("🎙 $name\nالمطابقة التلقائية شغالة...", 2500)
        showControls()
    }

    /** بعد تغيير القناة أو الصوتية: يرجع للفرق المحفوظ أو يبدأ مطابقة جديدة */
    private fun onChannelChangedWithComm() {
        syncOffsetMs = 0L
        autoSync = true
        resetSync()
        val saved = store.getOffset(pairKey())
        if (saved != 0L) {
            handler.postDelayed({
                if (commUrl == null) return@postDelayed
                if (saved > 0) delayComm(saved, false) else delayVideo(-saved, false)
                flash("↩ تم تطبيق الفرق المحفوظ ${secText(abs(saved))} ث", 2000)
            }, 2500)
        }
    }

    private fun playCommUrl(url: String) {
        val p = cPlayer ?: return
        val b = MediaItem.Builder().setUri(url)
        if (url.contains(".m3u8")) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        p.setMediaItem(b.build())
        p.prepare()
        p.playWhenReady = player.playWhenReady
    }

    private fun stopCommentary() {
        cPlayer?.stop()
        commUrl = null
        commName = null
        player.volume = 1f
        syncRow.visibility = View.GONE
        flash("🔈 صوت القناة الأصلي")
    }

    private fun secText(ms: Long) = String.format(Locale.US, "%.1f", ms / 1000f)

    private fun offsetText(): String = when {
        syncOffsetMs > 0 -> "🎙 المعلق مؤخر ${secText(syncOffsetMs)}ث"
        syncOffsetMs < 0 -> "📺 الصورة مؤخرة ${secText(-syncOffsetMs)}ث"
        else -> "الفرق 0"
    }

    private fun resetSync() {
        chanEnv.clear()
        commEnv.clear()
        lockedCount = 0
        pendingLag = null
        syncTxt.text = "🎙 ${commName ?: ""} · يجمع الصوت (٣٠-٦٠ ث)..."
    }

    private fun runSync() {
        if (commUrl == null || !autoSync || syncBusy) return
        if (!player.isPlaying || cPlayer?.isPlaying != true) return
        syncBusy = true
        syncExec.execute {
            val r = try { SyncEstimator.estimate(chanEnv, commEnv) } catch (e: Exception) { null }
            runOnUiThread {
                syncBusy = false
                if (!isFinishing && commUrl != null && autoSync) applySync(r)
            }
        }
    }

    private fun applySync(r: SyncEstimator.Result?) {
        val nm = commName ?: ""
        if (r == null) {
            if (lockedCount == 0) syncTxt.text = "🎙 $nm · يحلل الصوت... · ${offsetText()}"
            return
        }
        val strong = r.conf >= 0.35f && r.margin >= 0.12f
        if (r.conf < 0.2f || r.margin < 0.05f) {
            if (lockedCount == 0) syncTxt.text = "🎙 $nm · يحتاج صوت جمهور أوضح (أو 👂👁) · ${offsetText()}"
            pendingLag = null
            return
        }
        if (abs(r.lagMs) < 400) {
            lockedCount++
            pendingLag = null
            syncTxt.text = "🎙 $nm · متطابق ✓ · ${offsetText()}"
            if (lockedCount == 1) {
                flash("✓ تمت المطابقة", 1800)
                store.setOffset(pairKey(), syncOffsetMs)
            }
            return
        }
        // لازم قراءتين متقاربتين (أو قراءة قوية جداً) قبل ما نغيّر شي
        val prev = pendingLag
        if (!strong && (prev == null || abs(prev - r.lagMs) > 500)) {
            pendingLag = r.lagMs
            syncTxt.text = "🎙 $nm · يتأكد من الفرق ${secText(abs(r.lagMs))}ث..."
            return
        }
        pendingLag = null
        if (r.lagMs > 0) delayComm(r.lagMs, true) else delayVideo(-r.lagMs, true)
        lockedCount = 0
    }

    private fun delayPlayer(p: ExoPlayer?, ms: Long) {
        val pl = p ?: return
        if (ms <= 0) return
        pl.pause()
        handler.postDelayed({ if (!isFinishing) pl.play() }, ms)
    }

    private fun delayComm(ms: Long, announce: Boolean) {
        delayPlayer(cPlayer, ms)
        syncOffsetMs += ms
        afterShift(announce, "🎙 تأخير المعلق ${secText(ms)} ث")
    }

    private fun delayVideo(ms: Long, announce: Boolean) {
        delayPlayer(player, ms)
        syncOffsetMs -= ms
        afterShift(announce, "📺 تأخير الصورة ${secText(ms)} ث")
    }

    private fun afterShift(announce: Boolean, msg: String) {
        chanEnv.clear()
        commEnv.clear()
        pendingLag = null
        store.setOffset(pairKey(), syncOffsetMs)
        syncTxt.text = "🎙 ${commName ?: ""} · ${offsetText()}" + if (autoSync) " — يتحقق..." else ""
        if (announce) flash(msg, 2000)
    }

    /** «علّم الحدث»: اضغط 👂 لما تسمع اللقطة و 👁 لما تشوفها */
    private fun mark(hear: Boolean) {
        if (commUrl == null) return
        val now = SystemClock.elapsedRealtime()
        if (hear) markHear = now else markSee = now
        val other = if (hear) markSee else markHear
        if (other > 0 && now - other in 200L..90_000L) {
            val delta = now - other
            markHear = 0L
            markSee = 0L
            autoSync = false
            if (hear) delayVideo(delta, false)   // شفتها قبل ما تسمعها = الصورة سابقة
            else delayComm(delta, false)         // سمعتها قبل ما تشوفها = المعلق سابق
            flash("✓ تم الضبط بفرق ${secText(delta)} ث", 2500)
        } else {
            flash(if (hear) "👂 تمام — اضغط 👁 لما تشوف نفس اللقطة" else "👁 تمام — اضغط 👂 لما تسمع نفس اللقطة", 3500)
        }
        showControls()
    }

    private fun showAdjust() {
        if (commUrl == null) return
        val items = arrayOf(
            "🎙 أخّر المعلق ½ ث", "🎙 أخّر المعلق 1 ث", "🎙 أخّر المعلق 2 ث", "🎙 أخّر المعلق 5 ث",
            "📺 أخّر الصورة ½ ث", "📺 أخّر الصورة 1 ث", "📺 أخّر الصورة 2 ث", "📺 أخّر الصورة 5 ث",
            "↺ تصفير (رجوع للبث المباشر)"
        )
        val ms = longArrayOf(500, 1000, 2000, 5000)
        AlertDialog.Builder(this)
            .setTitle("⏱ ضبط المزامنة · ${offsetText()}")
            .setItems(items) { _, w ->
                autoSync = false
                when {
                    w < 4 -> delayComm(ms[w], true)
                    w < 8 -> delayVideo(ms[w - 4], true)
                    else -> {
                        player.seekToDefaultPosition()
                        commUrl?.let { u -> playCommUrl(u) }
                        syncOffsetMs = 0L
                        store.setOffset(pairKey(), 0L)
                        autoSync = true
                        resetSync()
                        flash("↺ تم التصفير — المطابقة التلقائية شغالة", 2000)
                    }
                }
            }
            .show()
    }

    private fun input(hintText: String, value: String = ""): EditText = EditText(this).apply {
        hint = hintText
        setText(value)
        isSingleLine = true
    }

    private fun box(vararg views: View): LinearLayout {
        val pad = (18 * resources.displayMetrics.density).toInt()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            for (v in views) addView(v)
        }
    }

    private fun addCommDialog() {
        val name = input("اسم المعلق")
        val url = input("رابط الصوت (http...)")
        AlertDialog.Builder(this)
            .setTitle("➕ إضافة صوتية")
            .setView(box(name, url))
            .setPositiveButton("حفظ") { _, _ ->
                val u = url.text.toString().trim()
                if (!u.startsWith("http")) {
                    Toast.makeText(this, "الرابط لازم يبدأ بـ http", Toast.LENGTH_LONG).show()
                } else {
                    val n = name.text.toString().trim().ifBlank { "صوت ${store.comms().size + 1}" }
                    store.setComms(store.comms().filterNot { it.second == u } + (n to u))
                    startCommentary(n, u)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun mergeComms(found: List<Pair<String, String>>): Int {
        val old = store.comms()
        val urls = old.map { it.second }.toHashSet()
        val added = found.filterNot { urls.contains(it.second) }
        store.setComms(old + added)
        return added.size
    }

    private fun importM3uDialog() {
        val url = input("رابط قائمة M3U")
        AlertDialog.Builder(this)
            .setTitle("📥 إضافة قائمة صوتيات")
            .setView(box(url))
            .setPositiveButton("إضافة") { _, _ ->
                val u = url.text.toString().trim()
                if (!u.startsWith("http")) {
                    Toast.makeText(this, "الرابط لازم يبدأ بـ http", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                flash("جاري تحميل القائمة...", 1500)
                Thread {
                    val r = runCatching { parseM3u(Xtream.http(u)) }
                    runOnUiThread {
                        if (isFinishing) return@runOnUiThread
                        r.onSuccess { found ->
                            if (found.isEmpty()) {
                                Toast.makeText(this, "القائمة فاضية أو الصيغة غلط", Toast.LENGTH_LONG).show()
                            } else {
                                val lists = store.commLists().toMutableList()
                                if (!lists.contains(u)) lists.add(u)
                                store.setCommLists(lists)
                                val n = mergeComms(found)
                                Toast.makeText(this, "✔ تمت إضافة $n صوتية", Toast.LENGTH_LONG).show()
                                showCommMenu()
                            }
                        }.onFailure {
                            Toast.makeText(this, "فشل التحميل: ${it.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun refreshLists(lists: List<String>) {
        flash("🔄 جاري تحديث القوائم...", 1500)
        Thread {
            var added = 0
            var failed = 0
            for (u in lists) {
                val found = runCatching { parseM3u(Xtream.http(u)) }.getOrNull()
                if (found == null) { failed++; continue }
                runOnUiThread { added += mergeComms(found) }
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                Toast.makeText(this, "✔ تم التحديث" + (if (failed > 0) " — فشلت $failed قائمة" else ""), Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun deleteListDialog() {
        val lists = store.commLists()
        AlertDialog.Builder(this)
            .setTitle("🗂 اختر قائمة للحذف")
            .setItems(lists.toTypedArray()) { _, w ->
                store.setCommLists(lists.filterIndexed { i, _ -> i != w })
                flash("تم حذف القائمة (الصوتيات اللي فيها باقية — تقدر تحذفها من 🗑)")
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun deleteCommDialog() {
        val list = store.comms()
        AlertDialog.Builder(this)
            .setTitle("🗑 اختر للحذف")
            .setItems(list.map { it.first }.toTypedArray()) { _, w ->
                val removed = list[w]
                store.setComms(list.filterIndexed { i, _ -> i != w })
                if (removed.second == commUrl) stopCommentary()
                flash("تم حذف ${removed.first}")
            }
            .setNeutralButton("حذف الكل") { _, _ ->
                store.setComms(emptyList())
                if (commUrl != null) stopCommentary()
                flash("تم حذف كل الصوتيات")
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ---------------- معلومات البث ----------------

    private fun qualityName(h: Int): String = when {
        h >= 2000 -> "4K"
        h >= 1400 -> "2K"
        h >= 1000 -> "FHD"
        h >= 700 -> "HD"
        h > 0 -> "SD"
        else -> ""
    }

    private fun mbps(bps: Long): String =
        if (bps <= 0) "—" else if (bps >= 1_000_000) String.format(Locale.US, "%.1f Mbps", bps / 1e6) else "${bps / 1000} Kbps"

    private fun codecName(mime: String?): String = when (mime) {
        MimeTypes.VIDEO_H264 -> "H.264"
        MimeTypes.VIDEO_H265 -> "H.265 HEVC"
        MimeTypes.VIDEO_AV1 -> "AV1"
        MimeTypes.VIDEO_VP9 -> "VP9"
        MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
        MimeTypes.VIDEO_MP4V -> "MPEG-4"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_AC3 -> "AC3"
        MimeTypes.AUDIO_E_AC3 -> "E-AC3"
        MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.AUDIO_MPEG_L2 -> "MP2"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_DTS -> "DTS"
        else -> mime?.substringAfter("/")?.uppercase(Locale.US) ?: "—"
    }

    private fun fps(f: Format?): Float {
        val r = f?.frameRate ?: -1f
        return if (r > 0f) r else shownFps
    }

    private fun updateBadge() {
        val v = player.videoFormat
        val h = player.videoSize.height.takeIf { it > 0 } ?: v?.height ?: 0
        if (h <= 0) { badge.text = ""; return }
        val q = qualityName(h)
        val f = fps(v)
        badge.text = "$q · ${h}p" + (if (f > 0) " · ${f.roundToInt()}fps" else "")
    }

    private fun updateStats() {
        val c = player.videoDecoderCounters
        val now = System.currentTimeMillis()
        if (c != null) {
            c.ensureUpdated()
            val r = c.renderedOutputBufferCount
            if (lastRendered >= 0 && now > lastRenderedAt) {
                shownFps = (r - lastRendered) * 1000f / (now - lastRenderedAt)
            }
            lastRendered = r
            lastRenderedAt = now
        }
        if (badge.text.isNullOrEmpty()) updateBadge()
        if (infoPanel.visibility != View.VISIBLE) return

        val v = player.videoFormat
        val a = player.audioFormat
        val w = player.videoSize.width.takeIf { it > 0 } ?: v?.width ?: 0
        val h = player.videoSize.height.takeIf { it > 0 } ?: v?.height ?: 0
        val declared = listOf(v?.averageBitrate ?: -1, v?.bitrate ?: -1, v?.peakBitrate ?: -1).firstOrNull { it > 0 }?.toLong() ?: 0L
        val bitrate = if (streamBitrate > 0) streamBitrate else declared
        val declaredFps = v?.frameRate?.takeIf { it > 0 }
        val buffer = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0) / 1000

        val sb = StringBuilder()
        sb.append("📺 الجودة: ").append(if (h > 0) "${qualityName(h)}  (${w}×${h})" else "—").append('\n')
        sb.append("🎞 الإطارات: ")
            .append(declaredFps?.let { String.format(Locale.US, "%.2f fps", it) } ?: "—")
            .append(if (shownFps > 0) String.format(Locale.US, "  (المعروض %.1f)", shownFps) else "").append('\n')
        sb.append("📶 معدل البث: ").append(mbps(bitrate)).append('\n')
        sb.append("⬇ سرعة النت: ").append(mbps(netBitrate)).append('\n')
        sb.append("🎬 ترميز الفيديو: ").append(codecName(v?.sampleMimeType)).append('\n')
        sb.append("🔊 الصوت: ").append(codecName(a?.sampleMimeType))
        if (a != null) {
            if (a.channelCount > 0) sb.append(" · ").append(channels(a.channelCount))
            if (a.sampleRate > 0) sb.append(" · ").append(a.sampleRate / 1000).append("kHz")
            langOf(a)?.let { sb.append(" · ").append(it) }
        }
        sb.append('\n')
        val tracks = player.currentTracks.groups
        val nAudio = tracks.count { it.type == C.TRACK_TYPE_AUDIO }
        val nText = tracks.count { it.type == C.TRACK_TYPE_TEXT }
        sb.append("🎧 صوتيات: ").append(nAudio).append("   💬 ترجمات: ").append(nText).append('\n')
        sb.append("🔗 الصيغة: ").append(currentUrl.substringAfterLast('.', "—")).append('\n')
        sb.append("⏳ المخزن: ").append(buffer).append(" ث")
        if (droppedFrames > 0) sb.append("   ⚠ ساقطة: ").append(droppedFrames)
        infoPanel.text = sb.toString()
    }

    private fun channels(n: Int) = when (n) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "${n}ch" }

    private fun langOf(f: Format): String? {
        val l = f.language?.takeIf { it.isNotBlank() && it != "und" }
        val name = l?.let { code -> runCatching { Locale(code).getDisplayLanguage(Locale("ar")) }.getOrNull()?.ifBlank { code } }
        return listOfNotNull(f.label?.takeIf { it.isNotBlank() }, name).distinct().joinToString(" - ").ifBlank { null }
    }

    // ---------------- قائمة الإعدادات ----------------

    private fun showMenu() {
        val auto = store.bright < 0
        val items = arrayOf(
            "🎧 تغيير الصوت (اللغة/المسار)",
            "💬 الترجمة",
            "📶 الجودة",
            "⏱ سرعة التشغيل (${speed}x)",
            if (auto) "☀ الإضاءة: تلقائية ✓" else "☀ الإضاءة: يدوية — اضغط للتلقائي",
            "ⓘ معلومات البث",
            "☰ قائمة القنوات"
        )
        AlertDialog.Builder(this)
            .setTitle("إعدادات المشغل")
            .setItems(items) { _, w ->
                when (w) {
                    0 -> pickTrack(C.TRACK_TYPE_AUDIO)
                    1 -> pickTrack(C.TRACK_TYPE_TEXT)
                    2 -> pickTrack(C.TRACK_TYPE_VIDEO)
                    3 -> pickSpeed()
                    4 -> {
                        if (auto) {
                            val b = currentBrightness()
                            store.bright = b; applyBrightness(b); flash("☀ إضاءة يدوية")
                        } else {
                            store.bright = -1f; applyBrightness(-1f); flash("☀ إضاءة تلقائية")
                        }
                    }
                    5 -> { infoPanel.visibility = View.VISIBLE; updateStats() }
                    6 -> showChannelPanel()
                }
            }
            .show()
    }

    private fun pickTrack(type: Int) {
        val groups = player.currentTracks.groups.filter { it.type == type }
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        val params = player.trackSelectionParameters

        if (type == C.TRACK_TYPE_TEXT) {
            val off = params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) || groups.none { it.isSelected }
            labels.add("إيقاف الترجمة" + if (off) " ✓" else "")
            actions.add {
                player.trackSelectionParameters = params.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            }
        }
        if (type == C.TRACK_TYPE_VIDEO) {
            val autoSel = params.overrides.values.none { it.type == C.TRACK_TYPE_VIDEO }
            labels.add("تلقائي" + if (autoSel) " ✓" else "")
            actions.add {
                player.trackSelectionParameters = params.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
            }
        }
        for (g in groups) {
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                var label = when (type) {
                    C.TRACK_TYPE_VIDEO -> {
                        val h = f.height
                        (if (h > 0) "${qualityName(h)} ${h}p" else "مسار") +
                            (if (f.bitrate > 0) " · ${mbps(f.bitrate.toLong())}" else "") +
                            (if (f.frameRate > 0) " · ${f.frameRate.roundToInt()}fps" else "")
                    }
                    C.TRACK_TYPE_AUDIO -> (langOf(f) ?: "صوت ${labels.size + 1}") +
                        " · " + codecName(f.sampleMimeType) +
                        (if (f.channelCount > 0) " " + channels(f.channelCount) else "")
                    else -> langOf(f) ?: "ترجمة ${labels.size}"
                }
                if (!g.isTrackSupported(i)) label += " (غير مدعوم بالجهاز)"
                if (g.isTrackSelected(i)) label += " ✓"
                labels.add(label)
                val grp = g.mediaTrackGroup
                val supported = g.isTrackSupported(i)
                val lang = f.language
                val shown = label.removeSuffix(" ✓")
                actions.add {
                    if (type == C.TRACK_TYPE_AUDIO && !supported) {
                        flash("هذا الصوت بصيغة ما يدعمها الجهاز", 2500)
                        return@add
                    }
                    val b = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(type, false)
                        .setOverrideForType(TrackSelectionOverride(grp, i))
                    // تذكّر لغة الصوت عشان تنطبق على باقي القنوات
                    if (type == C.TRACK_TYPE_AUDIO && !lang.isNullOrBlank() && lang != "und") {
                        store.audioLang = lang
                        b.setPreferredAudioLanguage(lang)
                    }
                    player.trackSelectionParameters = b.build()
                    if (type == C.TRACK_TYPE_AUDIO) flash("🎧 $shown", 1800)
                }
            }
        }
        val title = when (type) { C.TRACK_TYPE_AUDIO -> "الصوتيات"; C.TRACK_TYPE_TEXT -> "الترجمة"; else -> "الجودة" }
        // في البث المباشر: صيغة HLS (m3u8) أحياناً تخفي الصوتيات الإضافية — نعطي خيار التبديل لـ TS
        if (type == C.TRACK_TYPE_AUDIO && isLive && !acc.isM3u) {
            val curExt = currentUrl.substringAfterLast('.', "")
            val other = if (curExt == "ts") "m3u8" else "ts"
            labels.add("🔄 صيغة البث: $curExt — اضغط للتبديل إلى $other")
            actions.add {
                store.liveExt = other
                triedOtherExt = true
                flash("جاري التبديل إلى $other...", 1500)
                start(currentUrl.substringBeforeLast('.') + "." + other, 0)
            }
        }
        if (groups.sumOf { it.length } == 0 && !(type == C.TRACK_TYPE_AUDIO && labels.isNotEmpty())) {
            flash(when (type) {
                C.TRACK_TYPE_AUDIO -> "ما فيه صوتيات إضافية"
                C.TRACK_TYPE_TEXT -> "ما فيه ترجمة مضافة لهذا المحتوى"
                else -> "ما فيه جودات ثانية"
            }, 2000)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels.toTypedArray()) { _, w -> actions[w]() }
            .show()
    }

    private fun pickSpeed() {
        if (isLive) { flash("السرعة للأفلام والمسلسلات فقط"); return }
        val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val labels = speeds.map { "${it}x" + if (it == speed) " ✓" else "" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("سرعة التشغيل")
            .setItems(labels) { _, w ->
                speed = speeds[w]
                player.setPlaybackSpeed(speed)
                flash("⏱ ${speed}x")
            }
            .show()
    }

    // ---------------- الإيماءات ----------------

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                mode = 0
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (chPanel.visibility == View.VISIBLE) { hideChannelPanel(); return true }
                if (controls.visibility == View.VISIBLE) {
                    handler.removeCallbacks(hideControls); controls.visibility = View.GONE
                } else showControls()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isLive) {
                    togglePlay()
                    return true
                }
                seekBy(if (e.x > touch.width / 2f) 10_000 else -10_000)
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                val s = e1 ?: return false
                val tx = e2.x - s.x
                val ty = e2.y - s.y
                val w = touch.width.toFloat().coerceAtLeast(1f)
                val h = touch.height.toFloat().coerceAtLeast(1f)
                if (mode == 0) {
                    if (abs(tx) < 24 && abs(ty) < 24) return false
                    mode = if (abs(tx) > abs(ty)) {
                        when {
                            isLive && Session.playlist.size > 1 -> 4
                            isLive || player.duration <= 0 -> -1
                            else -> 1
                        }
                    } else if (s.x < w / 2f) 3 else 2
                    when (mode) {
                        1 -> seekStart = player.currentPosition
                        2 -> startVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                        3 -> startBright = currentBrightness()
                    }
                }
                when (mode) {
                    1 -> {
                        val d = player.duration
                        val delta = (tx / w * 120_000).toLong()
                        seekTarget = (seekStart + delta).coerceIn(0, d)
                        val sign = if (delta >= 0) "+" else "-"
                        show("$sign${fmt(abs(delta))}\n${fmt(seekTarget)} / ${fmt(d)}")
                    }
                    2 -> {
                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        val v = (startVol + (-ty / h * max * 1.4f)).roundToInt().coerceIn(0, max)
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                        show((if (v == 0) "🔇 " else "🔊 ") + "${v * 100 / max.coerceAtLeast(1)}%")
                    }
                    3 -> {
                        val b = (startBright + (-ty / h * 1.4f)).coerceIn(0.01f, 1f)
                        applyBrightness(b)
                        store.bright = b
                        show("☀ ${(b * 100).roundToInt()}%")
                    }
                    4 -> {
                        zapDx = tx
                        show(if (abs(tx) < w * 0.25f) "اسحب أكثر لتغيير القناة"
                             else if (tx < 0) "القناة التالية ▶" else "◀ القناة السابقة")
                    }
                }
                return true
            }
        })

        touch.setOnTouchListener { _, ev ->
            gd.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (mode == 1) player.seekTo(seekTarget)
                if (mode == 4 && ev.actionMasked == MotionEvent.ACTION_UP && abs(zapDx) >= touch.width * 0.25f) {
                    playIndex(if (zapDx < 0) index + 1 else index - 1)
                }
                if (mode != 0) {
                    handler.removeCallbacks(hideIndicator)
                    handler.postDelayed(hideIndicator, 700)
                }
                mode = 0
                zapDx = 0f
            }
            true
        }
    }

    /** -1 = تلقائي (إضاءة النظام) */
    private fun applyBrightness(b: Float) {
        val lp = window.attributes
        lp.screenBrightness = if (b < 0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else b
        window.attributes = lp
    }

    private fun currentBrightness(): Float {
        val b = window.attributes.screenBrightness
        if (b >= 0) return b
        return try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (e: Exception) { 0.5f }
    }

    // ---------------- الواجهة ----------------

    private fun show(text: String) {
        handler.removeCallbacks(hideIndicator)
        indicator.text = text
        indicator.visibility = View.VISIBLE
    }

    private fun flash(text: String, ms: Long = 1200) {
        show(text)
        handler.postDelayed(hideIndicator, ms)
    }

    private fun showControls() {
        if (locked) return
        val wasHidden = controls.visibility != View.VISIBLE
        controls.visibility = View.VISIBLE
        updateProgress()
        handler.removeCallbacks(hideControls)
        handler.postDelayed(hideControls, if (tv) 6000 else 4000)
        if (tv && wasHidden) btnPlay.requestFocus()
    }

    private fun setAspect(i: Int, announce: Boolean) {
        val m = i.coerceIn(0, aspectModes.size - 1)
        store.aspect = m
        pv.resizeMode = aspectModes[m]
        aspectTxt.text = aspectNames[m]
        if (announce) flash(aspectNames[m])
    }

    private fun applyOrientation() {
        requestedOrientation = if (tv || store.landscape)
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    private fun goImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.hide(WindowInsetsCompat.Type.systemBars())
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goImmersive()
    }

    private fun fmt(ms: Long): String {
        val t = (ms / 1000).coerceAtLeast(0)
        val h = t / 3600
        val m = (t % 3600) / 60
        val s = t % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
    }

    // ---------------- دورة الحياة ----------------

    override fun onStart() {
        super.onStart()
        if (::player.isInitialized) {
            handler.post(tick)
            handler.post(statsTick)
            handler.postDelayed(syncTick, 5000)
        }
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(tick)
        handler.removeCallbacks(statsTick)
        handler.removeCallbacks(syncTick)
        cPlayer?.pause()
        if (::player.isInitialized) {
            saveProgress()
            player.pause()
        }
        if (::acc.isInitialized) Sync.flush(acc)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        netCb?.let { cb ->
            try { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(cb) } catch (e: Exception) { }
        }
        if (::player.isInitialized) player.release()
        cPlayer?.release()
        cPlayer = null
        syncExec.shutdownNow()
        super.onDestroy()
    }

    private fun httpCode(e: Throwable?): Int {
        var c: Throwable? = e
        while (c != null) {
            if (c is HttpDataSource.InvalidResponseCodeException) return c.responseCode
            c = c.cause
        }
        return -1
    }

    private fun errText(code: Int, e: PlaybackException): String = when (code) {
        401, 403 -> "السيرفر رفض التشغيل ($code)\nغالباً: الاشتراك وصل حد الأجهزة، أو منتهي، أو الـ IP محظور"
        404 -> "المحتوى غير موجود على السيرفر (404)\nالقناة متوقفة أو الرابط تغيّر"
        456, 458 -> "السيرفر رفض الحساب ($code)\nغالباً الحساب مقفول على شبكة أو دولة ثانية"
        429 -> "طلبات كثيرة (429) — انتظر شوي"
        in 500..599 -> "خطأ في السيرفر نفسه ($code)"
        -1 -> "تعذر التشغيل (${e.errorCodeName})"
        else -> "السيرفر رد بـ $code"
    }

    companion object {
        val UAS = arrayOf(Xtream.UA, "VLC/3.0.20 LibVLC/3.0.20", "IPTVSmartersPlayer", "okhttp/4.12.0")
    }
}
