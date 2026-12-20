// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.*
import com.wangzan101.mika.voice.cascade.UtteranceDetector
import java.io.Closeable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun <T : Any> awaitVoicePack(installed: () -> T?): T? = withTimeoutOrNull(20_000L) {
    var pack = installed()
    while (pack == null) {
        delay(150)
        pack = installed()
    }
    pack
}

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

/** A single model per microphone loop. Only score audio once the user has woken Orange. */
internal class VoiceActivity(assets: AssetManager) : Closeable {
    private val detector = try {
        Vad(assets, VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(
            model = "orange-kws/silero-v5.onnx", windowSize = 512,
        )))
    } catch (_: RuntimeException) {
        android.util.Log.w("OrangeWake", "Speech detector unavailable; using level detection")
        null
    }

    fun session(): SpeechFrames {
        val model = detector ?: return SpeechFrames()
        model.reset()
        return SpeechFrames(model::compute)
    }

    override fun close() { detector?.release() }
}

internal class SpeechFrames(private val classify: ((FloatArray) -> Float)? = null) {
    // Keep the noise floor and enough pre-roll to hear the first part of a joined wake + command.
    private val vad = UtteranceDetector(silenceMs = if (classify == null) 680 else 480, maxUtteranceMs = Int.MAX_VALUE,
        minSpeechMs = if (classify == null) 80 else 64, minStart = 0.006f, minKeep = 0.003f, relativeKeep = 0.07f)
    // Silero v5 at 16 kHz needs 64 samples of context and 512 new samples per call.
    private val block = ShortArray(512)
    private val window = FloatArray(64 + block.size)
    private var filled = 0
    private val samples = ShortArray(16000 * 14)
    private var used = 0
    var wakeSamples = 0
        private set
    var speaking = false
        private set

    /** Drop completed pre-wake sentences. Mark the boundary in the in-flight one, if any. */
    fun prime(history: Iterable<ShortArray>) {
        for (frame in history) push(frame) { _, _ -> }
        wakeSamples = if (speaking) used + filled else 0
        if (!speaking) {
            // A late keyword hit must not cause the next, independent sentence to need a name.
            vad.reset()
            filled = 0
        }
    }

    fun push(frame: ShortArray, emit: (ShortArray, Boolean) -> Unit) {
        val score = classify ?: return consume(frame, null, emit)
        var offset = 0
        while (offset < frame.size) {
            val count = minOf(block.size - filled, frame.size - offset)
            frame.copyInto(block, filled, offset, offset + count)
            offset += count
            filled += count
            if (filled < block.size) continue
            for (i in block.indices) window[64 + i] = block[i] / 32768f
            val probability = score(window)
            window.copyInto(window, 0, block.size, window.size)
            filled = 0
            consume(block, probability, emit)
        }
    }

    private fun consume(frame: ShortArray, probability: Float?, emit: (ShortArray, Boolean) -> Unit) {
        val signal = vad.push(frame, voiceProbability = probability)
        if (signal == UtteranceDetector.Signal.None) return
        val pcm = if (signal == UtteranceDetector.Signal.Start) vad.takePreroll() else frame
        speaking = true
        if (used + pcm.size > samples.size) {
            emit(samples.copyOf(used), false)
            wakeSamples = 0
            used = 0
        }
        pcm.copyInto(samples, used)
        used += pcm.size
        if (signal == UtteranceDetector.Signal.End) {
            if (used > 16000 / 4) emit(samples.copyOf(used), true)
            wakeSamples = 0
            used = 0
            speaking = false
        }
    }
}
