package com.backseatbuddy.tablet

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * Makes calming noise on the fly, so no sound files are needed.
 * Sounds: white, pink, brown, rain, ocean, fan. Fades in and out gently.
 */
class NoisePlayer(private val sound: String) {
    @Volatile
    private var running = false

    fun start() {
        if (running) return
        running = true
        thread(name = "noise", isDaemon = true) { play() }
    }

    fun stop() {
        running = false
    }

    private fun play() {
        val rate = 44100
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(max(minBuf, rate))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            running = false
            return
        }
        track.play()

        val buf = ShortArray(2048)
        val rnd = Random(System.nanoTime())
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0; var b3 = 0.0; var b4 = 0.0; var b5 = 0.0; var b6 = 0.0
        var brown = 0.0
        var hp = 0.0
        var fanLp = 0.0
        var drop = 0.0
        var level = 0.0
        var t = 0L
        val fadeIn = 1.0 / (rate * 2.0)
        val fadeOut = 1.0 / (rate * 0.6)

        while (running || level > 0.002) {
            for (i in buf.indices) {
                val w = rnd.nextDouble() * 2.0 - 1.0
                b0 = 0.99886 * b0 + w * 0.0555179
                b1 = 0.99332 * b1 + w * 0.0750759
                b2 = 0.96900 * b2 + w * 0.1538520
                b3 = 0.86650 * b3 + w * 0.3104856
                b4 = 0.55000 * b4 + w * 0.5329522
                b5 = -0.7616 * b5 - w * 0.0168980
                val pink = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362) * 0.11
                b6 = w * 0.115926
                brown = (brown + 0.02 * w) / 1.02
                val br = brown * 3.5

                val s = when (sound) {
                    "white" -> w * 0.3
                    "pink" -> pink
                    "brown" -> br
                    "rain" -> {
                        if (rnd.nextDouble() < 0.0005) drop = 0.5 * rnd.nextDouble()
                        drop *= 0.996
                        hp += 0.25 * (w - hp)
                        pink * 0.55 + (w - hp) * 0.2 + drop * w
                    }
                    "ocean" -> {
                        val period = rate * 9L
                        val ph = (t % period).toDouble() / period
                        val swell = 0.5 - 0.5 * cos(2.0 * PI * ph)
                        br * (0.2 + 0.8 * swell * swell)
                    }
                    else -> { // fan
                        fanLp += 0.06 * (br - fanLp)
                        fanLp * 1.5 + 0.015 * sin(2.0 * PI * 100.0 * t / rate)
                    }
                }
                level += if (running) (1.0 - level) * fadeIn else -level * fadeOut
                if (level < 0) level = 0.0
                t++
                buf[i] = (s.coerceIn(-1.0, 1.0) * level * 0.85 * 32767).toInt().toShort()
            }
            track.write(buf, 0, buf.size)
        }
        try {
            track.stop()
        } catch (e: Exception) {
        }
        track.release()
    }
}
