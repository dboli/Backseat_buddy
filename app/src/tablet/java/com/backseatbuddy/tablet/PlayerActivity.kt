package com.backseatbuddy.tablet

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.util.Base64
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.media3.common.AudioAttributes as M3Attributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.backseatbuddy.common.BtLink
import com.backseatbuddy.common.MATCH
import com.backseatbuddy.common.Pal
import com.backseatbuddy.common.Proto
import com.backseatbuddy.common.WRAP
import com.backseatbuddy.common.brand
import com.backseatbuddy.common.button
import com.backseatbuddy.common.dp
import com.backseatbuddy.common.hbox
import com.backseatbuddy.common.longs
import com.backseatbuddy.common.lp
import com.backseatbuddy.common.msg
import com.backseatbuddy.common.oval
import com.backseatbuddy.common.rounded
import com.backseatbuddy.common.text
import com.backseatbuddy.common.vbox
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * The back-seat tablet. Plays videos, white noise and photo slideshows,
 * stays full screen with touch turned off, and takes orders from the phone over Bluetooth.
 */
class PlayerActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: SharedPreferences
    private lateinit var audio: AudioManager

    // Screens
    private lateinit var root: FrameLayout
    private lateinit var idleScroll: ScrollView
    private lateinit var idleBox: LinearLayout
    private lateinit var playerView: PlayerView
    private lateinit var noiseView: LinearLayout
    private lateinit var noiseLabel: TextView
    private lateinit var lightView: FrameLayout
    private lateinit var lightLabel: TextView
    private lateinit var slideView: ImageView
    private lateinit var warm: View
    private lateinit var shield: View
    private lateinit var corner: View
    private var setupView: View? = null
    private var pill: TextView? = null

    // Players
    private var player: ExoPlayer? = null
    private var music: ExoPlayer? = null
    private var noise: NoisePlayer? = null

    // Library
    private var videos: List<Media> = emptyList()
    private var songs: List<Media> = emptyList()
    private var photos: List<Media> = emptyList()
    private var albums: List<Pair<String, Int>> = emptyList()
    private val byId = HashMap<Long, Media>()
    private val thumbs = LruCache<Long, Bitmap>(150)

    // What's happening now
    private var mode = "idle" // idle, video, noise, slides
    private var curId = -1L
    private val queue = ArrayList<Long>()
    private var qIndex = 0
    private val history = ArrayList<Long>()
    private var queueName = ""
    private var shuffle = false
    private var loop = "all" // off, one, all
    private var appVol = 40
    private var noiseSound = ""
    private var noiseEnd = 0L
    private var noiseScreen = "dark"
    private var slideUris: List<Uri> = emptyList()
    private var slideIdx = 0
    private var slideSecs = 10
    private var slideAlbum = ""
    private var started = false
    private var pendingResume = true

    // Bluetooth
    private var server: BluetoothServerSocket? = null
    @Volatile
    private var serverRunning = false
    private val clients = CopyOnWriteArrayList<BtLink>()
    private val authed: MutableSet<BtLink> = Collections.newSetFromMap(ConcurrentHashMap<BtLink, Boolean>())

    // Tablet health
    private var batt = -1
    private var charging = false
    private var tempC = 0.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("bb", Context.MODE_PRIVATE)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        appVol = prefs.getInt("vol", 40)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        buildViews()
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                OnBackInvokedCallback { /* back does nothing: kid-proof */ }
            )
        }
        if (prefs.getString("pin", null) == null) showSetup() else requestPerms()
    }

    // ---------- Views ----------

    private fun buildViews() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        idleBox = vbox(26).apply { setPadding(dp(48), dp(36), dp(48), dp(36)) }
        idleScroll = ScrollView(this).apply {
            setBackgroundColor(Pal.BG)
            isVerticalScrollBarEnabled = false
            addView(idleBox)
        }
        root.addView(idleScroll, FrameLayout.LayoutParams(MATCH, MATCH))

        playerView = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        root.addView(playerView, FrameLayout.LayoutParams(MATCH, MATCH))

        // Dark white-noise screen: a dim moon and the time left.
        val night = Color.parseColor("#0A0F16")
        val moon = FrameLayout(this)
        moon.addView(View(this).apply { background = oval(Color.parseColor("#2A3A4E")) }, FrameLayout.LayoutParams(dp(120), dp(120)))
        moon.addView(View(this).apply {
            background = oval(night)
            translationX = dp(34).toFloat()
            translationY = -dp(10).toFloat()
        }, FrameLayout.LayoutParams(dp(120), dp(120)))
        moon.clipChildren = true
        moon.clipToOutline = true
        moon.background = oval(Color.TRANSPARENT)
        moon.outlineProvider = ViewOutlineProvider.BACKGROUND
        noiseLabel = text("", 18f, Color.parseColor("#8A90A0"))
        noiseView = vbox(28).apply {
            setBackgroundColor(night)
            gravity = Gravity.CENTER
            visibility = View.GONE
            addView(moon, LinearLayout.LayoutParams(dp(120), dp(120)))
            addView(noiseLabel, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        root.addView(noiseView, FrameLayout.LayoutParams(MATCH, MATCH))

        // Night-light screen: a soft warm glow.
        lightLabel = text("", 18f, Color.parseColor("#C9B79F"))
        lightView = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#21180F"))
            visibility = View.GONE
            addView(View(context).apply { background = oval(Color.parseColor("#3A2A1B")) }, FrameLayout.LayoutParams(dp(420), dp(420), Gravity.CENTER))
            addView(View(context).apply { background = oval(Color.parseColor("#4A3622")) }, FrameLayout.LayoutParams(dp(240), dp(240), Gravity.CENTER))
            addView(lightLabel, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply { bottomMargin = dp(48) })
        }
        root.addView(lightView, FrameLayout.LayoutParams(MATCH, MATCH))

        slideView = ImageView(this).apply {
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        root.addView(slideView, FrameLayout.LayoutParams(MATCH, MATCH))

        // Evening warmth, above everything the child sees.
        warm = View(this).apply {
            setBackgroundColor(Color.argb(34, 255, 160, 80))
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        root.addView(warm, FrameLayout.LayoutParams(MATCH, MATCH))

        // Swallows every touch so little hands can't change anything.
        shield = View(this).apply {
            visibility = View.GONE
            setOnTouchListener { _, _ -> true }
        }
        root.addView(shield, FrameLayout.LayoutParams(MATCH, MATCH))

        // Parent corner: hold the top-right corner for 3 seconds for the PIN.
        corner = View(this).apply {
            visibility = View.GONE
            contentDescription = "Parent menu. Hold for 3 seconds."
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> main.postDelayed(askPin, 3000)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> main.removeCallbacks(askPin)
                }
                true
            }
        }
        root.addView(corner, FrameLayout.LayoutParams(dp(110), dp(110), Gravity.TOP or Gravity.END))
    }

    private fun show(which: String) {
        idleScroll.visibility = if (which == "idle") View.VISIBLE else View.GONE
        playerView.visibility = if (which == "video") View.VISIBLE else View.GONE
        noiseView.visibility = if (which == "noise" && noiseScreen == "dark") View.VISIBLE else View.GONE
        lightView.visibility = if (which == "noise" && noiseScreen == "light") View.VISIBLE else View.GONE
        slideView.visibility = if (which == "slides") View.VISIBLE else View.GONE
    }

    private fun tileWidth(): Int {
        val w = resources.displayMetrics.widthPixels
        return ((w - dp(96) - dp(20) * 4) / 5).coerceAtLeast(dp(120))
    }

    private fun refreshIdle() {
        idleBox.removeAllViews()
        val head = hbox(12).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(brand(34f), lp(0, WRAP, 1f))
        val p = text("", 15f, Pal.TEXT).apply {
            background = rounded(Pal.SURFACE, 999)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        pill = p
        head.addView(p, lp(WRAP, WRAP))
        idleBox.addView(head)
        refreshPill()

        if (videos.isEmpty()) {
            idleBox.addView(text("No videos found yet. Copy video files onto the SD card and they'll appear here by themselves.", 20f, Pal.MUTED))
            return
        }
        val pos = jget("pos")
        val last = jget("last")
        val favs = jget("favs")
        val cont = videos.filter { pos.optLong(it.id.toString(), 0) > 0 }
            .sortedByDescending { last.optLong(it.id.toString(), 0) }.take(5)
        val fav = videos.filter { favs.has(it.id.toString()) }.take(5)
        if (cont.isNotEmpty()) section("Continue watching", cont, pos)
        if (fav.isNotEmpty()) section("Favorites", fav, null)
        section("All videos", videos.take(10), null)
    }

    private fun section(title: String, items: List<Media>, pos: JSONObject?) {
        val box = vbox(12)
        box.addView(text(title, 22f, Pal.TEXT, bold = true))
        val tw = tileWidth()
        val th = tw * 9 / 16
        items.chunked(5).forEach { row ->
            val r = hbox(20)
            row.forEach { m ->
                val tile = vbox(8)
                val frame = FrameLayout(this).apply {
                    background = rounded(Pal.tile(m.id), 14)
                    outlineProvider = ViewOutlineProvider.BACKGROUND
                    clipToOutline = true
                }
                val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                frame.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
                loadThumbInto(iv, m)
                if (pos != null && m.dur > 0) {
                    val pct = (pos.optLong(m.id.toString(), 0).toDouble() / m.dur).coerceIn(0.0, 1.0)
                    frame.addView(View(this).apply { setBackgroundColor(Pal.ACCENT) },
                        FrameLayout.LayoutParams((tw * pct).toInt(), dp(5), Gravity.BOTTOM))
                }
                tile.addView(frame, LinearLayout.LayoutParams(tw, th))
                tile.addView(text(m.title, 16f, Pal.TEXT, lines = 1), LinearLayout.LayoutParams(tw, WRAP))
                r.addView(tile)
            }
            box.addView(r)
        }
        idleBox.addView(box)
    }

    private fun refreshPill() {
        pill?.text = if (authed.isNotEmpty()) "Phone remote connected" else "Waiting for your phone remote"
        pill?.setTextColor(if (authed.isNotEmpty()) Pal.ACCENT else Pal.MUTED)
    }

    private fun loadThumbInto(iv: ImageView, m: Media) {
        val cached = thumbs.get(m.id)
        if (cached != null) {
            iv.setImageBitmap(cached)
            return
        }
        io.execute {
            val b = thumbFor(m)
            if (b != null) main.post { iv.setImageBitmap(b) }
        }
    }

    private fun thumbFor(m: Media): Bitmap? {
        thumbs.get(m.id)?.let { return it }
        val cover = coverFile(m.id)
        val b = (if (cover.exists()) BitmapFactory.decodeFile(cover.path) else null)
            ?: MediaIndex.thumb(this, m) ?: return null
        thumbs.put(m.id, b)
        return b
    }

    // ---------- Cover photos ----------

    private fun coverFile(id: Long): File = File(File(filesDir, "covers").apply { mkdirs() }, "$id.jpg")

    private fun coverVer(id: Long): Long = jget("covers").optLong(id.toString(), 0L)

    /** Saves a cover photo the parent picked on the phone (or removes it when jpg is empty). */
    private fun setCover(id: Long, jpg: String) {
        val m = byId[id] ?: return
        val covers = jget("covers")
        if (jpg.isEmpty()) {
            coverFile(id).delete()
            covers.remove(id.toString())
        } else {
            val bytes = try {
                Base64.decode(jpg, Base64.DEFAULT)
            } catch (e: Exception) {
                return
            }
            if (BitmapFactory.decodeByteArray(bytes, 0, bytes.size) == null) return
            try {
                coverFile(id).writeBytes(bytes)
            } catch (e: IOException) {
                return
            }
            covers.put(id.toString(), System.currentTimeMillis())
        }
        jset("covers", covers)
        thumbs.remove(id)
        if (mode == "idle") refreshIdle()
        authed.forEach { sendThumbs(it, listOf(m.id)) }
        io.execute { main.post { pushLib() } }
    }

    // ---------- First run ----------

    private fun showSetup() {
        val box = vbox(16).apply { setPadding(dp(56), dp(44), dp(56), dp(44)) }
        box.addView(brand(34f))
        box.addView(text("Set a parent PIN. You'll need it to leave the app, change settings, or connect a new phone.", 18f, Pal.MUTED))
        val pinField = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "PIN (at least 4 digits)"
            setTextColor(Pal.TEXT)
            setHintTextColor(Pal.MUTED)
            textSize = 22f
            background = rounded(Pal.SURFACE, 12, Pal.BORDER)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        box.addView(pinField, lp(dp(360), WRAP))
        val note = text("", 16f, Pal.WARN)
        box.addView(note)
        box.addView(text(
            "After this:\n" +
                "1. Pair this tablet with your phone in Android's Bluetooth settings.\n" +
                "2. Open Backseat Buddy Remote on your phone and pick this tablet.\n" +
                "3. Optional: set Backseat Buddy as the Home app (Settings > Apps > Default apps > Home app) " +
                "so it opens by itself if the tablet restarts.\n\n" +
                "To reach the parent menu later, hold the top-right corner of the screen for 3 seconds.",
            17f, Pal.TEXT
        ))
        box.addView(button("Save PIN and start") {
            val p = pinField.text.toString()
            if (p.length < 4) {
                note.text = "Please use at least 4 digits."
            } else {
                prefs.edit().putString("pin", p).apply()
                setupView?.let { root.removeView(it) }
                setupView = null
                requestPerms()
            }
        }, lp(dp(360), WRAP))
        val sv = ScrollView(this).apply {
            setBackgroundColor(Pal.BG)
            addView(box)
        }
        setupView = sv
        root.addView(sv, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    // ---------- Permissions and start ----------

    private fun neededPerms(): Array<String> {
        val l = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33) {
            l.add(Manifest.permission.READ_MEDIA_VIDEO)
            l.add(Manifest.permission.READ_MEDIA_AUDIO)
            l.add(Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            l.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= 31) l.add(Manifest.permission.BLUETOOTH_CONNECT)
        return l.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()
    }

    private fun requestPerms() {
        val need = neededPerms()
        if (need.isEmpty()) startAll() else requestPermissions(need, 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        startAll()
    }

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            main.removeCallbacks(reload)
            main.postDelayed(reload, 3000)
        }
    }
    private val reload = Runnable { reloadMedia() }

    private fun startAll() {
        if (started) return
        started = true
        shield.visibility = View.VISIBLE
        corner.visibility = View.VISIBLE
        initPlayer()
        show("idle")
        reloadMedia()
        startServer()
        main.post(tick)
        main.postDelayed(saveTick, 5000)
        try {
            contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
            contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
            contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        } catch (e: Exception) {
        }
        main.postDelayed({ pinScreen() }, 1200)
    }

    private fun reloadMedia() {
        io.execute {
            val v = MediaIndex.videos(this)
            val s = MediaIndex.music(this)
            val ph = MediaIndex.photos(this)
            val al = MediaIndex.albums(ph)
            main.post {
                videos = v
                songs = s
                photos = ph
                albums = al
                byId.clear()
                v.forEach { byId[it.id] = it }
                s.forEach { byId[it.id] = it }
                if (mode == "idle") refreshIdle()
                pushLib()
                if (pendingResume) {
                    pendingResume = false
                    resumeAfterRestart()
                }
            }
        }
    }

    private var pinnedByUs = false

    private fun kioskOn(): Boolean = prefs.getBoolean("kiosk", true)

    private fun lockState(): Int = try {
        (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).lockTaskModeState
    } catch (e: Exception) {
        ActivityManager.LOCK_TASK_MODE_NONE
    }

    /** Pins the app (kid lock). Only when the parent has the kid lock turned on. */
    private fun pinScreen() {
        if (!kioskOn()) return
        try {
            if (lockState() == ActivityManager.LOCK_TASK_MODE_NONE) startLockTask()
        } catch (e: Exception) {
        }
        pinChecks = 0
        main.removeCallbacks(confirmPinned)
        main.postDelayed(confirmPinned, 1000)
        hideSystemUi()
    }

    private var pinChecks = 0

    /** Only counts as pinned once Android confirms it, so the "Pin app?" prompt can't confuse things. */
    private val confirmPinned: Runnable = object : Runnable {
        override fun run() {
            if (lockState() != ActivityManager.LOCK_TASK_MODE_NONE) {
                pinnedByUs = true
            } else if (++pinChecks < 30 && kioskOn()) {
                main.postDelayed(this, 1000)
            }
        }
    }

    /** Turns the kid lock off and keeps it off until the parent turns it back on. */
    private fun unpin() {
        prefs.edit().putBoolean("kiosk", false).apply()
        main.removeCallbacks(confirmPinned)
        pinnedByUs = false
        try {
            stopLockTask()
        } catch (e: Exception) {
        }
        showSystemUi()
        broadcast()
    }

    private fun repin() {
        prefs.edit().putBoolean("kiosk", true).apply()
        pinScreen()
        broadcast()
    }

    override fun onResume() {
        super.onResume()
        // If Android's own unpin was used (it goes to the lock screen), respect it: don't pin again.
        if (pinnedByUs && lockState() == ActivityManager.LOCK_TASK_MODE_NONE) {
            pinnedByUs = false
            prefs.edit().putBoolean("kiosk", false).apply()
            broadcast()
        }
        if (kioskOn()) hideSystemUi() else showSystemUi()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && kioskOn()) hideSystemUi()
    }

    @Suppress("DEPRECATION")
    private fun showSystemUi() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.show(WindowInsets.Type.systemBars())
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
    }

    // Kid-proofing: the tablet's own volume and back buttons do nothing.
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == KeyEvent.KEYCODE_VOLUME_MUTE || keyCode == KeyEvent.KEYCODE_BACK
        ) return true
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Back does nothing on purpose")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // swallowed
    }

    // ---------- Video ----------

    private fun initPlayer() {
        val p = ExoPlayer.Builder(this).build()
        p.setAudioAttributes(
            M3Attributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            false
        )
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && mode == "video") {
                    clearPos(curId)
                    advance(true)
                }
                broadcast()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                broadcast()
            }

            override fun onPlayerError(error: PlaybackException) {
                // Skip files that won't play instead of stopping the car show.
                main.postDelayed({ if (mode == "video") advance(true) }, 1500)
            }
        })
        playerView.player = p
        player = p
    }

    private fun playVideo(id: Long, addHistory: Boolean = true) {
        val m = byId[id] ?: return
        val p = player ?: return
        if (mode == "video") savePosNow()
        stopNoise()
        stopSlides()
        if (addHistory && curId >= 0 && curId != id) {
            history.add(curId)
            if (history.size > 50) history.removeAt(0)
        }
        curId = id
        mode = "video"
        p.setMediaItem(MediaItem.fromUri(m.uri))
        p.prepare()
        val pos = jget("pos").optLong(id.toString(), 0L)
        if (pos > 0 && (m.dur <= 0 || pos < m.dur - 15000)) p.seekTo(pos)
        p.playWhenReady = true
        val vols = jget("vols")
        if (vols.has(id.toString())) appVol = vols.optInt(id.toString(), appVol)
        applyVolume()
        jset("last", jget("last").put(id.toString(), System.currentTimeMillis()))
        show("video")
        saveResume()
        broadcast()
    }

    private fun startQueue(ids: List<Long>, name: String, startId: Long?) {
        val valid = ids.filter { byId.containsKey(it) }
        if (valid.isEmpty()) return
        queue.clear()
        queue.addAll(valid)
        queueName = name
        history.clear()
        qIndex = when {
            startId != null && valid.contains(startId) -> valid.indexOf(startId)
            shuffle -> Random.nextInt(valid.size)
            else -> 0
        }
        playVideo(queue[qIndex], false)
    }

    private fun nextId(auto: Boolean): Long? {
        if (queue.isEmpty()) return null
        if (auto && loop == "one") return queue[qIndex.coerceIn(0, queue.size - 1)]
        if (shuffle && queue.size > 1) {
            var i: Int
            do {
                i = Random.nextInt(queue.size)
            } while (i == qIndex)
            qIndex = i
            return queue[i]
        }
        if (qIndex + 1 < queue.size) {
            qIndex++
            return queue[qIndex]
        }
        return if (loop == "all" || !auto) {
            qIndex = 0
            queue[0]
        } else null
    }

    private fun advance(auto: Boolean) {
        val id = nextId(auto)
        if (id == null) stopAll() else playVideo(id)
    }

    private fun previous() {
        val p = player ?: return
        if (p.currentPosition > 5000 || history.isEmpty()) {
            p.seekTo(0)
            return
        }
        val id = history.removeAt(history.size - 1)
        val i = queue.indexOf(id)
        if (i >= 0) qIndex = i
        playVideo(id, false)
    }

    private fun savePosNow() {
        if (mode != "video" || curId < 0) return
        val p = player ?: return
        val pos = p.currentPosition
        val dur = if (p.duration > 0) p.duration else (byId[curId]?.dur ?: 0L)
        val all = jget("pos")
        if (dur > 0 && pos > dur - 15000) all.remove(curId.toString()) else if (pos > 3000) all.put(curId.toString(), pos)
        jset("pos", all)
    }

    private fun clearPos(id: Long) {
        if (id < 0) return
        val all = jget("pos")
        all.remove(id.toString())
        jset("pos", all)
    }

    private fun saveResume() {
        if (mode != "video") return
        val r = JSONObject()
            .put("queue", JSONArray(queue))
            .put("q", qIndex)
            .put("name", queueName)
            .put("shuffle", shuffle)
            .put("loop", loop)
            .put("id", curId)
        prefs.edit().putString("resume", r.toString()).apply()
    }

    /** After a power blip or restart, carry on where it stopped. */
    private fun resumeAfterRestart() {
        val s = prefs.getString("resume", null) ?: return
        try {
            val r = JSONObject(s)
            shuffle = r.optBoolean("shuffle")
            loop = r.optString("loop", "all")
            val ids = r.optJSONArray("queue")?.longs() ?: return
            val id = r.optLong("id", -1)
            if (!byId.containsKey(id)) return
            queue.clear()
            queue.addAll(ids.filter { byId.containsKey(it) })
            queueName = r.optString("name", "")
            qIndex = queue.indexOf(id).coerceAtLeast(0)
            playVideo(id, false)
        } catch (e: Exception) {
        }
    }

    // ---------- White noise and slideshows ----------

    private fun soundName(s: String): String = when (s) {
        "white" -> "White noise"
        "pink" -> "Pink noise"
        "brown" -> "Brown noise"
        "rain" -> "Rain"
        "ocean" -> "Ocean"
        "fan" -> "Fan"
        else -> "White noise"
    }

    private fun startNoise(sound: String, mins: Int, screen: String, album: String?) {
        if (screen == "photos") {
            startSlides(album ?: albums.firstOrNull()?.first ?: "", slideSecs, "noise", null, sound, mins)
            return
        }
        if (mode == "video") savePosNow()
        player?.stop()
        stopSlides()
        stopNoise()
        noiseSound = sound
        noiseScreen = if (screen == "light") "light" else "dark"
        noiseEnd = if (mins > 0) System.currentTimeMillis() + mins * 60000L else 0L
        noise = NoisePlayer(sound).also { it.start() }
        mode = "noise"
        curId = -1
        applyVolume()
        show("noise")
        updateNoiseLabels()
        prefs.edit().remove("resume").apply()
        broadcast()
    }

    private fun stopNoise() {
        noise?.stop()
        noise = null
        noiseEnd = 0L
    }

    private fun updateNoiseLabels() {
        val left = if (noiseEnd > 0) " · stops in ${((noiseEnd - System.currentTimeMillis()) / 60000 + 1).coerceAtLeast(1)} min" else ""
        val label = soundName(noiseSound) + left
        noiseLabel.text = label
        lightLabel.text = label
    }

    private fun startSlides(album: String, secs: Int, sound: String, musicList: String?, noiseSnd: String, mins: Int) {
        if (mode == "video") savePosNow()
        player?.stop()
        stopNoise()
        stopSlides()
        slideAlbum = album
        slideSecs = secs.coerceIn(3, 120)
        val pics = photos.filter { it.folder.ifEmpty { "Photos" } == album }.map { it.uri }
        slideUris = if (pics.isEmpty()) photos.map { it.uri } else pics
        slideIdx = 0
        mode = "slides"
        curId = -1
        when (sound) {
            "noise" -> {
                noiseSound = noiseSnd
                noiseEnd = if (mins > 0) System.currentTimeMillis() + mins * 60000L else 0L
                noise = NoisePlayer(noiseSnd).also { it.start() }
            }
            "music" -> {
                val ids = if (musicList != null) playlists("music").optJSONArray(musicList)?.longs() ?: emptyList() else emptyList()
                val items = ids.mapNotNull { byId[it] }.map { MediaItem.fromUri(it.uri) }
                if (items.isNotEmpty()) {
                    val mp = music ?: ExoPlayer.Builder(this).build().also { music = it }
                    mp.setAudioAttributes(
                        M3Attributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                        false
                    )
                    mp.setMediaItems(items)
                    mp.shuffleModeEnabled = true
                    mp.repeatMode = Player.REPEAT_MODE_ALL
                    mp.prepare()
                    mp.playWhenReady = true
                }
            }
        }
        applyVolume()
        show("slides")
        prefs.edit().remove("resume").apply()
        main.post(slideNext)
        broadcast()
    }

    private val slideNext: Runnable = object : Runnable {
        override fun run() {
            if (mode != "slides" || slideUris.isEmpty()) return
            val u = slideUris[slideIdx % slideUris.size]
            slideIdx++
            io.execute {
                val bm = loadScaled(u)
                main.post {
                    if (mode == "slides" && bm != null) {
                        slideView.alpha = 0f
                        slideView.setImageBitmap(bm)
                        slideView.animate().alpha(1f).setDuration(900).start()
                    }
                }
            }
            main.postDelayed(this, slideSecs * 1000L)
        }
    }

    private fun stopSlides() {
        main.removeCallbacks(slideNext)
        music?.stop()
        slideView.setImageDrawable(null)
    }

    private fun loadScaled(u: Uri): Bitmap? = try {
        val maxW = resources.displayMetrics.widthPixels.coerceAtLeast(1280)
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, u)) { d, info, _ ->
                var ss = 1
                while (info.size.width / (ss * 2) >= maxW) ss *= 2
                d.setTargetSampleSize(ss)
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, o) }
            var ss = 1
            while (o.outWidth / (ss * 2) >= maxW) ss *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = ss }
            contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, o2) }
        }
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun stopAll() {
        if (mode == "video") savePosNow()
        player?.stop()
        stopNoise()
        stopSlides()
        mode = "idle"
        curId = -1
        prefs.edit().remove("resume").apply()
        show("idle")
        refreshIdle()
        broadcast()
    }

    // ---------- Volume ----------

    private fun cap(): Int = prefs.getInt("cap", 60)

    private fun applyVolume() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val v = (max * min(appVol, cap()) / 100.0).roundToInt()
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
        } catch (e: SecurityException) {
        }
    }

    // ---------- Parent menu on the tablet ----------

    private val askPin = Runnable { pinDialog { parentMenu() } }

    private fun pinDialog(onOk: () -> Unit) {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Parent PIN"
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Enter parent PIN")
            .setView(et)
            .setPositiveButton("OK") { _, _ ->
                if (et.text.toString() == prefs.getString("pin", "")) onOk()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun parentMenu() {
        val kid = kioskOn()
        val items = arrayOf(
            "Play / pause",
            "Stop and show the library",
            "Volume limit (now ${cap()}%)",
            "Change parent PIN",
            if (kid) "Turn kid lock off (unpin)" else "Turn kid lock on (pin)",
            "Close Backseat Buddy",
            "Choose a different Home app",
            "Open Android settings",
            "Cancel"
        )
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (kid) "Parent menu · kid lock is on" else "Parent menu · kid lock is off")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> command("toggle")
                    1 -> stopAll()
                    2 -> capDialog()
                    3 -> newPinDialog()
                    4 -> if (kid) unpin() else repin()
                    5 -> {
                        unpin()
                        if (mode == "video") savePosNow()
                        player?.stop()
                        stopNoise()
                        stopSlides()
                        finishAndRemoveTask()
                    }
                    6 -> {
                        unpin()
                        try {
                            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
                        } catch (e: Exception) {
                            startActivity(Intent(Settings.ACTION_SETTINGS))
                        }
                    }
                    7 -> {
                        unpin()
                        startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                }
            }
            .show()
    }

    private fun capDialog() {
        val opts = intArrayOf(30, 40, 50, 60, 70, 80, 100)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Highest volume allowed")
            .setItems(opts.map { "$it%" }.toTypedArray()) { _, w ->
                prefs.edit().putInt("cap", opts[w]).apply()
                applyVolume()
                broadcast()
            }
            .show()
    }

    private fun newPinDialog() {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "New PIN (at least 4 digits)"
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Change parent PIN")
            .setView(et)
            .setPositiveButton("Save") { _, _ ->
                val p = et.text.toString()
                if (p.length >= 4) prefs.edit().putString("pin", p).apply()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- Bluetooth ----------

    private fun startServer() {
        if (serverRunning) return
        serverRunning = true
        thread(name = "bt-server", isDaemon = true) {
            while (serverRunning) {
                try {
                    val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                    if (adapter == null || !adapter.isEnabled) {
                        Thread.sleep(5000)
                        continue
                    }
                    val ss = adapter.listenUsingInsecureRfcommWithServiceRecord("Backseat Buddy", Proto.ID)
                    server = ss
                    while (serverRunning) {
                        val sock = ss.accept()
                        val link = BtLink(
                            sock,
                            { l, o -> main.post { onMsg(l, o) } },
                            { l ->
                                clients.remove(l)
                                authed.remove(l)
                                main.post { refreshPill() }
                            }
                        )
                        clients.add(link)
                        link.start()
                    }
                } catch (e: SecurityException) {
                    sleepQuietly(5000)
                } catch (e: IOException) {
                    try {
                        server?.close()
                    } catch (x: IOException) {
                    }
                    sleepQuietly(2000)
                } catch (e: InterruptedException) {
                    return@thread
                }
            }
        }
    }

    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
        }
    }

    private fun onMsg(l: BtLink, o: JSONObject) {
        val t = o.optString("t")
        if (t == "hello") {
            val approved = prefs.getStringSet("approved", emptySet()) ?: emptySet()
            val pin = o.optString("pin", "")
            when {
                l.address.isNotEmpty() && approved.contains(l.address) -> {
                    authed.add(l)
                    l.send(msg("auth", "ok" to true))
                }
                pin.isNotEmpty() && pin == prefs.getString("pin", "") -> {
                    prefs.edit().putStringSet("approved", HashSet(approved).apply { add(l.address) }).apply()
                    authed.add(l)
                    l.send(msg("auth", "ok" to true))
                }
                pin.isNotEmpty() -> l.send(msg("auth", "ok" to false, "reason" to "badpin"))
                else -> l.send(msg("auth", "ok" to false, "reason" to "needpin"))
            }
            refreshPill()
            broadcast()
            return
        }
        if (!authed.contains(l)) {
            l.send(msg("auth", "ok" to false, "reason" to "needpin"))
            return
        }
        when (t) {
            "lib" -> l.send(libJson())
            "thumbs" -> sendThumbs(l, o.optJSONArray("ids")?.longs() ?: emptyList())
            "play" -> {
                val id = o.optLong("id", -1)
                startQueue(videos.map { it.id }, "All videos", id)
            }
            "playList" -> {
                val name = o.optString("name")
                if (o.has("shuffle")) shuffle = o.optBoolean("shuffle")
                if (o.has("loop")) loop = o.optString("loop", "all")
                val ids = playlists("video").optJSONArray(name)?.longs() ?: emptyList()
                startQueue(ids, name, null)
            }
            "cmd" -> command(o.optString("c"))
            "cover" -> setCover(o.optLong("id", -1), o.optString("jpg", ""))
            "seek" -> if (mode == "video") player?.seekTo(o.optLong("ms"))
            "vol" -> {
                appVol = o.optInt("v", appVol).coerceIn(0, 100)
                prefs.edit().putInt("vol", appVol).apply()
                if (mode == "video" && curId >= 0) jset("vols", jget("vols").put(curId.toString(), appVol))
                applyVolume()
            }
            "mode" -> {
                if (o.has("shuffle")) shuffle = o.optBoolean("shuffle")
                if (o.has("loop")) loop = o.optString("loop", "all")
                saveResume()
            }
            "fav" -> {
                val f = jget("favs")
                val k = o.optLong("id").toString()
                if (o.optBoolean("on")) f.put(k, true) else f.remove(k)
                jset("favs", f)
                if (mode == "idle") refreshIdle()
                pushLib()
            }
            "savePlaylist" -> {
                val all = jget("playlists")
                val kind = o.optString("kind", "video")
                val g = all.optJSONObject(kind) ?: JSONObject()
                g.put(o.optString("name", "Playlist"), o.optJSONArray("ids") ?: JSONArray())
                all.put(kind, g)
                jset("playlists", all)
                pushLib()
            }
            "delPlaylist" -> {
                val all = jget("playlists")
                val kind = o.optString("kind", "video")
                val g = all.optJSONObject(kind) ?: JSONObject()
                g.remove(o.optString("name"))
                all.put(kind, g)
                jset("playlists", all)
                pushLib()
            }
            "noise" -> startNoise(
                o.optString("sound", "rain"),
                o.optInt("mins", 60),
                o.optString("screen", "dark"),
                o.optString("album", "").ifEmpty { null }
            )
            "slides" -> startSlides(
                o.optString("album", ""),
                o.optInt("secs", 10),
                o.optString("sound", "off"),
                o.optString("music", "").ifEmpty { null },
                o.optString("noiseSound", "rain"),
                0
            )
            "settings" -> {
                if (o.has("cap")) prefs.edit().putInt("cap", o.optInt("cap", 60).coerceIn(10, 100)).apply()
                val np = o.optString("newPin", "")
                if (np.length >= 4) prefs.edit().putString("pin", np).apply()
                applyVolume()
            }
            "exitKiosk" -> unpin()
            "kiosk" -> repin()
        }
        broadcast()
    }

    private fun command(c: String) {
        when (c) {
            "toggle" -> when (mode) {
                "video" -> player?.let { it.playWhenReady = !it.playWhenReady }
                "slides" -> music?.let { if (it.mediaItemCount > 0) it.playWhenReady = !it.playWhenReady }
            }
            "pause" -> player?.playWhenReady = false
            "resume" -> player?.playWhenReady = true
            "next" -> when (mode) {
                "video" -> advance(false)
                "slides" -> {
                    main.removeCallbacks(slideNext)
                    slideNext.run()
                }
            }
            "prev" -> if (mode == "video") previous()
            "fwd" -> player?.let { if (mode == "video") it.seekTo(it.currentPosition + 10000) }
            "back" -> player?.let { if (mode == "video") it.seekTo((it.currentPosition - 10000).coerceAtLeast(0)) }
            "stop" -> stopAll()
        }
        broadcast()
    }

    private fun playlists(kind: String): JSONObject = jget("playlists").optJSONObject(kind) ?: JSONObject()

    private fun libJson(): JSONObject {
        val pos = jget("pos")
        val last = jget("last")
        val favs = jget("favs")
        val covers = jget("covers")
        val va = JSONArray()
        for (m in videos) {
            val k = m.id.toString()
            va.put(
                JSONObject().put("id", m.id).put("title", m.title).put("folder", m.folder)
                    .put("dur", m.dur).put("pos", pos.optLong(k, 0)).put("last", last.optLong(k, 0))
                    .put("fav", favs.has(k)).put("added", m.added).put("cv", covers.optLong(k, 0L))
            )
        }
        val ma = JSONArray()
        for (m in songs) ma.put(JSONObject().put("id", m.id).put("title", m.title).put("dur", m.dur))
        val aa = JSONArray()
        for ((name, count) in albums) aa.put(JSONObject().put("name", name).put("count", count))
        return msg(
            "lib",
            "videos" to va,
            "music" to ma,
            "albums" to aa,
            "playlists" to jget("playlists"),
            "tablet" to Build.MODEL
        )
    }

    private fun pushLib() {
        if (authed.isEmpty()) return
        val j = libJson()
        authed.forEach { it.send(j) }
    }

    private fun sendThumbs(l: BtLink, ids: List<Long>) {
        io.execute {
            for (id in ids) {
                if (!l.open) break
                val m = byId[id] ?: continue
                val b = thumbFor(m) ?: continue
                val small = Bitmap.createScaledBitmap(b, 240, 135, true)
                val bos = ByteArrayOutputStream()
                small.compress(Bitmap.CompressFormat.JPEG, 70, bos)
                l.send(msg("thumb", "id" to id, "cv" to coverVer(id), "jpg" to Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)))
            }
        }
    }

    private fun stateJson(): JSONObject {
        val p = player
        val m = if (curId >= 0) byId[curId] else null
        val title = when (mode) {
            "video" -> m?.title ?: ""
            "noise" -> soundName(noiseSound)
            "slides" -> "Slideshow: $slideAlbum"
            else -> ""
        }
        val up = JSONArray()
        if (mode == "video" && !shuffle && queue.isNotEmpty()) {
            for (k in 1..2) {
                var i = qIndex + k
                if (i >= queue.size) {
                    if (loop == "all") i %= queue.size else break
                }
                val nm = byId[queue[i]] ?: continue
                up.put(JSONObject().put("id", nm.id).put("title", nm.title).put("dur", nm.dur))
            }
        }
        val dur = if (p != null && p.duration > 0) p.duration else (m?.dur ?: 0L)
        return msg(
            "state",
            "mode" to mode,
            "id" to curId,
            "title" to title,
            "pos" to (if (mode == "video") (p?.currentPosition ?: 0L) else 0L),
            "dur" to (if (mode == "video") dur else 0L),
            "playing" to when (mode) {
                "video" -> p?.playWhenReady == true
                "slides" -> music?.let { it.mediaItemCount > 0 && it.playWhenReady } ?: false
                "noise" -> true
                else -> false
            },
            "vol" to appVol,
            "cap" to cap(),
            "shuffle" to shuffle,
            "loop" to loop,
            "queue" to queueName,
            "upNext" to up,
            "batt" to batt,
            "charging" to charging,
            "temp" to tempC,
            "hot" to (tempC >= 42.0),
            "noiseLeft" to (if (noiseEnd > 0) noiseEnd - System.currentTimeMillis() else 0L),
            "noiseSound" to noiseSound,
            "kiosk" to prefs.getBoolean("kiosk", true)
        )
    }

    private fun broadcast() {
        if (authed.isEmpty()) return
        val s = stateJson()
        authed.forEach { it.send(s) }
    }

    // ---------- Timers ----------

    private val tick: Runnable = object : Runnable {
        override fun run() {
            readBattery()
            if (noiseEnd > 0 && System.currentTimeMillis() >= noiseEnd) stopAll()
            if (mode == "noise") updateNoiseLabels()
            nightCheck()
            broadcast()
            main.postDelayed(this, 1000)
        }
    }

    private val saveTick: Runnable = object : Runnable {
        override fun run() {
            savePosNow()
            saveResume()
            main.postDelayed(this, 5000)
        }
    }

    private fun readBattery() {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        batt = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        tempC = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
    }

    /** After 7 pm and before 6 am: dimmer, warmer screen. */
    private fun nightCheck() {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val night = h >= 19 || h < 6
        warm.visibility = if (night && started) View.VISIBLE else View.GONE
        val want = if (night) 0.25f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val attrs = window.attributes
        if (attrs.screenBrightness != want) {
            attrs.screenBrightness = want
            window.attributes = attrs
        }
    }

    // ---------- Saved settings ----------

    private fun jget(key: String): JSONObject = try {
        JSONObject(prefs.getString(key, "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    private fun jset(key: String, o: JSONObject) {
        prefs.edit().putString(key, o.toString()).apply()
    }

    override fun onPause() {
        savePosNow()
        super.onPause()
    }

    override fun onDestroy() {
        serverRunning = false
        try {
            server?.close()
        } catch (e: IOException) {
        }
        clients.forEach { it.close() }
        main.removeCallbacksAndMessages(null)
        try {
            contentResolver.unregisterContentObserver(observer)
        } catch (e: Exception) {
        }
        player?.release()
        music?.release()
        noise?.stop()
        io.shutdown()
        super.onDestroy()
    }
}
