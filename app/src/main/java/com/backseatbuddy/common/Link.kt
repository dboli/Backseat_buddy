package com.backseatbuddy.common

import android.bluetooth.BluetoothSocket
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.concurrent.thread

object Proto {
    /** Both apps use this ID to find each other over Bluetooth. */
    val ID: UUID = UUID.fromString("6f1b2c3d-8a9e-4b5c-9d0e-1f2a3b4c5d6e")
}

/** Builds one message. Lists become JSON arrays. */
fun msg(t: String, vararg kv: Pair<String, Any?>): JSONObject {
    val o = JSONObject()
    o.put("t", t)
    for ((k, v) in kv) {
        val value: Any? = if (v is Collection<*>) JSONArray(v) else v
        o.put(k, value)
    }
    return o
}

fun JSONArray.longs(): List<Long> = (0 until length()).map { optLong(it) }
fun JSONArray.objs(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONObject.keyList(): List<String> {
    val out = ArrayList<String>()
    val it = keys()
    while (it.hasNext()) out.add(it.next())
    return out
}

/**
 * One Bluetooth connection. Messages are single lines of JSON.
 * Reading happens on its own thread; sending happens on a queue so the screen never waits.
 */
class BtLink(
    private val socket: BluetoothSocket,
    private val onMsg: (BtLink, JSONObject) -> Unit,
    private val onClose: (BtLink) -> Unit
) {
    private val out = BufferedWriter(OutputStreamWriter(socket.outputStream, Charsets.UTF_8))
    private val sender = Executors.newSingleThreadExecutor()

    @Volatile
    var open = true
        private set

    val address: String = try {
        socket.remoteDevice.address ?: ""
    } catch (e: SecurityException) {
        ""
    }

    fun start() {
        thread(name = "bt-read", isDaemon = true) {
            try {
                val r = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
                while (open) {
                    val line = r.readLine() ?: break
                    if (line.isBlank()) continue
                    val o = try {
                        JSONObject(line)
                    } catch (e: Exception) {
                        null
                    } ?: continue
                    onMsg(this, o)
                }
            } catch (e: IOException) {
                // connection dropped
            }
            close()
        }
    }

    fun send(o: JSONObject) {
        if (!open) return
        val line = o.toString()
        try {
            sender.execute {
                try {
                    out.write(line)
                    out.write("\n")
                    out.flush()
                } catch (e: IOException) {
                    close()
                }
            }
        } catch (e: Exception) {
            // queue already shut down
        }
    }

    fun close() {
        if (!open) return
        open = false
        try {
            socket.close()
        } catch (e: IOException) {
        }
        sender.shutdown()
        onClose(this)
    }
}
