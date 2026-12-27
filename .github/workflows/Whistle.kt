package com.example.aeroplane

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Wind whistle made in code: filtered noise whose pitch rises and falls. */
fun playWhistle() {
    val rate = 44100
    val samples = ShortArray((rate * 1.3).toInt())
    var low = 0.0
    var band = 0.0
    for (i in samples.indices) {
        val t = i.toDouble() / samples.size
        val swell = sin(PI * t)
        val freq = 600 + 1600 * swell
        val f = 2 * sin(PI * freq / rate)
        low += f * band
        val high = (Random.nextDouble() * 2 - 1) - low - band / 18
        band += f * high
        samples[i] = (band * swell * 2500).coerceIn(-32767.0, 32767.0).toInt().toShort()
    }
    val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
        )
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(samples.size * 2)
        .build()
    track.write(samples, 0, samples.size)
    track.play()
    Handler(Looper.getMainLooper()).postDelayed({ track.release() }, 1600)
}
