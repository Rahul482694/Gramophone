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

package io.github.rahul482694.gramophone.logic.utils.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The answers here follow the shape Pixeldrain's own API returns, so the parsing is checked against
 * what the service actually sends rather than against what it ought to send. Every name, address
 * and number in them is invented: a fixture in a public repo must not carry the account holder's
 * email or the names of the files he keeps there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PixeldrainClientTest {

    private val accountJson = """
        {"id":"74557606-bc39-4fec-9d54-7ca867acb02b","username":"somebody",
        "email":"somebody@example.com","can_upload":true,"email_verified":true,
        "subscription":{"id":"","name":"Free","type":"","file_size_limit":10000000000,
        "file_expiry_days":60,"storage_space":-1},"storage_space_used":4000000000,"file_count":7}
    """.trimIndent()

    private val filesJson = """
        {"files":[
        {"id":"GKBd5rJ3","name":"A Film Someone Uploaded.mp4","size":973237193,
        "views":0,"date_upload":"2026-10-12T15:50:16.995Z","mime_type":"video/mp4","can_download":true},
        {"id":"rDincjSz","name":"Another Upload.mkv",
        "size":1445503451,"views":1,"date_upload":"2026-10-12T15:44:02.000Z","mime_type":"video/x-matroska"},
        {"id":"aBcD1234","name":"Rave On - Buddy Holly.flac","size":13336635,
        "date_upload":"2026-12-16T10:00:00.000Z","mime_type":"audio/flac"},
        {"id":"eFgH5678","name":"Some Old Tape","size":7496454,
        "date_upload":"2026-12-16T09:00:00.000Z","mime_type":""}
        ]}
    """.trimIndent()

    @Test
    fun readsTheAccount() {
        val account = PixeldrainClient.parseAccount(accountJson)
        assertEquals("somebody", account?.username)
        assertEquals("Free", account?.plan)
        assertEquals(7, account?.fileCount)
        assertEquals(4_000_000_000L, account?.storageUsed)
    }

    @Test
    fun noAccountWhenTheAnswerHasNoName() {
        assertNull(PixeldrainClient.parseAccount("""{"message":"unauthorized"}"""))
    }

    @Test
    fun readsTheFileList() {
        val files = PixeldrainClient.parseFiles(filesJson)
        assertEquals(4, files.size)
        assertEquals("GKBd5rJ3", files[0].id)
        assertEquals("A Film Someone Uploaded.mp4", files[0].name)
        assertEquals(973_237_193L, files[0].size)
        assertEquals("video/mp4", files[0].mimeType)
    }

    @Test
    fun readsABareArrayToo() {
        val bare = """[{"id":"x1","name":"a.flac","size":10,"mime_type":"audio/flac"}]"""
        val files = PixeldrainClient.parseFiles(bare)
        assertEquals(1, files.size)
        assertEquals("x1", files[0].id)
    }

    @Test
    fun skipsEntriesWithoutAnId() {
        val broken = """{"files":[{"name":"nameless.mp3"},{"id":"ok1","name":"b.mp3","size":1}]}"""
        val files = PixeldrainClient.parseFiles(broken)
        assertEquals(1, files.size)
        assertEquals("ok1", files[0].id)
    }

    @Test
    fun picksOutTheAudio() {
        assertTrue(PixeldrainClient.isAudio("song.flac", "audio/flac"))
        assertTrue(PixeldrainClient.isAudio("song.mp3", ""))
        assertTrue(PixeldrainClient.isAudio("tape.opus", "application/octet-stream"))
        assertTrue(PixeldrainClient.isAudio("radio.ogg", "application/ogg"))
        assertFalse(PixeldrainClient.isAudio("film.mp4", "video/mp4"))
        assertFalse(PixeldrainClient.isAudio("film.mkv", "video/x-matroska"))
        assertFalse(PixeldrainClient.isAudio("cover.jpg", "image/jpeg"))
    }

    @Test
    fun sizesReadTheWayAPersonSaysThem() {
        assertEquals("2.4 GB", CloudFile("i", "n", 2_441_612_902L, "audio/flac").readableSize)
        assertEquals("13.3 MB", CloudFile("i", "n", 13_336_635L, "audio/flac").readableSize)
        assertEquals("750 kB", CloudFile("i", "n", 749_645L, "audio/flac").readableSize)
    }
}
