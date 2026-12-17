/*
 *     Copyright (C) 2026 Rahul Bishnoi
 *
 *     Gramophone is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 *
 *     Gramophone is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package io.github.rahul482694.gramophone.logic.utils

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Keeps the level of whatever is playing roughly the same, so a quiet song is not followed by one
 * that is twice as loud.
 *
 * ReplayGain already does this for files that carry gain tags. This is the other half: a live
 * measurement, so untagged files are covered too. It is a plain RMS meter with a slow, smoothed
 * gain on top:
 * - a short window (300 ms) measures how loud the last fraction of a second was,
 * - the gain it asks for is capped (never more than +6 dB of boost, never more than -12 dB of cut),
 * - the gain falls quickly when something gets too loud and rises slowly when it gets quiet, which
 *   is what keeps a quiet passage from being pumped up and back down again,
 * - silence holds the current gain instead of racing to maximum boost.
 *
 * Off by default, and it does nothing at all until the listener turns it on.
 */
object LoudnessNormalizer {

    const val KEY_ENABLED = "loudness_normalization"

    /** -18 dBFS, a comfortable level to sit at. */
    const val TARGET_RMS = 0.125f

    /** +6 dB. Boosting an almost silent recording further would only raise the noise. */
    const val MAX_BOOST = 2.0f

    /** -12 dB. Cutting more than this makes loud music sound squashed. */
    const val MAX_CUT = 0.25f

    /** Fast enough to catch a loud song starting, slow enough not to duck on a drum hit. */
    const val ATTACK_MS = 150.0

    /** Slow, so quiet passages are left alone instead of being pumped up. */
    const val RELEASE_MS = 2000.0

    const val WINDOW_MS = 300.0

    @Volatile
    var enabled: Boolean = false
}

/**
 * Applies [LoudnessNormalizer]. Sits after ReplayGain in the audio chain and handles 16-bit and
 * float PCM.
 *
 * It stays in the chain while the feature is off and copies its input through untouched. It has to:
 * the processor chain is built once, when the player is created, so a processor that refuses the
 * format then is dropped for the life of the player, and turning the switch on later would do
 * nothing until the app was restarted.
 *
 * The measurement updates once per [LoudnessNormalizer.WINDOW_MS] window; the gain then walks
 * towards the level that measurement asks for, frame by frame, so there is no step at a window
 * boundary and no zipper noise.
 */
class LoudnessNormalizerAudioProcessor : BaseAudioProcessor() {

    private var gain = 1f
    private var wanted = 1f
    private var windowSum = 0.0
    private var windowFrames = 0
    private var windowFrameTarget = 1
    private var attackCoefficient = 0.01f
    private var releaseCoefficient = 0.001f

    /** The gain currently applied, for tests and diagnostics. */
    val currentGain: Float
        get() = gain

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val sampleRate = inputAudioFormat.sampleRate.toDouble()
        attackCoefficient = (1.0 - exp(-1.0 / (LoudnessNormalizer.ATTACK_MS / 1000.0 * sampleRate))).toFloat()
        releaseCoefficient = (1.0 - exp(-1.0 / (LoudnessNormalizer.RELEASE_MS / 1000.0 * sampleRate))).toFloat()
        windowFrameTarget = max(1, (LoudnessNormalizer.WINDOW_MS / 1000.0 * sampleRate).toInt())
        gain = 1f
        wanted = 1f
        windowSum = 0.0
        windowFrames = 0
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frameCount = inputBuffer.remaining() / inputAudioFormat.bytesPerFrame
        if (frameCount <= 0) return
        if (!LoudnessNormalizer.enabled) {
            // Off: hand the audio through and forget the measurement, so switching it on starts
            // from the level that is playing rather than from a stale one.
            onReset()
            replaceOutputBuffer(inputBuffer.remaining()).put(inputBuffer).flip()
            return
        }
        val output = replaceOutputBuffer(inputBuffer.remaining())
        val channels = inputAudioFormat.channelCount
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val values = FloatArray(channels)
        for (frame in 0 until frameCount) {
            var mono = 0f
            for (channel in 0 until channels) {
                values[channel] =
                    if (isFloat) inputBuffer.getFloat() else inputBuffer.getShort() / 32768f
                mono += values[channel]
            }
            mono /= channels
            windowSum += (mono * mono).toDouble()
            windowFrames++
            if (windowFrames >= windowFrameTarget) {
                val rms = sqrt(windowSum / windowFrames).toFloat()
                // Silence holds the gain where it is: it is not a reason to boost.
                if (rms > 1e-4f) {
                    wanted = (LoudnessNormalizer.TARGET_RMS / rms)
                        .coerceIn(LoudnessNormalizer.MAX_CUT, LoudnessNormalizer.MAX_BOOST)
                }
                windowSum = 0.0
                windowFrames = 0
            }
            val coefficient = if (wanted < gain) attackCoefficient else releaseCoefficient
            gain += (wanted - gain) * coefficient
            for (channel in 0 until channels) {
                val value = (values[channel] * gain).coerceIn(-1f, 1f)
                if (isFloat) output.putFloat(value) else output.putShort((value * 32767f).toInt().toShort())
            }
        }
        output.flip()
    }

    override fun onReset() {
        gain = 1f
        wanted = 1f
        windowSum = 0.0
        windowFrames = 0
    }
}
