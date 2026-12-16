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

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * The normaliser has to do three things and nothing else: lift a quiet track, bring a loud one
 * down, and leave a steady quiet passage alone instead of pumping it up and down.
 */
class LoudnessNormalizerTest {

    private val format = AudioProcessor.AudioFormat(44100, 1, C.ENCODING_PCM_16BIT)

    @After
    fun tearDown() {
        LoudnessNormalizer.enabled = false
    }

    private fun processor(enabled: Boolean = true): LoudnessNormalizerAudioProcessor {
        LoudnessNormalizer.enabled = enabled
        val processor = LoudnessNormalizerAudioProcessor()
        processor.configure(format)
        processor.flush()
        return processor
    }

    /** Feeds a steady tone through the processor and returns what came out, as samples in -1..1. */
    private fun feed(
        processor: LoudnessNormalizerAudioProcessor,
        amplitude: Double,
        seconds: Double,
        rate: Int = 44100
    ): FloatArray {
        val frames = (rate * seconds).toInt()
        val buffer = ByteBuffer.allocateDirect(frames * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val value = (sin(2 * PI * 440.0 * i / rate) * amplitude * 32767.0).toInt()
            buffer.putShort(value.toShort())
        }
        buffer.flip()
        processor.queueInput(buffer)
        val out = processor.getOutput()
        val samples = FloatArray(out.remaining() / 2)
        for (i in samples.indices) samples[i] = out.getShort() / 32768f
        return samples
    }

    private fun rms(samples: FloatArray): Double {
        var sum = 0.0
        for (value in samples) sum += (value * value).toDouble()
        return kotlin.math.sqrt(sum / samples.size)
    }

    @Test
    fun staysOutOfTheChainWhenDisabled() {
        LoudnessNormalizer.enabled = false
        val processor = LoudnessNormalizerAudioProcessor()
        val applied = processor.configure(format)
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, applied)
        assertEquals(1f, processor.currentGain, 1e-6f)
    }

    @Test
    fun liftsAQuietTrackTowardsTheTarget() {
        val processor = processor()
        val out = feed(processor, 0.02, 3.0)
        assertTrue("gain only reached ${processor.currentGain}", processor.currentGain > 1.5f)
        assertTrue("gain ran past the +6 dB cap", processor.currentGain <= LoudnessNormalizer.MAX_BOOST)
        assertTrue("the quiet track was not made louder", rms(out) > 0.015)
    }

    @Test
    fun bringsALoudTrackDown() {
        val processor = processor()
        feed(processor, 0.8, 0.5)
        feed(processor, 0.8, 1.5)
        assertTrue("gain only fell to ${processor.currentGain}", processor.currentGain < 0.4f)
        assertTrue(
            "gain went below the -12 dB floor: ${processor.currentGain}",
            processor.currentGain >= LoudnessNormalizer.MAX_CUT - 1e-3f
        )
    }

    @Test
    fun neverLeavesTheSampleRange() {
        val processor = processor()
        val out = feed(processor, 0.9, 1.0)
        for (value in out) assertTrue("output left the range at $value", abs(value) <= 1.0f)
    }

    @Test
    fun aSteadyQuietPassageIsNotPumped() {
        val processor = processor()
        feed(processor, 0.03, 2.0)
        val settled = processor.currentGain
        // Same level for another four seconds: the gain may keep rising slowly towards the cap, but
        // it must never drop, which is what pumping sounds like.
        var previous = settled
        repeat(8) {
            feed(processor, 0.03, 0.5)
            val now = processor.currentGain
            assertTrue("the gain fell from $previous to $now on a steady passage", now >= previous - 1e-4f)
            previous = now
        }
        assertTrue("the gain kept swinging by ${previous - settled}", previous - settled < 0.5f)
    }

    @Test
    fun followsTheLevelAcrossAQuietThenLoudHandover() {
        val processor = processor()
        feed(processor, 0.02, 3.0)
        val boosted = processor.currentGain
        feed(processor, 0.8, 2.0)
        val cut = processor.currentGain
        assertTrue("no boost on the quiet track", boosted > 1.5f)
        assertTrue("no cut on the loud track", cut < 0.4f)
    }
}
