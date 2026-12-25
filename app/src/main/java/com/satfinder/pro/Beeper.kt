package com.satfinder.pro

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/** طنين: كلما زادت الجودة ارتفعت النغمة وتسارعت. */
@Composable
fun SignalBeeper(quality: Int, enabled: Boolean) {
    val q by rememberUpdatedState(quality)
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(enabled, owner) {
        if (!enabled) return@LaunchedEffect
        // يتوقف تلقائياً عند خروج التطبيق للخلفية
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val level = q
                if (level <= 10) { delay(200); continue }
                val track = runCatching { tone(400 + level * 12) }.getOrNull()
                try {
                    track?.play()
                    delay(90)
                } finally {
                    track?.release()
                }
                delay((800L - level * 7).coerceAtLeast(60L))
            }
        }
    }
}

private fun tone(hz: Int): AudioTrack {
    val rate = 22050
    val n = rate * 70 / 1000
    val data = ShortArray(n) { i ->
        val fade = minOf(1.0, i / 150.0, (n - i) / 150.0) // يمنع الطقطقة
        (sin(2 * PI * hz * i / rate) * fade * 12000).toInt().toShort()
    }
    return AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(n * 2)
        .build()
        .also { it.write(data, 0, n) }
}
