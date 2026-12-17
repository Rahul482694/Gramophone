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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class BeatDetectorTest {

    private val sampleRate = 22050

    /** A click every beat: a short decaying tone, which is what a beat looks like to the detector. */
    private fun clickTrack(
        bpm: Double,
        seconds: Double,
        offsetMs: Long = 0,
        clickHz: Double = 1000.0
    ): FloatArray {
        val samples = (seconds * sampleRate).toInt()
        val out = FloatArray(samples)
        val period = 60.0 / bpm
        val clickLength = (0.02 * sampleRate).toInt()
        var time = offsetMs / 1000.0
        while (time < seconds) {
            val start = (time * sampleRate).toInt()
            for (i in 0 until clickLength) {
                val index = start + i
                if (index in 0 until samples) {
                    val envelope = exp(-i / (0.004 * sampleRate))
                    out[index] += (sin(2 * PI * clickHz * i / sampleRate) * envelope).toFloat()
                }
            }
            time += period
        }
        return out
    }

    private fun assertBpm(expected: Double, tolerance: Double, actual: BeatGrid?) {
        assertNotNull("no grid detected for $expected BPM", actual)
        assertEquals(
            "detected tempo for $expected BPM",
            expected, actual!!.bpm, tolerance
        )
        assertTrue(
            "confidence for $expected BPM was ${actual.confidence}",
            actual.confidence >= BeatGrid.MIN_CONFIDENCE
        )
    }

    @Test
    fun detectsCommonTempos() {
        for (bpm in listOf(90.0, 120.0, 128.0, 140.0, 174.0)) {
            assertBpm(bpm, 1.0, BeatDetector.detect(clickTrack(bpm, 20.0), sampleRate))
        }
    }

    @Test
    fun findsTheBeatPhaseAfterASilentLeadIn() {
        // Beats at 120 BPM starting 1.5 s in: the grid must land on that phase, not on zero.
        val grid = BeatDetector.detect(clickTrack(120.0, 20.0, offsetMs = 1500), sampleRate)
        assertNotNull(grid)
        val periodMs = 60000.0 / grid!!.bpm
        // The first beat is reported inside one period, so compare modulo the period.
        var difference = abs((grid.firstBeatMs - 1500.0) % periodMs)
        if (difference > periodMs / 2) difference = periodMs - difference
        assertTrue(
            "first beat was ${grid.firstBeatMs} ms, expected 1500 ms modulo $periodMs",
            difference <= 40.0
        )
    }

    @Test
    fun beatNearSnapsToTheGrid() {
        val grid = BeatGrid(bpm = 120.0, firstBeatMs = 100, confidence = 0.9)
        assertEquals(100L, grid.beatNear(120))
        assertEquals(600L, grid.beatNear(620))
        assertEquals(1100L, grid.beatNear(1090))
    }

    @Test
    fun aLoudBassLineDoesNotHideTheBeat() {
        // Real music is not a bare click track: a loud steady bass must not stop the detector
        // from finding the beat, which is why the onset signal comes from the spectrum.
        val clicks = clickTrack(120.0, 20.0)
        val mixed = FloatArray(clicks.size) { i ->
            clicks[i] * 0.3f + (0.5 * sin(2 * PI * 55.0 * i / sampleRate)).toFloat()
        }
        assertBpm(120.0, 1.0, BeatDetector.detect(mixed, sampleRate))
    }

    @Test
    fun silenceGivesNoGrid() {
        assertNull(BeatDetector.detect(FloatArray(sampleRate * 5), sampleRate))
    }

    @Test
    fun noiseIsReportedAsUnusableRatherThanMixedWith() {
        val random = Random(1234)
        val noise = FloatArray(sampleRate * 20) { random.nextFloat() * 2f - 1f }
        val grid = BeatDetector.detect(noise, sampleRate)
        if (grid != null) {
            assertTrue(
                "noise should not look like a usable grid, got $grid",
                !grid.isUsable()
            )
        }
    }

    @Test
    fun aTrackShorterThanAFrameGivesNoGrid() {
        assertNull(BeatDetector.detect(FloatArray(100) { 1f }, sampleRate))
    }
}
