package com.backseatbuddy.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.util.Base64
import com.backseatbuddy.R
import com.backseatbuddy.common.BtLink
import com.backseatbuddy.common.Proto
import com.backseatbuddy.common.msg
import com.backseatbuddy.common.objs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Keeps the Bluetooth link to the tablet open while you use your phone normally,
 * reconnects by itself, and shows a simple notification with Play/Pause and Next.
 * It is a plain notification (not a media player), so your car's buttons and music app aren't affected.
 */
class RemoteService : Service() {
    companion object {
        private const val CHANNEL = "remote"
        private const val NOTE_ID = 7

        fun connect(ctx: Context, address: String) {
            ctx.getSharedPreferences("bbr", Context.MODE_PRIVATE).edit().putString("tablet", address).apply()
            ctx.startForegroundService(Intent(ctx, RemoteService::class.java).setAction("connect"))
        }

        fun ensureRunning(ctx: Context) {
            if (ctx.getSharedPreferences("bbr", Context.MODE_PRIVATE).getString("tablet", null) == null) return
            ctx.startForegroundService(Intent(ctx, RemoteService::class.java).setAction("ensure"))
        }

        fun quit(ctx: Context) {
            ctx.startService(Intent(ctx, RemoteService::class.java).setAction("quit"))
        }
    }

    @Volatile
    private var want = false
    private var worker: Thread? = null
    private var lastNote = ""
    private val io = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL, "Tablet remote", NotificationManager.IMPORTANCE_LOW)
        ch.setShowBadge(false)
        ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        nm.createNotificationChannel(ch)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!goForeground()) {
            stopSelf()
            return Service.START_NOT_STICKY
        }
        when (intent?.action) {
            "quit" -> {
                want = false
                Hub.link?.close()
                Hub.link = null
                setStatus("idle")
                stopForeground(Service.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return Service.START_NOT_STICKY
            }
            "toggle" -> Hub.send(msg("cmd", "c" to "toggle"))
            "next" -> Hub.send(msg("cmd", "c" to "next"))
            "connect" -> {
                want = true
                Hub.link?.close()
                Hub.link = null
                Hub.lib = null
                Hub.state = null
                ensureWorker()
            }
            else -> {
                want = true
                ensureWorker()
            }
        }
        return Service.START_STICKY
    }

    private fun goForeground(): Boolean = try {
        val n = buildNote()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTE_ID, n)
        }
        true
    } catch (e: Exception) {
        false
    }

    private fun svc(action: String): PendingIntent = PendingIntent.getService(
        this, action.hashCode(),
        Intent(this, RemoteService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNote(): Notification {
        val st = Hub.state
        val playing = st?.optBoolean("playing") == true
        val title = when (Hub.status) {
            "connected" -> st?.optString("title")?.ifEmpty { null } ?: "Tablet connected"
            "connecting" -> "Connecting to the tablet…"
            "needpin", "badpin" -> "Enter the tablet's PIN in the app"
            else -> "Looking for the tablet…"
        }
        val body = when {
            Hub.status != "connected" -> "Backseat Buddy Remote"
            st?.optString("mode") == "idle" -> "Nothing playing"
            playing -> "Playing on the back-seat tablet"
            else -> "Paused"
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, RemoteActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        if (Hub.status == "connected" && st?.optString("mode") != "idle") {
            b.addAction(Notification.Action.Builder(null as Icon?, if (playing) "Pause" else "Play", svc("toggle")).build())
            b.addAction(Notification.Action.Builder(null as Icon?, "Next", svc("next")).build())
        }
        return b.build()
    }

    private fun updateNote() {
        val st = Hub.state
        val key = Hub.status + "|" + (st?.optString("title") ?: "") + "|" + (st?.optBoolean("playing") ?: false) + "|" + (st?.optString("mode") ?: "")
        if (key == lastNote) return
        lastNote = key
        try {
            getSystemService(NotificationManager::class.java).notify(NOTE_ID, buildNote())
        } catch (e: Exception) {
        }
    }

    private fun setStatus(s: String) {
        if (Hub.status == s) return
        Hub.status = s
        Hub.emit("status")
        Hub.main.post { updateNote() }
    }

    private fun ensureWorker() {
        if (worker?.isAlive == true) return
        worker = thread(name = "bb-connect", isDaemon = true) {
            while (want) {
                val current = Hub.link
                if (current != null && current.open) {
                    nap(1000)
                    continue
                }
                val addr = getSharedPreferences("bbr", Context.MODE_PRIVATE).getString("tablet", null)
                if (addr == null) {
                    nap(2000)
                    continue
                }
                if (Hub.status != "needpin" && Hub.status != "badpin") setStatus("connecting")
                try {
                    val ad = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                    if (ad == null || !ad.isEnabled) {
                        setStatus("off")
                        nap(5000)
                        continue
                    }
                    val dev = ad.getRemoteDevice(addr)
                    Hub.tabletName = dev.name ?: "Tablet"
                    val sock = dev.createInsecureRfcommSocketToServiceRecord(Proto.ID)
                    sock.connect()
                    val link = BtLink(sock, { _, o -> onMsg(o) }, { _ -> if (want) setStatus("waiting") })
                    Hub.link = link
                    link.start()
                    link.send(msg("hello"))
                } catch (e: SecurityException) {
                    setStatus("off")
                    nap(5000)
                } catch (e: IOException) {
                    setStatus("waiting")
                    nap(5000)
                } catch (e: IllegalArgumentException) {
                    setStatus("waiting")
                    nap(5000)
                }
            }
        }
    }

    private fun nap(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
        }
    }

    private fun onMsg(o: JSONObject) {
        when (o.optString("t")) {
            "auth" -> {
                if (o.optBoolean("ok")) {
                    setStatus("connected")
                    Hub.send(msg("lib"))
                } else {
                    setStatus(o.optString("reason", "needpin"))
                }
            }
            "lib" -> {
                Hub.lib = o
                Hub.emit("lib")
                loadThumbs(o)
            }
            "thumb" -> {
                val id = o.optLong("id")
                val cv = o.optLong("cv", 0L)
                val bytes = try {
                    Base64.decode(o.optString("jpg"), Base64.DEFAULT)
                } catch (e: Exception) {
                    return
                }
                val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
                io.execute {
                    try {
                        File(thumbDir(), "${id}_$cv.jpg").writeBytes(bytes)
                    } catch (e: IOException) {
                    }
                }
                Hub.thumbVer[id] = cv
                Hub.main.post { Hub.gotThumb(id, b) }
            }
            "state" -> {
                Hub.state = o
                Hub.emit("state")
                Hub.main.post { updateNote() }
            }
        }
    }

    private fun thumbDir(): File = File(filesDir, "thumbs").apply { mkdirs() }

    private fun loadThumbs(lib: JSONObject) {
        val vids = lib.optJSONArray("videos")?.objs() ?: return
        io.execute {
            val missing = ArrayList<Long>()
            for (v in vids) {
                val id = v.optLong("id")
                val cv = v.optLong("cv", 0L)
                if (Hub.thumbs.containsKey(id) && Hub.thumbVer[id] == cv) continue
                val f = File(thumbDir(), "${id}_$cv.jpg")
                val b = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
                if (b != null) {
                    Hub.thumbVer[id] = cv
                    Hub.main.post { Hub.gotThumb(id, b) }
                } else {
                    missing.add(id)
                }
            }
            missing.chunked(40).forEach { Hub.send(msg("thumbs", "ids" to JSONArray(it))) }
        }
    }

    override fun onDestroy() {
        want = false
        io.shutdown()
        super.onDestroy()
    }
}
