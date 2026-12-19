package com.backseatbuddy.phone

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.Base64
import java.io.ByteArrayOutputStream
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.backseatbuddy.R
import com.backseatbuddy.common.MATCH
import com.backseatbuddy.common.Pal
import com.backseatbuddy.common.WRAP
import com.backseatbuddy.common.brand
import com.backseatbuddy.common.button
import com.backseatbuddy.common.calm
import com.backseatbuddy.common.card
import com.backseatbuddy.common.chip
import com.backseatbuddy.common.dp
import com.backseatbuddy.common.fmtMins
import com.backseatbuddy.common.fmtTime
import com.backseatbuddy.common.hbox
import com.backseatbuddy.common.keyList
import com.backseatbuddy.common.longs
import com.backseatbuddy.common.lp
import com.backseatbuddy.common.msg
import com.backseatbuddy.common.objs
import com.backseatbuddy.common.rounded
import com.backseatbuddy.common.text
import com.backseatbuddy.common.vbox
import org.json.JSONObject

/** The phone remote. */
class RemoteActivity : Activity() {
    private lateinit var content: FrameLayout
    private lateinit var mini: LinearLayout
    private lateinit var miniThumb: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniSub: TextView
    private lateinit var miniBtn: ImageView
    private lateinit var nav: LinearLayout

    private var tab = "library"
    private var query = ""
    private var resultsBox: LinearLayout? = null
    private var pinAsked = false

    // Now Playing pieces that update every second
    private var npMode = ""
    private var npTitle: TextView? = null
    private var npSub: TextView? = null
    private var npSeek: SeekBar? = null
    private var npPos: TextView? = null
    private var npDur: TextView? = null
    private var npPlay: ImageView? = null
    private var npVol: SeekBar? = null
    private var npVolMax: TextView? = null
    private var npBatt: TextView? = null
    private var npTemp: TextView? = null
    private var npNext: LinearLayout? = null
    private var npArt: ImageView? = null
    private var npModes: LinearLayout? = null
    private var dragging = false

    // Calm choices
    private var cSound = "rain"
    private var cMins = 60
    private var cScreen = "dark"
    private var sAlbum = ""
    private var sSecs = 10
    private var sSound = "music"
    private var sMusic = ""

    private val listener: (String) -> Unit = { kind -> onHub(kind) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Pal.BG
        window.navigationBarColor = Pal.NAV

        val root = vbox().apply { setBackgroundColor(Pal.BG) }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        content = FrameLayout(this)
        root.addView(content, lp(MATCH, 0, 1f))

        mini = hbox(12).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Pal.SURFACE)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            setOnClickListener { switchTab("now") }
            visibility = View.GONE
        }
        miniThumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        mini.addView(miniThumb, LinearLayout.LayoutParams(dp(56), dp(32)))
        val miniText = vbox()
        miniTitle = text("", 14f, Pal.TEXT, bold = true, lines = 1)
        miniSub = text("", 12f, Pal.MUTED, lines = 1)
        miniText.addView(miniTitle)
        miniText.addView(miniSub)
        mini.addView(miniText, lp(0, WRAP, 1f))
        miniBtn = roundIcon(R.drawable.ic_pause, 44, true) { Hub.send(msg("cmd", "c" to "toggle")) }
        mini.addView(miniBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(mini, lp(MATCH, WRAP))

        nav = hbox().apply {
            setBackgroundColor(Pal.NAV)
            setPadding(0, dp(4), 0, dp(6))
        }
        root.addView(nav, lp(MATCH, WRAP))
        setContentView(root)

        askPermissions()
        Hub.listen(listener)
        render()
    }

    override fun onDestroy() {
        Hub.unlisten(listener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (hasBtPermission()) RemoteService.ensureRunning(this)
        render()
    }

    // ---------- Permissions ----------

    private fun hasBtPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun askPermissions() {
        val need = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31 && !hasBtPermission()) need.add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (hasBtPermission()) RemoteService.ensureRunning(this)
        render()
    }

    // ---------- Updates from the tablet ----------

    private fun onHub(kind: String) {
        when (kind) {
            "status" -> {
                if (Hub.status == "needpin" || Hub.status == "badpin") askPin()
                render()
            }
            "lib" -> if (tab != "now") render()
            "state" -> {
                updateMini()
                if (tab == "now") {
                    val mode = Hub.state?.optString("mode") ?: "idle"
                    if (mode != npMode) render() else updateNow()
                }
            }
        }
    }

    private fun askPin() {
        if (pinAsked) return
        pinAsked = true
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Tablet PIN"
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (Hub.status == "badpin") "That PIN didn't match. Try again." else "Enter the PIN you set on the tablet")
            .setView(et)
            .setPositiveButton("Connect") { _, _ -> Hub.send(msg("hello", "pin" to et.text.toString())) }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { pinAsked = false }
            .show()
    }

    // ---------- Layout helpers ----------

    private fun page(): LinearLayout {
        val box = vbox(16).apply { setPadding(dp(18), dp(18), dp(18), dp(24)) }
        val sv = ScrollView(this).apply {
            isFillViewport = true
            addView(box)
        }
        content.addView(sv, FrameLayout.LayoutParams(MATCH, MATCH))
        if (!Hub.connected && Hub.lib != null) {
            box.addView(text(statusLine(), 13f, Pal.WARN).apply {
                background = rounded(Pal.SURFACE, 10)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            })
        }
        return box
    }

    private fun statusLine(): String = when (Hub.status) {
        "connecting" -> "Connecting to the tablet…"
        "waiting" -> "Can't reach the tablet. Make sure Backseat Buddy is open on it and it's close by. Retrying…"
        "off" -> "Turn on Bluetooth and allow Nearby devices for this app."
        "needpin", "badpin" -> "Enter the tablet's PIN to connect."
        else -> "Not connected."
    }

    private fun h2(s: String): TextView = text(s, 18f, Pal.TEXT, bold = true)

    private fun roundIcon(res: Int, sizeDp: Int, filled: Boolean, onClick: () -> Unit): ImageView =
        ImageView(this).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(if (filled) Pal.ON_ACCENT else Pal.TEXT)
            background = if (filled) rounded(Pal.ACCENT, sizeDp / 2) else rounded(Pal.SURFACE, sizeDp / 2)
            val pad = dp(sizeDp / 4)
            setPadding(pad, pad, pad, pad)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun thumb(id: Long, wPx: Int, hPx: Int): FrameLayout {
        val f = FrameLayout(this).apply {
            background = rounded(Pal.tile(id), 10)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        f.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
        Hub.bindThumb(iv, id)
        f.layoutParams = LinearLayout.LayoutParams(wPx, hPx)
        return f
    }

    private fun videoTile(v: JSONObject, wPx: Int, sub: String, progress: Boolean): LinearLayout {
        val id = v.optLong("id")
        val tile = vbox(4)
        val f = thumb(id, wPx, wPx * 9 / 16)
        if (progress) {
            val dur = v.optLong("dur")
            val pct = if (dur > 0) (v.optLong("pos").toDouble() / dur).coerceIn(0.0, 1.0) else 0.0
            f.addView(View(this).apply { setBackgroundColor(Pal.ACCENT) }, FrameLayout.LayoutParams((wPx * pct).toInt(), dp(4), Gravity.BOTTOM))
        }
        tile.addView(f)
        tile.addView(text(v.optString("title"), 13f, Pal.TEXT, bold = true, lines = 1), LinearLayout.LayoutParams(wPx, WRAP))
        if (sub.isNotEmpty()) tile.addView(text(sub, 12f, Pal.MUTED, lines = 1), LinearLayout.LayoutParams(wPx, WRAP))
        tile.isClickable = true
        tile.isFocusable = true
        tile.contentDescription = "Play ${v.optString("title")}"
        tile.setOnClickListener {
            Hub.send(msg("play", "id" to id))
            Toast.makeText(this, "Playing ${v.optString("title")}", Toast.LENGTH_SHORT).show()
        }
        tile.setOnLongClickListener {
            videoMenu(v)
            true
        }
        return tile
    }

    private fun hRow(items: List<View>): HorizontalScrollView {
        val row = hbox(12)
        items.forEach { row.addView(it) }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun grid(items: List<View>, cols: Int): LinearLayout {
        val box = vbox(12)
        items.chunked(cols).forEach { rowItems ->
            val row = hbox(12)
            rowItems.forEach { row.addView(it, lp(0, WRAP, 1f)) }
            repeat(cols - rowItems.size) { row.addView(View(this), lp(0, WRAP, 1f)) }
            box.addView(row)
        }
        return box
    }

    private fun chips(options: List<Pair<String, String>>, selected: String, cols: Int, onPick: (String) -> Unit): LinearLayout =
        grid(options.map { (value, label) -> chip(label, value == selected) { onPick(value) } }, cols)

    private fun videos(): List<JSONObject> = Hub.lib?.optJSONArray("videos")?.objs() ?: emptyList()
    private fun songs(): List<JSONObject> = Hub.lib?.optJSONArray("music")?.objs() ?: emptyList()
    private fun playlists(kind: String): JSONObject =
        Hub.lib?.optJSONObject("playlists")?.optJSONObject(kind) ?: JSONObject()

    // ---------- Screens ----------

    private fun switchTab(t: String) {
        tab = t
        render()
    }

    private fun render() {
        content.removeAllViews()
        resultsBox = null
        npTitle = null
        npSeek = null
        npVol = null
        npNext = null
        if (!Hub.connected && Hub.lib == null) {
            connectScreen()
            nav.visibility = View.GONE
            mini.visibility = View.GONE
            return
        }
        nav.visibility = View.VISIBLE
        when (tab) {
            "library" -> library()
            "playlists" -> playlistsScreen()
            "calm" -> calmScreen()
            "now" -> nowScreen()
            else -> settingsScreen()
        }
        buildNav()
        updateMini()
    }

    private fun buildNav() {
        nav.removeAllViews()
        listOf("library" to "Library", "playlists" to "Playlists", "calm" to "Calm", "now" to "Now Playing", "settings" to "Settings")
            .forEach { (key, label) ->
                val on = key == tab
                val item = vbox(4).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(52)
                    isClickable = true
                    isFocusable = true
                    contentDescription = if (on) "$label, selected" else label
                    setOnClickListener { switchTab(key) }
                }
                item.addView(View(this).apply { background = rounded(if (on) Pal.ACCENT else android.graphics.Color.TRANSPARENT, 2) },
                    LinearLayout.LayoutParams(dp(22), dp(4)))
                item.addView(text(label, 11f, if (on) Pal.ACCENT else Pal.MUTED, bold = true, lines = 1).apply { gravity = Gravity.CENTER })
                nav.addView(item, lp(0, WRAP, 1f))
            }
    }

    private fun connectScreen() {
        val box = page()
        box.addView(brand(24f))
        box.addView(h2("Pick your back-seat tablet"))
        box.addView(text("First pair the tablet with this phone in Android's Bluetooth settings, and open Backseat Buddy on the tablet.", 14f, Pal.MUTED))
        if (Hub.status != "idle") box.addView(text(statusLine(), 14f, Pal.WARN))
        if (!hasBtPermission()) {
            box.addView(button("Allow Nearby devices") { askPermissions() })
            return
        }
        val devices = try {
            (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bondedDevices?.toList() ?: emptyList()
        } catch (e: SecurityException) {
            emptyList()
        }
        if (devices.isEmpty()) box.addView(text("No paired devices yet.", 15f, Pal.TEXT))
        devices.forEach { d ->
            val name = try {
                d.name ?: d.address
            } catch (e: SecurityException) {
                d.address
            }
            box.addView(button(name, filled = false) {
                RemoteService.connect(this, d.address)
                Toast.makeText(this, "Connecting to $name…", Toast.LENGTH_SHORT).show()
            })
        }
        box.addView(button("Open Bluetooth settings", filled = false) {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        })
    }

    private fun library() {
        val box = page()
        val head = hbox().apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(brand(24f), lp(0, WRAP, 1f))
        box.addView(head)

        val st = Hub.state
        if (Hub.connected && st != null) {
            val b = st.optInt("batt", -1)
            val battTxt = if (b >= 0) "Battery $b%" + (if (st.optBoolean("charging")) " · charging" else "") else ""
            box.addView(text("Tablet connected   $battTxt", 13f, Pal.TEXT).apply {
                background = rounded(Pal.SURFACE, 999)
                setPadding(dp(14), dp(8), dp(14), dp(8))
            })
        }

        val search = EditText(this).apply {
            hint = "Search videos"
            setText(query)
            setTextColor(Pal.TEXT)
            setHintTextColor(Pal.MUTED)
            textSize = 15f
            isSingleLine = true
            background = rounded(Pal.SURFACE, 12, Pal.BORDER)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            minHeight = dp(46)
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString() ?: ""
                fillResults()
            }
        })
        box.addView(search)
        val rb = vbox(18)
        resultsBox = rb
        box.addView(rb)
        fillResults()
    }

    private fun fillResults() {
        val rb = resultsBox ?: return
        rb.removeAllViews()
        val all = videos()
        val half = (resources.displayMetrics.widthPixels - dp(36) - dp(12)) / 2
        if (all.isEmpty()) {
            rb.addView(text("No videos on the tablet yet. Copy video files onto its SD card and they'll appear here.", 15f, Pal.MUTED))
            return
        }
        if (query.isNotBlank()) {
            val q = query.trim().lowercase()
            val hits = all.filter { it.optString("title").lowercase().contains(q) || it.optString("folder").lowercase().contains(q) }
            rb.addView(h2(if (hits.isEmpty()) "No matches" else "Results"))
            rb.addView(grid(hits.map { videoTile(it, half, fmtMins(it.optLong("dur")), false) }, 2))
            return
        }
        val cont = all.filter { it.optLong("pos") > 0 }.sortedByDescending { it.optLong("last") }.take(10)
        if (cont.isNotEmpty()) {
            rb.addView(h2("Continue watching"))
            rb.addView(hRow(cont.map {
                val left = it.optLong("dur") - it.optLong("pos")
                videoTile(it, dp(160), if (left > 0) "${fmtMins(left)} left" else "", true)
            }))
        }
        val favs = all.filter { it.optBoolean("fav") }
        if (favs.isNotEmpty()) {
            rb.addView(h2("Favorites"))
            rb.addView(hRow(favs.map { videoTile(it, dp(120), "", false) }))
        }
        val head = hbox().apply { gravity = Gravity.BOTTOM }
        head.addView(h2("All videos"), lp(0, WRAP, 1f))
        head.addView(text("${all.size} videos", 12f, Pal.MUTED))
        rb.addView(head)
        rb.addView(grid(all.map { videoTile(it, half, fmtMins(it.optLong("dur")), false) }, 2))
        rb.addView(text("Tip: press and hold a video to choose its cover photo, favorite it, or add it to a playlist.", 12f, Pal.MUTED))
    }

    private fun videoMenu(v: JSONObject) {
        val fav = v.optBoolean("fav")
        val hasCover = v.optLong("cv") > 0
        val opts = ArrayList<String>()
        opts.add("Choose a cover photo")
        if (hasCover) opts.add("Remove cover (use a frame from the video)")
        opts.add(if (fav) "Remove from Favorites" else "Add to Favorites")
        opts.add("Add to a playlist…")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(v.optString("title"))
            .setItems(opts.toTypedArray()) { _, w ->
                when (opts[w]) {
                    "Choose a cover photo" -> pickCover(v.optLong("id"))
                    "Add to a playlist…" -> addToPlaylist(v.optLong("id"))
                    "Add to Favorites", "Remove from Favorites" -> Hub.send(msg("fav", "id" to v.optLong("id"), "on" to !fav))
                    else -> {
                        Hub.send(msg("cover", "id" to v.optLong("id"), "jpg" to ""))
                        Toast.makeText(this, "Cover removed", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    // ---------- Cover photos ----------

    private var coverFor = -1L

    /** Opens the phone's photo picker. No photo permission is needed for this. */
    private fun pickCover(id: Long) {
        coverFor = id
        val i = if (Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES)
        } else {
            Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, 42)
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't open your photos", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Simple photo picker result")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 42 || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val id = coverFor
        if (id < 0) return
        Toast.makeText(this, "Sending cover to the tablet…", Toast.LENGTH_SHORT).show()
        Thread {
            val jpg = coverJpeg(uri)
            Hub.main.post {
                if (jpg == null) {
                    Toast.makeText(this, "Couldn't read that photo", Toast.LENGTH_SHORT).show()
                } else {
                    Hub.send(msg("cover", "id" to id, "jpg" to jpg))
                    Toast.makeText(this, "Cover set", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    /** Crops the photo to a 16:9 cover and shrinks it so it travels quickly over Bluetooth. */
    private fun coverJpeg(uri: Uri): String? = try {
        val src: Bitmap? = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                var ss = 1
                while (info.size.width / (ss * 2) >= 960 && info.size.height / (ss * 2) >= 540) ss *= 2
                d.setTargetSampleSize(ss)
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val o = BitmapFactory.Options().apply { inSampleSize = 4 }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        }
        if (src == null) {
            null
        } else {
            val targetRatio = 16f / 9f
            var cw = src.width
            var ch = (cw / targetRatio).toInt()
            if (ch > src.height) {
                ch = src.height
                cw = (ch * targetRatio).toInt()
            }
            val x = (src.width - cw) / 2
            val y = (src.height - ch) / 2
            val cropped = Bitmap.createBitmap(src, x, y, cw, ch)
            val out = Bitmap.createScaledBitmap(cropped, 480, 270, true)
            val bos = ByteArrayOutputStream()
            out.compress(Bitmap.CompressFormat.JPEG, 82, bos)
            Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
        }
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun addToPlaylist(id: Long) {
        val pls = playlists("video")
        val names = pls.keyList()
        val opts = (names + "New playlist…").toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Add to playlist")
            .setItems(opts) { _, w ->
                if (w < names.size) {
                    val ids = (pls.optJSONArray(names[w])?.longs() ?: emptyList()).toMutableList()
                    if (!ids.contains(id)) ids.add(id)
                    Hub.send(msg("savePlaylist", "kind" to "video", "name" to names[w], "ids" to ids))
                    Toast.makeText(this, "Added to ${names[w]}", Toast.LENGTH_SHORT).show()
                } else {
                    askText("Name your playlist", "Car playlist") { n ->
                        Hub.send(msg("savePlaylist", "kind" to "video", "name" to n, "ids" to listOf(id)))
                    }
                }
            }
            .show()
    }

    private fun askText(title: String, start: String, onOk: (String) -> Unit) {
        val et = EditText(this).apply {
            setText(start)
            setSelection(start.length)
            isSingleLine = true
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setView(et)
            .setPositiveButton("OK") { _, _ ->
                val s = et.text.toString().trim()
                if (s.isNotEmpty()) onOk(s)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- Playlists ----------

    private fun playlistsScreen() {
        val box = page()
        box.addView(text("Playlists", 22f, Pal.TEXT, bold = true))

        box.addView(h2("Video playlists"))
        val vp = playlists("video")
        val vNames = vp.keyList()
        if (vNames.isEmpty()) box.addView(text("Make a \"Car playlist\" for long drives. Play it with Shuffle and Loop on and it never runs out.", 14f, Pal.MUTED))
        vNames.forEach { name ->
            val n = vp.optJSONArray(name)?.length() ?: 0
            val c = card()
            c.addView(text(name, 16f, Pal.TEXT, bold = true))
            c.addView(text("$n videos", 13f, Pal.MUTED))
            val row1 = hbox(8)
            row1.addView(button("Play") {
                Hub.send(msg("playList", "name" to name, "shuffle" to false, "loop" to "all"))
                switchTab("now")
            }, lp(0, WRAP, 1f))
            row1.addView(button("Shuffle forever", filled = false) {
                Hub.send(msg("playList", "name" to name, "shuffle" to true, "loop" to "all"))
                switchTab("now")
            }, lp(0, WRAP, 1f))
            c.addView(row1)
            val row2 = hbox(8)
            row2.addView(chip("Edit", false) { editPlaylist("video", name) }, lp(0, WRAP, 1f))
            row2.addView(chip("Delete", false) { confirmDelete("video", name) }, lp(0, WRAP, 1f))
            c.addView(row2)
            box.addView(c)
        }
        box.addView(button("New video playlist", filled = false) { editPlaylist("video", null) })

        box.addView(h2("Music playlists (for slideshows)"))
        val mp = playlists("music")
        val mNames = mp.keyList()
        if (mNames.isEmpty()) box.addView(text("Music comes from song files (like MP3s) on the tablet's SD card.", 14f, Pal.MUTED))
        mNames.forEach { name ->
            val n = mp.optJSONArray(name)?.length() ?: 0
            val c = card()
            c.addView(text(name, 16f, Pal.TEXT, bold = true))
            c.addView(text("$n songs", 13f, Pal.MUTED))
            val row = hbox(8)
            row.addView(chip("Edit", false) { editPlaylist("music", name) }, lp(0, WRAP, 1f))
            row.addView(chip("Delete", false) { confirmDelete("music", name) }, lp(0, WRAP, 1f))
            c.addView(row)
            box.addView(c)
        }
        box.addView(button("New music playlist", filled = false) { editPlaylist("music", null) })
    }

    private fun editPlaylist(kind: String, name: String?) {
        val items = (if (kind == "video") videos() else songs()).sortedBy { it.optString("title").lowercase() }
        if (items.isEmpty()) {
            Toast.makeText(this, if (kind == "video") "No videos on the tablet yet." else "No music on the tablet yet.", Toast.LENGTH_LONG).show()
            return
        }
        val existing = if (name != null) playlists(kind).optJSONArray(name)?.longs() ?: emptyList() else emptyList()
        val pick: (String) -> Unit = { n ->
            val titles = items.map { it.optString("title") }.toTypedArray()
            val checked = BooleanArray(items.size) { existing.contains(items[it].optLong("id")) }
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(n)
                .setMultiChoiceItems(titles, checked) { _, w, isChecked -> checked[w] = isChecked }
                .setPositiveButton("Save") { _, _ ->
                    val ids = items.indices.filter { checked[it] }.map { items[it].optLong("id") }
                    Hub.send(msg("savePlaylist", "kind" to kind, "name" to n, "ids" to ids))
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        if (name == null) askText("Name your playlist", if (kind == "video") "Car playlist" else "Road trip songs", pick) else pick(name)
    }

    private fun confirmDelete(kind: String, name: String) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Delete \"$name\"?")
            .setMessage("The videos and songs stay on the tablet. Only the playlist is removed.")
            .setPositiveButton("Delete") { _, _ -> Hub.send(msg("delPlaylist", "kind" to kind, "name" to name)) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- Calm ----------

    private fun calmScreen() {
        val box = page()
        box.addView(text("Calm", 22f, Pal.TEXT, bold = true))

        val noise = card()
        noise.addView(h2("White noise"))
        noise.addView(chips(
            listOf("white" to "White", "pink" to "Pink", "brown" to "Brown", "rain" to "Rain", "ocean" to "Ocean", "fan" to "Fan"),
            cSound, 3
        ) { cSound = it; render() })
        noise.addView(text("Stop after", 12f, Pal.MUTED))
        noise.addView(chips(listOf("30" to "30 min", "60" to "1 hr", "120" to "2 hr", "0" to "Never"), cMins.toString(), 4) {
            cMins = it.toInt(); render()
        })
        noise.addView(text("Tablet screen", 12f, Pal.MUTED))
        noise.addView(chips(listOf("dark" to "Dark", "light" to "Night light", "photos" to "Photos"), cScreen, 3) {
            cScreen = it; render()
        })
        noise.addView(button("Play on tablet") {
            Hub.send(msg("noise", "sound" to cSound, "mins" to cMins, "screen" to cScreen, "album" to sAlbum))
            switchTab("now")
        })
        box.addView(noise)

        val slides = card()
        slides.addView(h2("Photo slideshow"))
        val albums = Hub.lib?.optJSONArray("albums")?.objs() ?: emptyList()
        if (albums.isEmpty()) {
            slides.addView(text("No photos found on the tablet yet.", 14f, Pal.MUTED))
        } else {
            if (sAlbum.isEmpty() || albums.none { it.optString("name") == sAlbum }) sAlbum = albums[0].optString("name")
            slides.addView(text("Album", 12f, Pal.MUTED))
            slides.addView(chips(albums.map { it.optString("name") to "${it.optString("name")} (${it.optInt("count")})" }, sAlbum, 2) {
                sAlbum = it; render()
            })
        }
        slides.addView(text("Change photo every", 12f, Pal.MUTED))
        slides.addView(chips(listOf("5" to "5 s", "10" to "10 s", "20" to "20 s"), sSecs.toString(), 3) {
            sSecs = it.toInt(); render()
        })
        slides.addView(text("Sound", 12f, Pal.MUTED))
        slides.addView(chips(listOf("off" to "Off", "noise" to "White noise", "music" to "My music"), sSound, 3) {
            sSound = it; render()
        })
        if (sSound == "music") {
            val names = playlists("music").keyList()
            if (names.isEmpty()) {
                slides.addView(text("Make a music playlist in the Playlists tab first.", 13f, Pal.MUTED))
            } else {
                if (sMusic.isEmpty() || !names.contains(sMusic)) sMusic = names[0]
                slides.addView(chips(names.map { it to it }, sMusic, 2) { sMusic = it; render() })
            }
        }
        if (sSound == "noise") slides.addView(text("Uses the sound picked above (${cSound.replaceFirstChar { it.uppercase() }}).", 13f, Pal.MUTED))
        slides.addView(button("Start slideshow", filled = false) {
            Hub.send(msg("slides", "album" to sAlbum, "secs" to sSecs, "sound" to sSound, "music" to sMusic, "noiseSound" to cSound))
            switchTab("now")
        })
        box.addView(slides)
    }

    // ---------- Now Playing ----------

    private fun nowScreen() {
        val box = page()
        val st = Hub.state
        val mode = st?.optString("mode") ?: "idle"
        npMode = mode
        box.addView(text("Now Playing", 22f, Pal.TEXT, bold = true))
        if (mode == "idle" || st == null) {
            box.addView(text("Nothing is playing. Pick a video in Library, or start white noise or a slideshow in Calm.", 15f, Pal.MUTED))
            addStatusCards(box)
            return
        }
        if (mode == "video") {
            val w = resources.displayMetrics.widthPixels - dp(36)
            val art = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val frame = FrameLayout(this).apply {
                background = rounded(Pal.tile(st.optLong("id")), 16)
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
            }
            frame.addView(art, FrameLayout.LayoutParams(MATCH, MATCH))
            npArt = art
            box.addView(frame, LinearLayout.LayoutParams(w, w * 9 / 16))
        }
        val t = text("", 22f, Pal.TEXT, bold = true)
        val s = text("", 13f, Pal.MUTED)
        npTitle = t
        npSub = s
        box.addView(vbox(2).apply { addView(t); addView(s) })

        if (mode == "video") {
            val seek = SeekBar(this).apply { calm() }
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) npPos?.text = fmtTime(p * 1000L)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { dragging = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    dragging = false
                    Hub.send(msg("seek", "ms" to (sb?.progress ?: 0) * 1000L))
                }
            })
            npSeek = seek
            box.addView(seek)
            val times = hbox()
            val pos = text("0:00", 12f, Pal.MUTED)
            val dur = text("0:00", 12f, Pal.MUTED)
            npPos = pos
            npDur = dur
            times.addView(pos, lp(0, WRAP, 1f))
            times.addView(dur)
            box.addView(times)

            val controls = hbox().apply { gravity = Gravity.CENTER_VERTICAL }
            fun spacer() = View(this)
            controls.addView(chip("−10", false) { Hub.send(msg("cmd", "c" to "back")) }.apply { contentDescription = "Back 10 seconds" }, LinearLayout.LayoutParams(dp(56), dp(48)))
            controls.addView(spacer(), lp(0, 1, 1f))
            controls.addView(roundIcon(R.drawable.ic_prev, 48, false) { Hub.send(msg("cmd", "c" to "prev")) }.apply { contentDescription = "Previous" }, LinearLayout.LayoutParams(dp(48), dp(48)))
            controls.addView(spacer(), lp(0, 1, 1f))
            val play = roundIcon(R.drawable.ic_pause, 76, true) { Hub.send(msg("cmd", "c" to "toggle")) }
            npPlay = play
            controls.addView(play, LinearLayout.LayoutParams(dp(76), dp(76)))
            controls.addView(spacer(), lp(0, 1, 1f))
            controls.addView(roundIcon(R.drawable.ic_next, 48, false) { Hub.send(msg("cmd", "c" to "next")) }.apply { contentDescription = "Next" }, LinearLayout.LayoutParams(dp(48), dp(48)))
            controls.addView(spacer(), lp(0, 1, 1f))
            controls.addView(chip("+10", false) { Hub.send(msg("cmd", "c" to "fwd")) }.apply { contentDescription = "Forward 10 seconds" }, LinearLayout.LayoutParams(dp(56), dp(48)))
            box.addView(controls)
        } else {
            val row = hbox(10)
            if (mode == "slides") {
                row.addView(button("Next photo", filled = false) { Hub.send(msg("cmd", "c" to "next")) }, lp(0, WRAP, 1f))
                val play = roundIcon(R.drawable.ic_pause, 48, true) { Hub.send(msg("cmd", "c" to "toggle")) }
                play.contentDescription = "Play or pause music"
                npPlay = play
                row.addView(play, LinearLayout.LayoutParams(dp(48), dp(48)))
            }
            box.addView(row)
        }

        // Volume, capped by the tablet's limit
        val volRow = hbox(10).apply { gravity = Gravity.CENTER_VERTICAL }
        volRow.addView(text("Volume", 13f, Pal.MUTED))
        val vol = SeekBar(this).apply { calm(); contentDescription = "Tablet volume" }
        vol.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(sb: SeekBar?) { dragging = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                dragging = false
                Hub.send(msg("vol", "v" to (sb?.progress ?: 0)))
            }
        })
        npVol = vol
        volRow.addView(vol, lp(0, WRAP, 1f))
        val vmax = text("", 12f, Pal.MUTED)
        npVolMax = vmax
        volRow.addView(vmax)
        box.addView(volRow)

        if (mode == "video") {
            val modes = hbox(10)
            npModes = modes
            box.addView(modes)
        }
        addStatusCards(box)
        if (mode == "video") {
            val nx = vbox(8)
            npNext = nx
            box.addView(nx)
        }
        box.addView(button("Stop", filled = false) { Hub.send(msg("cmd", "c" to "stop")) })
        updateNow()
    }

    private fun addStatusCards(box: LinearLayout) {
        val row = hbox(10)
        val c1 = card(2)
        c1.addView(text("Tablet battery", 12f, Pal.MUTED))
        val b = text("–", 15f, Pal.TEXT, bold = true)
        npBatt = b
        c1.addView(b)
        val c2 = card(2)
        c2.addView(text("Tablet temperature", 12f, Pal.MUTED))
        val tt = text("–", 15f, Pal.GOOD, bold = true)
        npTemp = tt
        c2.addView(tt)
        row.addView(c1, lp(0, WRAP, 1f))
        row.addView(c2, lp(0, WRAP, 1f))
        box.addView(row)
        updateStatusCards()
    }

    private fun updateStatusCards() {
        val st = Hub.state ?: return
        val b = st.optInt("batt", -1)
        npBatt?.text = if (b >= 0) "$b%" + (if (st.optBoolean("charging")) " · charging" else "") else "–"
        val hot = st.optBoolean("hot")
        npTemp?.text = if (hot) "Hot: check the tablet" else "Normal"
        npTemp?.setTextColor(if (hot) Pal.WARN else Pal.GOOD)
    }

    private fun updateNow() {
        val st = Hub.state ?: return
        val mode = st.optString("mode")
        npTitle?.text = st.optString("title")
        npSub?.text = when (mode) {
            "video" -> st.optString("queue").ifEmpty { "Playing" }
            "noise" -> {
                val left = st.optLong("noiseLeft")
                if (left > 0) "Stops in ${fmtMins(left)}" else "Plays until you stop it"
            }
            "slides" -> if (st.optBoolean("playing")) "With music" else "Slideshow"
            else -> ""
        }
        npArt?.let { Hub.bindThumb(it, st.optLong("id")) }
        val dur = st.optLong("dur")
        val pos = st.optLong("pos")
        if (!dragging) {
            npSeek?.max = (dur / 1000).toInt().coerceAtLeast(1)
            npSeek?.progress = (pos / 1000).toInt()
            npPos?.text = fmtTime(pos)
        }
        npDur?.text = fmtTime(dur)
        val playing = st.optBoolean("playing")
        npPlay?.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        npPlay?.contentDescription = if (playing) "Pause" else "Play"
        val cap = st.optInt("cap", 60)
        if (!dragging) {
            npVol?.max = cap
            npVol?.progress = st.optInt("vol").coerceAtMost(cap)
        }
        npVolMax?.text = "Max $cap%"

        npModes?.let { m ->
            m.removeAllViews()
            val sh = st.optBoolean("shuffle")
            m.addView(chip(if (sh) "Shuffle on" else "Shuffle off", sh) {
                Hub.send(msg("mode", "shuffle" to !sh))
            }, lp(0, WRAP, 1f))
            val loop = st.optString("loop", "all")
            val nextLoop = when (loop) { "all" -> "one"; "one" -> "off"; else -> "all" }
            val label = when (loop) { "all" -> "Loop playlist"; "one" -> "Loop this video"; else -> "Loop off" }
            m.addView(chip(label, loop != "off") { Hub.send(msg("mode", "loop" to nextLoop)) }, lp(0, WRAP, 1f))
        }
        updateStatusCards()

        npNext?.let { nx ->
            nx.removeAllViews()
            val up = st.optJSONArray("upNext")?.objs() ?: emptyList()
            if (st.optBoolean("shuffle")) {
                nx.addView(h2("Up next"))
                nx.addView(text("Shuffle is on, so the next video is a surprise.", 13f, Pal.MUTED))
            } else if (up.isNotEmpty()) {
                nx.addView(h2("Up next"))
                up.forEach { u ->
                    val row = hbox(12).apply { gravity = Gravity.CENTER_VERTICAL }
                    row.addView(thumb(u.optLong("id"), dp(56), dp(32)))
                    row.addView(text(u.optString("title"), 14f, Pal.TEXT, lines = 1), lp(0, WRAP, 1f))
                    row.addView(text(fmtMins(u.optLong("dur")), 12f, Pal.MUTED))
                    nx.addView(row)
                }
            }
        }
    }

    private fun updateMini() {
        val st = Hub.state
        val mode = st?.optString("mode") ?: "idle"
        if (st == null || mode == "idle" || tab == "now" || !Hub.connected) {
            mini.visibility = View.GONE
            return
        }
        mini.visibility = View.VISIBLE
        miniThumb.background = rounded(if (mode == "video") Pal.tile(st.optLong("id")) else Pal.SURFACE, 6)
        if (mode == "video") Hub.bindThumb(miniThumb, st.optLong("id")) else miniThumb.setImageDrawable(null)
        miniTitle.text = st.optString("title")
        miniSub.text = when (mode) {
            "video" -> st.optString("queue")
            "noise" -> "White noise"
            else -> "Slideshow"
        }
        val playing = st.optBoolean("playing")
        miniBtn.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        miniBtn.contentDescription = if (playing) "Pause" else "Play"
    }

    // ---------- Settings ----------

    private fun settingsScreen() {
        val box = page()
        box.addView(text("Settings", 22f, Pal.TEXT, bold = true))

        val t = card()
        t.addView(h2("Tablet"))
        t.addView(text(Hub.tabletName.ifEmpty { "Tablet" } + " · " + if (Hub.connected) "connected" else "not connected", 14f, Pal.MUTED))
        t.addView(button("Choose a different tablet", filled = false) {
            getSharedPreferences("bbr", Context.MODE_PRIVATE).edit().remove("tablet").apply()
            RemoteService.quit(this)
            Hub.lib = null
            Hub.state = null
            tab = "library"
            Hub.main.postDelayed({ render() }, 300)
        })
        box.addView(t)

        val v = card()
        v.addView(h2("Volume limit"))
        val cap = Hub.state?.optInt("cap", 60) ?: 60
        val capLabel = text("The tablet will never go louder than $cap%.", 14f, Pal.MUTED)
        v.addView(capLabel)
        val sb = SeekBar(this).apply {
            calm()
            max = 90
            progress = cap - 10
            contentDescription = "Volume limit"
        }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                capLabel.text = "The tablet will never go louder than ${p + 10}%."
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {
                Hub.send(msg("settings", "cap" to ((s?.progress ?: 50) + 10)))
            }
        })
        v.addView(sb)
        box.addView(v)

        val k = card()
        k.addView(h2("Kid lock"))
        val pinned = Hub.state?.optBoolean("kiosk", true) ?: true
        k.addView(text(
            if (pinned) "The tablet is pinned to Backseat Buddy. Unpin it when you need to use the tablet yourself."
            else "The tablet is unpinned. Pin it again before handing it back.",
            14f, Pal.MUTED
        ))
        k.addView(button(if (pinned) "Unpin the tablet" else "Pin the tablet again", filled = false) {
            Hub.send(msg(if (pinned) "exitKiosk" else "kiosk"))
        })
        k.addView(button("Change the tablet's PIN", filled = false) {
            askText("New PIN (at least 4 digits)", "") { p ->
                if (p.length >= 4 && p.all { it.isDigit() }) {
                    Hub.send(msg("settings", "newPin" to p))
                    Toast.makeText(this, "PIN changed", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Use at least 4 digits", Toast.LENGTH_SHORT).show()
                }
            }
        })
        box.addView(k)

        box.addView(text("Backseat Buddy Remote stays connected in the background so you can use your phone normally. Calls, music and your car's Bluetooth work as usual.", 13f, Pal.MUTED))
        box.addView(button("Turn off the remote on this phone", filled = false) {
            RemoteService.quit(this)
        })
    }
}
