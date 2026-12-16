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

package org.akanework.gramophone

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.preference.PreferenceManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.flow.first
import org.akanework.gramophone.logic.GramophoneApplication
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.sin

/**
 * Walks the app on an emulator, screenshotting every screen, and exercises the features this fork
 * adds (crossfade, library filters) so a change can be proven without a person tapping around.
 *
 * Everything it produces lands in the app's files dir:
 *   screens/NN-name.png   one screenshot per screen
 *   screens/NN-name.xml   the accessibility tree of that screen
 *   result.txt            what was checked and whether it passed
 *
 * The test is deliberately forgiving about navigation (a screen it cannot reach is recorded as
 * MISSING, not a crash) so one broken path does not throw away the screenshots of the others.
 */
class InstinctUiTourTest {

    private val instr = InstrumentationRegistry.getInstrumentation()
    private lateinit var device: UiDevice
    private lateinit var ctx: Context
    private lateinit var outDir: File
    private lateinit var result: File
    private val lines = mutableListOf<String>()
    private var shotIndex = 0

    @Before
    fun setUp() {
        device = UiDevice.getInstance(instr)
        ctx = instr.targetContext
        outDir = File(ctx.filesDir, "screens").apply { mkdirs() }
        result = File(ctx.filesDir, "result.txt")
        grantPermissions()
        device.wakeUp()
        device.pressHome()
    }

    private fun grantPermissions() {
        val pkg = ctx.packageName
        for (permission in listOf(
            "android.permission.READ_MEDIA_AUDIO",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.POST_NOTIFICATIONS"
        )) {
            shell("pm grant $pkg $permission")
        }
    }

    private fun shell(command: String): String {
        val pfd: ParcelFileDescriptor = instr.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    private fun logcat(tag: String): String =
        shell("logcat -d -s $tag:V")

    private fun record(name: String, ok: Boolean, detail: String = "") {
        lines.add("${if (ok) "PASS" else "FAIL"}  $name${if (detail.isEmpty()) "" else "  ($detail)"}")
    }

    private fun shot(name: String) {
        instr.waitForIdleSync()
        Thread.sleep(500)
        val bmp: Bitmap = instr.uiAutomation.takeScreenshot()
        val index = (++shotIndex).toString().padStart(2, '0')
        val base = File(outDir, "${index}-$name")
        FileOutputStream("$base.png").use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        try {
            FileOutputStream("$base.xml").use { device.dumpWindowHierarchy(it) }
        } catch (e: Exception) {
            lines.add("NOTE  could not dump hierarchy for $name: ${e.message}")
        }
    }

    private fun startActivity(className: String): Boolean {
        return try {
            val intent = Intent().apply {
                setClassName(ctx, className)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            device.wait(Until.hasObject(By.pkg(ctx.packageName).depth(0)), 5_000)
            true
        } catch (e: Exception) {
            record("open $className", false, e.message ?: "")
            false
        }
    }

    private fun launchApp() {
        val intent = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        ctx.startActivity(intent)
        device.wait(Until.hasObject(By.pkg(ctx.packageName).depth(0)), 20_000)
    }

    /** The WAV bytes of a sine tone with a pulse, so two test tracks are easy to tell apart. */
    private fun wavBytes(freq: Double, seconds: Int, bpm: Int): ByteArray {
        val sampleRate = 44100
        val samples = sampleRate * seconds
        val pcm = ByteArray(samples * 2)
        val beat = 60.0 / bpm
        for (i in 0 until samples) {
            val t = i.toDouble() / sampleRate
            val envelope = 1.0 - ((t % beat) / beat) * 0.6
            val value = (sin(2 * PI * freq * t) * envelope * 0.6 * 32767.0).toInt()
            pcm[i * 2] = (value and 0xFF).toByte()
            pcm[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        val header = ByteArray(44)
        fun put32(offset: Int, v: Int) {
            header[offset] = (v and 0xFF).toByte()
            header[offset + 1] = ((v shr 8) and 0xFF).toByte()
            header[offset + 2] = ((v shr 16) and 0xFF).toByte()
            header[offset + 3] = ((v shr 24) and 0xFF).toByte()
        }

        fun put16(offset: Int, v: Int) {
            header[offset] = (v and 0xFF).toByte()
            header[offset + 1] = ((v shr 8) and 0xFF).toByte()
        }

        "RIFF".forEachIndexed { i, c -> header[i] = c.code.toByte() }
        put32(4, 36 + pcm.size)
        "WAVE".forEachIndexed { i, c -> header[8 + i] = c.code.toByte() }
        "fmt ".forEachIndexed { i, c -> header[12 + i] = c.code.toByte() }
        put32(16, 16)
        put16(20, 1) // PCM
        put16(22, 1) // mono
        put32(24, sampleRate)
        put32(28, sampleRate * 2)
        put16(32, 2)
        put16(34, 16)
        "data".forEachIndexed { i, c -> header[36 + i] = c.code.toByte() }
        put32(40, pcm.size)
        return header + pcm
    }

    /**
     * Adds a test tone to the device's music library through MediaStore, which is how a normal
     * app has to do it since Android 11, and returns the file path the library filter works on.
     */
    private fun writeTone(name: String, freq: Double, seconds: Int, bpm: Int): String {
        val bytes = wavBytes(freq, seconds, bpm)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "$name.wav")
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
                put(MediaStore.Audio.Media.TITLE, name)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/InstinctTest")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values
            ) ?: return ""
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
            ctx.contentResolver.update(uri, done, null, null)
            ctx.contentResolver.query(
                uri, arrayOf(MediaStore.Audio.Media.DATA), null, null, null
            )?.use {
                if (it.moveToFirst()) return it.getString(0) ?: ""
            }
            return ""
        }
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "InstinctTest"
        ).apply { mkdirs() }
        val file = File(dir, "$name.wav")
        file.writeBytes(bytes)
        android.media.MediaScannerConnection.scanFile(
            ctx, arrayOf(file.absolutePath), arrayOf("audio/wav"), null
        )
        return file.absolutePath
    }

    private fun prefs() = PreferenceManager.getDefaultSharedPreferences(ctx)

    /**
     * Notes the wall clock time of a stretch of the tour. The workflow records the screen for the
     * whole run and cuts the clips from these marks, which is the only way to get video out of an
     * emulator reliably: a background screenrecord started from inside the app's shell dies with
     * the shell.
     */
    private fun mark(name: String) {
        lines.add("TIME ${System.currentTimeMillis()} $name")
    }

    private fun tapText(text: String, timeoutMs: Long = 5_000): Boolean {
        val obj = device.wait(Until.findObject(By.textContains(text)), timeoutMs)
        return if (obj != null) {
            obj.click()
            instr.waitForIdleSync()
            Thread.sleep(500)
            true
        } else false
    }

    @Test
    fun tour() {
        try {
            runTour()
        } finally {
            result.writeText(lines.joinToString("\n"))
        }
    }

    private fun runTour() {
        // Library content: two tones the crossfade test can play.
        val toneAPath = writeTone("Instinct Tone A", 220.0, 12, 120)
        writeTone("Instinct Tone B", 330.0, 12, 128)
        record("test tones in the library", toneAPath.isNotEmpty(), toneAPath)
        Thread.sleep(2_000)

        // 1. Home and every page of the home view pager.
        launchApp()
        mark("ui-start")
        val launched = device.hasObject(By.pkg(ctx.packageName).depth(0))
        assertTrue("the app did not launch", launched)
        record("app launched", launched)
        // One screenshot per tab, named after the tab, so two runs always pair up the same pages.
        for (tab in listOf("Songs", "Albums", "Artists", "Genres", "Dates", "Folders", "Playlists")) {
            if (tapText(tab, 3_000)) {
                shot("home-$tab")
            }
        }
        device.pressHome()

        // 2. Every settings screen, opened directly so the tour does not depend on menu labels.
        val settings = listOf(
            "org.akanework.gramophone.ui.fragments.settings.MainSettingsActivity" to "settings-main",
            "org.akanework.gramophone.ui.fragments.settings.AudioSettingsActivity" to "settings-audio",
            "org.akanework.gramophone.ui.fragments.settings.BehaviorSettingsActivity" to "settings-behavior",
            "org.akanework.gramophone.ui.fragments.settings.BlacklistSettingsActivity" to "settings-excluded",
            "org.akanework.gramophone.ui.fragments.settings.AppearanceSettingsActivity" to "settings-appearance",
            "org.akanework.gramophone.ui.fragments.settings.PlayerSettingsActivity" to "settings-player",
            "org.akanework.gramophone.ui.fragments.settings.LyricSettingsActivity" to "settings-lyrics",
            "org.akanework.gramophone.ui.fragments.settings.ReplayGainSettingsActivity" to "settings-replaygain",
            "org.akanework.gramophone.ui.fragments.settings.ExperimentalSettingsActivity" to "settings-experimental",
            "org.akanework.gramophone.ui.fragments.settings.AboutSettingsActivity" to "settings-about"
        )
        for ((className, name) in settings) {
            if (startActivity(className)) {
                record("opened $name", true)
                shot(name)
                device.pressBack()
                instr.waitForIdleSync()
                Thread.sleep(200)
            }
        }

        mark("ui-end")

        // 3. Playback: crossfade off first, so the same run proves the difference.
        prefs().edit()
            .putBoolean("crossfade_enabled", false)
            .putInt("crossfade_duration", 4)
            .commit()
        shell("logcat -c")
        launchApp()
        device.wait(Until.hasObject(By.textContains("Instinct Tone")), 15_000)
        shot("home-with-test-tones")
        val played = tapText("Instinct Tone A")
        record("tapped a song", played)
        Thread.sleep(3_000)
        shot("now-playing-crossfade-off")
        val offLog = logcat("Crossfade")
        record("no crossfade while it is off", !offLog.contains("crossfade started"), offLog.trim())

        // 4. Crossfade on: a 12 s tone with a 4 s fade must log a fade before the song ends.
        shell("logcat -c")
        prefs().edit()
            .putBoolean("crossfade_enabled", true)
            .putInt("crossfade_duration", 4)
            .commit()
        Thread.sleep(1_000)
        launchApp()
        device.wait(Until.hasObject(By.textContains("Instinct Tone")), 15_000)
        tapText("Instinct Tone A")
        Thread.sleep(2_000)
        // Open the full player so the clip shows the song changing while the fade runs.
        device.findObject(By.res(ctx.packageName, "player_layout"))?.click()
        instr.waitForIdleSync()
        Thread.sleep(1_000)
        mark("crossfade-start")
        Thread.sleep(13_000)
        mark("crossfade-end")
        shot("now-playing-crossfade-on")
        val onLog = logcat("Crossfade")
        record("crossfade started with it on", onLog.contains("crossfade started"), onLog.trim())
        record("crossfade finished", onLog.contains("crossfade finished"), "")

        // 5. Library filter: excluding one file must drop it from the library.
        prefs().edit().putBoolean("crossfade_enabled", false).commit()
        // Show the library itself, so the recording shows the song disappearing.
        launchApp()
        tapText("Songs", 5_000)
        val app = ctx.applicationContext as GramophoneApplication
        val before = runCatching {
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(60_000) {
                    app.reader.songListFlow.first { it != null }!!.size
                }
            }
        }.getOrElse { -1 }
        record("library loaded", before >= 0, "songs before filter: $before")
        if (before > 0 && toneAPath.isNotEmpty()) {
            Thread.sleep(1_500)
            mark("filter-start")
            prefs().edit()
                .putStringSet("folderFilter", setOf(toneAPath))
                .commit()
            val after = runCatching {
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeout(60_000) {
                        app.reader.songListFlow.first { it != null && it.size == before - 1 }!!.size
                    }
                }
            }.getOrElse { -1 }
            record(
                "excluding a file drops it from the library",
                after == before - 1,
                "before $before, after $after"
            )
            shot("library-with-file-excluded")
            Thread.sleep(2_500)
            prefs().edit().putStringSet("folderFilter", setOf()).commit()
            Thread.sleep(2_500)
            shot("library-after-undo")
            mark("filter-end")
        }
    }
}
