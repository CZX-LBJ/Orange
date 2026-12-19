// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.*
import com.wangzan101.mika.voice.cascade.UtteranceDetector
import java.io.Closeable

/** The wake detector only emits the configured phrases. It never produces an ambient transcript. */
internal class KeywordGate(assets: AssetManager) : Closeable {
    private val spotter = KeywordSpotter(assets, KeywordSpotterConfig(
        featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = "orange-kws/encoder.onnx", decoder = "orange-kws/decoder.onnx",
                joiner = "orange-kws/joiner.onnx"),
            tokens = "orange-kws/tokens.txt", numThreads = 1),
        keywordsFile = "orange-kws/keywords.txt", keywordsScore = 1.25f, keywordsThreshold = 0.25f,
        numTrailingBlanks = 1,
    ))
    private val stream = spotter.createStream()
    fun push(frame: ShortArray): Boolean {
        stream.acceptWaveform(FloatArray(frame.size) { frame[it] / 32768f }, 16000)
        while (spotter.isReady(stream)) {
            spotter.decode(stream)
            if (spotter.getResult(stream).keyword.isNotBlank()) {
                reset()
                return true
            }
        }
        return false
    }
    fun reset() = spotter.reset(stream)
    override fun close() {
        stream.release()
        spotter.release()
    }
}

internal class SpeechFrames {
    // Keep the noise floor and enough pre-roll to hear the first part of a joined wake + command.
    private val vad = UtteranceDetector(silenceMs = 680, maxUtteranceMs = Int.MAX_VALUE,
        minSpeechMs = 80, minStart = 0.006f, minKeep = 0.003f, relativeKeep = 0.07f)
    private val samples = ShortArray(16000 * 14)
    private var used = 0
    var speaking = false
        private set
    fun push(frame: ShortArray, emit: (ShortArray, Boolean) -> Unit) {
        val signal = vad.push(frame)
        if (signal == UtteranceDetector.Signal.None) return
        val pcm = if (signal == UtteranceDetector.Signal.Start) vad.takePreroll() else frame
        speaking = true
        if (used + pcm.size > samples.size) {
            emit(samples.copyOf(used), false)
            used = 0
        }
        pcm.copyInto(samples, used)
        used += pcm.size
        if (signal == UtteranceDetector.Signal.End) {
            if (used > 16000 / 4) emit(samples.copyOf(used), true)
            used = 0
            speaking = false
        }
    }
}
