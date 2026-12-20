package com.miracast.app

import android.media.AudioManager
import android.media.ToneGenerator

/** Short feedback sounds for taps, success and errors. */
object Sound {
    enum class Kind { TAP, SUCCESS, ERROR }

    private val generator by lazy { ToneGenerator(AudioManager.STREAM_MUSIC, 60) }

    fun play(kind: Kind) {
        val tone = when (kind) {
            Kind.TAP -> ToneGenerator.TONE_PROP_BEEP
            Kind.SUCCESS -> ToneGenerator.TONE_PROP_ACK
            Kind.ERROR -> ToneGenerator.TONE_PROP_NACK
        }
        runCatching { generator.startTone(tone, 150) }
    }
}
