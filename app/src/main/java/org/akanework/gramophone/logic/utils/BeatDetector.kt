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

package org.akanework.gramophone.logic.utils

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Finds the tempo and the beat positions of a piece of audio, which is the part of beat mixing
 * that has to happen before anything can be lined up.
 *
 * How it works, and why it is not magic:
 * 1. The signal is cut into short frames and the energy of each frame is measured.
 * 2. The onset strength is the positive change of that energy: a drum hit or a plucked note makes
 *    it jump, a held note does not.
 * 3. That onset signal is autocorrelated over the lags that correspond to 60-200 BPM. A track with
 *    a steady beat repeats itself at its beat period, so the autocorrelation peaks there.
 * 4. The peak is refined below one frame, and the phase is found by testing every offset inside
 *    one period and keeping the one whose beats land on the most onsets.
 *
 * It is honest about failure: [BeatGrid.confidence] compares the peak against the typical value of
 * the autocorrelation, so noise or a free-tempo recording comes back low and the caller can ask
 * the listener to tap the tempo instead of mixing something wrong.
 *
 * No Android API is used, so this is unit tested on the JVM against synthetic click tracks with
 * known tempos (see BeatDetectorTest).
 */
object BeatDetector {

    const val MIN_BPM = 60.0
    const val MAX_BPM = 200.0

    /** Samples per energy frame, and how far the frame moves. The overlap gives a frame rate of
     *  about 86 Hz at 44.1 kHz, fine enough to place a beat to a few milliseconds. */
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
        val frameCount = (limit - WINDOW) / HOP + 1
        if (frameCount < 32) return null

        val energy = DoubleArray(frameCount)
        for (frame in 0 until frameCount) {
            var sum = 0.0
            val base = frame * HOP
            for (i in 0 until WINDOW) {
                val value = samples[base + i].toDouble()
                sum += value * value
            }
            energy[frame] = sum / WINDOW
        }

        val onset = DoubleArray(frameCount)
        for (frame in 1 until frameCount) {
            val delta = energy[frame] - energy[frame - 1]
            onset[frame] = if (delta > 0.0) delta else 0.0
        }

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

        // A steady beat also repeats every second or fourth beat, so the strongest lag is often
        // half the real tempo. If the half lag is nearly as strong, the faster reading is right.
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

        val window = scores.copyOfRange(minLag, maxLag + 1).sorted()
        val median = window[window.size / 2]
        val peak = scores[bestLag]
        // The typical autocorrelation value is often negative, so only a non-positive peak means
        // there is nothing to be confident about.
        val confidence = if (peak <= 0.0) 0.0
        else ((peak - median) / peak).coerceIn(0.0, 1.0)

        val bpm = 60.0 * frameRate / period
        if (bpm < MIN_BPM * 0.9 || bpm > MAX_BPM * 1.1) return null
        return BeatGrid(
            bpm = bpm,
            firstBeatMs = (bestPhase / frameRate * 1000.0).roundToLongSafe(),
            confidence = confidence
        )
    }

    private fun Double.roundToLongSafe(): Long =
        if (isNaN() || isInfinite()) 0L else Math.round(this)
}
