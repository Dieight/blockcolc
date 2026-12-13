package com.blockcolc.preview

import android.graphics.Bitmap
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
import java.util.UUID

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

    @Test fun previewReusesPixelsAndPicksWithoutExposingAnUnpublishedRender() {
        val album=settlement()
        val buffers=AlbumPreview(480)
        val front=try {
            val first=album.frame(AlbumView(album.book.beginning),480,480,scratch=buffers.scratch)
            val shown=buffers.publish()
            assertTrue(shown.pixels.sameAs(first.pixels))
            val empty=shown.pixels.getPixel(240,240)
            val next=album.frame(AlbumView(album.book.today),480,480,scratch=buffers.scratch)
            assertEquals(empty,shown.pixels.getPixel(240,240))
            assertTrue(shown.targets.all { it<0 })
            assertSame(shown,buffers.publish())
            assertTrue(shown.pixels.sameAs(next.pixels))
            assertArrayEquals(next.targets,shown.targets)
            val index=shown.targets.indexOfFirst { it>=0 }
            assertTrue(index>=0)
            assertEquals(shown.targets[index],shown.pick((index%480+.5f)/480f,(index/480+.5f)/480f))
            shown
        } finally { buffers.close() }
        assertTrue(buffers.scratch.bitmap.isRecycled)
        assertFalse(front.pixels.isRecycled)
        front.pixels.recycle()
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
        val group=InstrumentationRegistry.getArguments().getString("p3Group")
        require(group==null || group.matches(Regex("[a-z0-9-]{1,60}")))
        // Explicit instrumentation run only. Encourage a non-tight layout
        // on the same AVC path; the actual strides are recorded, never assumed.
        val probe=InstrumentationRegistry.getArguments().getString("p3ExportProbe")=="true"
        val receipt=JSONObject().put("group",group).put("probe",probe).put("attempts",JSONArray())
        fun save() {
            if(group!=null) File(app.filesDir,"p3-codec-$group.json").writeText(receipt.toString())
        }
        fun sample(label:String,bitmap:Bitmap) {
            if(group==null) return
            val file=File(app.filesDir,"p3-pages-$group-codec-$label-${UUID.randomUUID()}.png")
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        }
        val began=android.os.SystemClock.elapsedRealtime()
        val observe:(AlbumExport.InputLayout)->Unit={ layout ->
            lastProgress=0
            val planes=JSONArray()
            for(p in layout.planes) planes.put(JSONObject().put("rowStride",p.row).put("pixelStride",p.step)
                .put("position",p.position).put("limit",p.limit))
            val input=JSONObject().put("name",layout.name).put("format",layout.format).put("side",layout.side)
                .put("capacity",layout.capacity).put("submitted",layout.submitted).put("planes",planes)
            input.put("packed",layout.side*layout.side*3/2)
            receipt.getJSONArray("attempts").put(input)
            save()
            assertEquals(3,layout.planes.size)
            assertTrue(layout.submitted in layout.side*layout.side*3/2..layout.capacity)
        }
        val progress:(Int)->Unit={
            assertTrue(it >= lastProgress)
            lastProgress = it
        }
        if(probe) AlbumExport.movie(album,view,movie,{false},onInput=observe,
            sides=intArrayOf(642,644,648,656,672),progress=progress)
        else AlbumExport.movie(album,view,movie,{false},onInput=observe,progress=progress)
        receipt.put("encodeMs",android.os.SystemClock.elapsedRealtime()-began)
        save()
        assertEquals(99, lastProgress)
        assertTrue(receipt.getJSONArray("attempts").length()>0)
        val decoder = MediaExtractor()
        try {
            decoder.setDataSource(movie.path)
            assertEquals(1,decoder.trackCount)
            assertEquals("video/avc",decoder.getTrackFormat(0).getString(android.media.MediaFormat.KEY_MIME))
            decoder.selectTrack(0)
            var count = 0
            var lastSample = -1L
            while (decoder.sampleTime >= 0) {
                assertTrue(decoder.sampleTime > lastSample)
                lastSample = decoder.sampleTime
                count++
                decoder.advance()
            }
            receipt.put("samples",count).put("lastPtsUs",lastSample).put("track",decoder.getTrackFormat(0).toString())
            save()
            assertEquals(240, count)
            assertEquals(14937500L,lastSample)
        } finally { decoder.release() }
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(movie.path)
            val first = checkNotNull(metadata.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST))
            val last = checkNotNull(metadata.getFrameAtTime(receipt.getLong("lastPtsUs"), MediaMetadataRetriever.OPTION_CLOSEST))
            try {
                sample("first",first)
                sample("last",last)
                assertFalse(first.sameAs(last))
                val attempts=receipt.getJSONArray("attempts")
                val side=attempts.getJSONObject(attempts.length()-1).getInt("side")
                for((label,decoded) in listOf("first" to first,"last" to last)) {
                    assertEquals(side,decoded.width)
                    assertEquals(side,decoded.height)
                    val startFrame=label=="first"
                    val state=album.playback(if(startFrame) 0f else 1f,view)
                    val day=if(startFrame) state.previous else state.day
                    val expected=album.frame(state,side,side,java.time.LocalDate.ofEpochDay(day).toString()).pixels
                    try {
                        // Test the visible subject, lower chroma band and very last scanline.
                        // Merely checking the muxed frame count misses truncated UV planes.
                        val errors=JSONObject()
                        for((zone,from) in listOf("image" to 0,"bottom" to side*7/8,"edge" to side-1)) {
                            var error=0L
                            var samples=0
                            for(y in from until side step 3) for(x in 0 until side step 5) {
                                val actual=decoded.getPixel(x,y)
                                val original=expected.getPixel(x,y)
                                for(shift in 0..16 step 8) {
                                    error+=kotlin.math.abs(((actual ushr shift) and 255)-((original ushr shift) and 255))
                                    samples++
                                }
                            }
                            errors.put(zone,error.toDouble()/samples)
                        }
                        receipt.put(label,errors)
                        save()
                        for(zone in listOf("image","bottom","edge")) {
                            assertTrue("$label $zone colour error: $errors",errors.getDouble(zone)<23.0)
                        }
                    } finally { expected.recycle() }
                }
                receipt.put("decoded",true)
                save()
            } finally { first.recycle();last.recycle() }
        } finally { metadata.release() }
    }
}
