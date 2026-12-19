package com.backseatbuddy.phone

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import com.backseatbuddy.common.BtLink
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Shared state between the remote screen and the background connection. */
object Hub {
    val main = Handler(Looper.getMainLooper())

    @Volatile
    var link: BtLink? = null

    /** idle, connecting, waiting, off, connected, needpin, badpin */
    @Volatile
    var status = "idle"

    @Volatile
    var tabletName = ""

    @Volatile
    var lib: JSONObject? = null

    @Volatile
    var state: JSONObject? = null

    val thumbs = ConcurrentHashMap<Long, Bitmap>()
    /** Cover version of each loaded thumbnail, so a new cover replaces the old picture. */
    val thumbVer = ConcurrentHashMap<Long, Long>()
    private val thumbViews = HashMap<Long, MutableList<WeakReference<ImageView>>>()
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

    fun listen(f: (String) -> Unit) {
        listeners.add(f)
    }

    fun unlisten(f: (String) -> Unit) {
        listeners.remove(f)
    }

    /** Tells the screen something changed: status, lib or state. Always on the main thread. */
    fun emit(kind: String) {
        main.post { listeners.forEach { it(kind) } }
    }

    fun send(o: JSONObject) {
        link?.send(o)
    }

    val connected: Boolean get() = status == "connected"

    /** Main thread only. */
    fun bindThumb(iv: ImageView, id: Long) {
        val b = thumbs[id]
        if (b != null) {
            iv.setImageBitmap(b)
        } else {
            iv.setImageDrawable(null)
            thumbViews.getOrPut(id) { ArrayList() }.add(WeakReference(iv))
        }
    }

    /** Main thread only. */
    fun gotThumb(id: Long, b: Bitmap) {
        thumbs[id] = b
        thumbViews.remove(id)?.forEach { it.get()?.setImageBitmap(b) }
    }
}
