package com.blockcolc.preview

import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import androidx.test.platform.app.InstrumentationRegistry
import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainEngine
import com.blockcolc.domain.DomainTime
import com.blockcolc.presentation.SettlementHistory
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.world.*
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Exercises Android's actual PNG and AVC codecs. All activity is in memory. */
class SettlementAlbumTest {
    private fun settlement(environment:String="ocean-island"): SettlementAlbum {
        var document: DomainDocument = DomainEngine.initial("UTC")
        var now = DomainTime.millis("2026-12-01T12:00:00.000Z")
        fun apply(type: String, vararg fields: Pair<String, Any?>) {
            val value = DomainEngine.execute(document, DomainEngine.command(type, *fields), now)
            check(value.ok) { "$type ${value.error}" }
            document = value.state
        }
        val catalog = BuiltinBlueprintCatalog.load()
        val examples = NativeBlueprintLibrary.from(document, catalog).selectableSections()
            .flatMap { it.items }.filter { it.id.startsWith("builtin-") }.distinctBy { it.id }
        assertTrue(examples.size >= 6)
        for (i in 0..5) {
            val id = examples[i * (examples.size - 1) / 5].id
            apply("CreateProject", "projectId" to "p$i", "title" to "Private project $i", "blueprintId" to id,
                "subtasks" to JSONArray().put(JSONObject().put("id","t$i").put("title","task $i")))
            apply("SwitchActiveProject", "projectId" to "p$i")
            apply("StartFocus", "sessionId" to "s$i", "subtaskId" to "t$i", "plannedDurationMs" to 60000)
            now += 60000
            apply("CompleteFocus")
            apply("ReportSubtaskProgress", "reportId" to "r$i", "subtaskId" to "t$i",
                "focusSessionIds" to JSONArray(listOf("s$i")), "progressBasisPoints" to 9500)
            now += 86400000
        }
        val book = SettlementHistory.read(document, now).copy(environment=environment)
        val board = SettlementBoard.build(book, NativeBlueprintLibrary.from(document, catalog),dateStreets = true)
        return SettlementAlbum.prepare(board) { false }
    }

    @Test fun farShoreHasWaterBehindItAndTheCameraMovesTheWholeScene() {
        for (environment in listOf("ocean-island","mosaic-coast")) {
            val album=settlement(environment)
            val view=AlbumView(album.book.beginning)
            val empty=album.frame(view,512)
            // Every column above the back beach must be sea, even behind the
            // old mountain/grass overlap at the centre of the postcard.
            fun waterline(frame:AlbumFrame, at:Float) {
                val image=frame.pixels
                val y=(at*image.height).toInt()
                val water=(0 until image.width).count { x->
                    val pixel=image.getPixel(x,y)
                    android.graphics.Color.blue(pixel)>android.graphics.Color.green(pixel)
                }
                assertTrue("Missing far channel in $environment ($water pixels)",water>image.width*.95f)
            }
            waterline(empty,.25f)
            val zoomed=album.frame(view.copy(zoom=2f,panY=.5f),512)
            waterline(zoomed,.50f)
            val mountain=empty.pixels.getPixel(256,108)
            assertEquals(mountain,zoomed.pixels.getPixel(256,216))
            empty.pixels.recycle()
            zoomed.pixels.recycle()
            for(angle in 0..3) {
                val full=album.frame(AlbumView(album.book.today,angle=angle),512)
                assertEquals(6,full.targets.filter { it>=0 }.distinct().size)
                full.pixels.recycle()
            }
        }
    }

    @Test fun datesHitTestingAndEncodedFrames() {
        val album = settlement()
        val view = AlbumView(album.book.today)
        assertTrue(album.book.milestones.size >= 7)
        val start = album.frame(album.playback(0f, view))
        assertTrue(start.targets.all { it < 0 })
        start.pixels.recycle()
        val end = album.frame(album.playback(1f, view))
        assertTrue(end.targets.filter { it >= 0 }.distinct().size >= 6)
        val xy = end.targets.indexOfFirst { it >= 0 }
        assertEquals(end.targets[xy], end.pick((xy%640+.5f)/640f,(xy/640+.5f)/640f))
        end.pixels.recycle()
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = app.externalCacheDir ?: app.cacheDir
        val postcard = File(directory, "album-test.png")
        postcard.outputStream().use { AlbumExport.postcard(album, view.copy(sky=AlbumSky.SUNSET), "2026-12-07", it) }
        val image = BitmapFactory.decodeFile(postcard.path)
        assertEquals(1080, image.width)
        assertEquals(1080, image.height)
        image.recycle()
        val movie = File(directory, "album-test.mp4")
        var lastProgress = 0
        AlbumExport.movie(album, view, movie, { false }) {
            assertTrue(it >= lastProgress)
            lastProgress = it
        }
        assertEquals(99, lastProgress)
        val decoder = MediaExtractor()
        try {
            decoder.setDataSource(movie.path)
            decoder.selectTrack(0)
            var count = 0
            var lastSample = -1L
            while (decoder.sampleTime >= 0) {
                assertTrue(decoder.sampleTime > lastSample)
                lastSample = decoder.sampleTime
                count++
                decoder.advance()
            }
            assertEquals(240, count)
            assertTrue(lastSample in 14900000L..15000000L)
        } finally { decoder.release() }
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(movie.path)
            val first = checkNotNull(metadata.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST))
            val last = checkNotNull(metadata.getFrameAtTime(14900000L, MediaMetadataRetriever.OPTION_CLOSEST))
            assertFalse(first.sameAs(last))
            first.recycle()
            last.recycle()
        } finally { metadata.release() }
    }
}
