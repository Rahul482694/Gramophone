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

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Finds the tempo and the beat positions of a piece of audio, which is what beat mixing has to know
 * before anything can be lined up.
 *
 * How it works, and why it is not magic:
 * 1. The signal is cut into overlapping frames and each frame's spectrum is taken.
 * 2. The onset strength of a frame is how much its spectrum grew compared to the frame before: a
 *    drum hit or a plucked note lights up many frequencies at once, a held note does not. Spectrum
 *    growth is used rather than plain loudness because it survives a bass line and a vocal, which
 *    is exactly where a loudness-based detector goes wrong on real music.
 * 3. That onset signal is autocorrelated over the lags that correspond to 60-200 BPM, and the peak
 *    is refined below one frame.
 * 4. A steady beat also repeats every second beat, so if the half lag is nearly as strong the
 *    faster reading wins; that is what stops a fast song being reported at half speed.
 * 5. The phase is found by testing every offset inside one period and keeping the one whose beats
 *    land on the most onsets.
 *
 * It is honest about failure: [BeatGrid.confidence] compares the peak against the typical value of
 * the autocorrelation, so noise, a spoken word recording or a free-tempo performance comes back low
 * and the caller can ask the listener to tap the tempo instead of mixing something wrong.
 *
 * No Android API is used, so this is unit tested on the JVM (see BeatDetectorTest).
 */
object BeatDetector {

    const val MIN_BPM = 60.0
    const val MAX_BPM = 200.0

    /** Samples per analysis frame, and how far the frame moves. */
    private const val WINDOW = 1024
    private const val HOP = 256

    /** Only the first [maxSeconds] are analysed: a beat grid does not get better after a minute. */
    private const val DEFAULT_MAX_SECONDS = 60

    fun detect(
        samples: FloatArray,
        sampleRate: Int,
        maxSeconds: Int = DEFAULT_MAX_SECONDS
    ): BeatGrid? {
        if (sampleRate <= 0 || samples.isEmpty()) return null
        val limit = minOf(samples.size, sampleRate * maxSeconds)
        if (limit < WINDOW * 4) return null
        val onset = spectralFlux(samples, limit) ?: return null
        val frameCount = onset.size
        if (frameCount < 32) return null

        val mean = onset.average()
        var variance = 0.0
        for (value in onset) variance += (value - mean) * (value - mean)
        val deviation = sqrt(variance / onset.size)
        if (deviation <= 0.0) return null // silence, or a completely flat signal
        for (i in onset.indices) onset[i] = (onset[i] - mean) / deviation

        val frameRate = sampleRate.toDouble() / HOP
        val minLag = maxOf(1, (60.0 / MAX_BPM * frameRate).roundToInt())
        val maxLag = minOf(frameCount / 2, (60.0 / MIN_BPM * frameRate).roundToInt() + 1)
        if (maxLag <= minLag + 2) return null

        val scores = DoubleArray(maxLag + 2)
        for (lag in minLag..maxLag) {
            var sum = 0.0
            var count = 0
            var i = 0
            while (i + lag < frameCount) {
                sum += onset[i] * onset[i + lag]
                count++
                i++
            }
            scores[lag] = if (count > 0) sum / count else 0.0
        }

        var bestLag = minLag
        for (lag in minLag..maxLag) if (scores[lag] > scores[bestLag]) bestLag = lag

        // A steady beat also repeats every second beat, so the strongest lag is often half the real
        // tempo. If the half lag is nearly as strong, the faster reading is the right one.
        val halfLag = bestLag / 2
        if (halfLag >= minLag && scores[halfLag] >= 0.6 * scores[bestLag]) {
            bestLag = halfLag
        }

        var period = bestLag.toDouble()
        if (bestLag > minLag && bestLag < maxLag) {
            val before = scores[bestLag - 1]
            val peak = scores[bestLag]
            val after = scores[bestLag + 1]
            val denominator = before - 2 * peak + after
            if (abs(denominator) > 1e-12) {
                period += 0.5 * (before - after) / denominator
            }
        }
        if (period <= 0.0) return null

        var bestPhase = 0.0
        var bestPhaseScore = Double.NEGATIVE_INFINITY
        var phase = 0.0
        while (phase < period) {
            var sum = 0.0
            var position = phase
            while (position < frameCount - 1) {
                val index = position.roundToInt()
                if (index in 0 until frameCount) sum += maxOf(0.0, onset[index])
                position += period
            }
            if (sum > bestPhaseScore) {
                bestPhaseScore = sum
                bestPhase = phase
            }
            phase += 0.25
        }

        // How much of all the onset energy in the track actually falls on the beats we found.
        // A real beat concentrates it there; noise, a spoken word recording or a free-tempo
        // performance spreads it everywhere and comes back with a low number. Autocorrelation
        // alone cannot tell those apart: on plain noise some lag always stands out from the others.
        var onsetTotal = 0.0
        for (value in onset) if (value > 0.0) onsetTotal += value
        val confidence = if (onsetTotal > 0.0) {
            (bestPhaseScore / onsetTotal).coerceIn(0.0, 1.0)
        } else 0.0

        val bpm = 60.0 * frameRate / period
        if (bpm < MIN_BPM * 0.9 || bpm > MAX_BPM * 1.1) return null
        return BeatGrid(
            bpm = bpm,
            firstBeatMs = (bestPhase / frameRate * 1000.0).roundToLongSafe(),
            confidence = confidence
        )
    }

    /**
     * Onset strength per frame: how much the spectrum grew since the previous frame, with the
     * magnitudes log-compressed first so quiet detail counts as much as a loud bass drum.
     */
    private fun spectralFlux(samples: FloatArray, limit: Int): DoubleArray? {
        val frameCount = (limit - WINDOW) / HOP + 1
        if (frameCount < 8) return null
        val hann = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2.0 * PI * it / (WINDOW - 1)) }
        val real = DoubleArray(WINDOW)
        val imaginary = DoubleArray(WINDOW)
        val bins = WINDOW / 2 + 1
        var previous: DoubleArray? = null
        val flux = DoubleArray(frameCount)
        for (frame in 0 until frameCount) {
            val base = frame * HOP
            for (i in 0 until WINDOW) {
                real[i] = samples[base + i] * hann[i]
                imaginary[i] = 0.0
            }
            fft(real, imaginary)
            val current = DoubleArray(bins)
            for (bin in 0 until bins) {
                current[bin] = ln(1.0 + 10.0 * hypot(real[bin], imaginary[bin]))
            }
            val before = previous
            if (before != null) {
                var sum = 0.0
                for (bin in 0 until bins) {
                    val delta = current[bin] - before[bin]
                    if (delta > 0.0) sum += delta
                }
                flux[frame] = sum
            }
            previous = current
        }
        return flux
    }

    /** In-place iterative radix-2 FFT. The frame length is a power of two, so this is enough. */
    private fun fft(real: DoubleArray, imaginary: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                var swap = real[i]
                real[i] = real[j]
                real[j] = swap
                swap = imaginary[i]
                imaginary[i] = imaginary[j]
                imaginary[j] = swap
            }
        }
        var length = 2
        while (length <= n) {
            val angle = -2.0 * PI / length
            val stepReal = cos(angle)
            val stepImaginary = sin(angle)
            var start = 0
            while (start < n) {
                var currentReal = 1.0
                var currentImaginary = 0.0
                val half = length / 2
                for (k in 0 until half) {
                    val leftIndex = start + k
                    val rightIndex = leftIndex + half
                    val rightReal = real[rightIndex] * currentReal -
                            imaginary[rightIndex] * currentImaginary
                    val rightImaginary = real[rightIndex] * currentImaginary +
                            imaginary[rightIndex] * currentReal
                    val leftReal = real[leftIndex]
                    val leftImaginary = imaginary[leftIndex]
                    real[leftIndex] = leftReal + rightReal
                    imaginary[leftIndex] = leftImaginary + rightImaginary
                    real[rightIndex] = leftReal - rightReal
                    imaginary[rightIndex] = leftImaginary - rightImaginary
                    val nextReal = currentReal * stepReal - currentImaginary * stepImaginary
                    currentImaginary = currentReal * stepImaginary + currentImaginary * stepReal
                    currentReal = nextReal
                }
                start += length
            }
            length = length shl 1
        }
    }

    private fun Double.roundToLongSafe(): Long =
        if (isNaN() || isInfinite()) 0L else Math.round(this)
}
