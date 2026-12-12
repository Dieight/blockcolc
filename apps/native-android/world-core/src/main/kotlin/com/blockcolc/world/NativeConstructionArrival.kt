package com.blockcolc.world

import java.nio.ByteBuffer

/** Per-instance animation ownership alongside, not inside, the canonical world
 * payload. No second model or second upload is required when the blocks land. */
class NativeConstructionSlice private constructor(private val tags: ByteArray?, val mask: Int) {
    /** -1 selects per-vertex tags for a joined original-glass union. */
    fun waveTag(row: Int): Int = tags?.get(row)?.toInt() ?: -1

    fun bindInstanceRows(rows: ByteBuffer) {
        if (tags == null) {
            require(rows.remaining() == 96)
            rows.putFloat(rows.position() + 92, -1f)
            return
        }
        require(rows.remaining() == tags.size * 96)
        for (i in tags.indices) rows.putFloat(rows.position() + i * 96 + 92, tags[i].toFloat())
    }

    companion object {
        internal fun instances(count: Int, tag: (Int) -> Int): NativeConstructionSlice? {
            var mask = 0
            val tags = ByteArray(count) { row ->
                val wave = tag(row)
                require(wave in 0..NativeConstructionArrival.MAX_WAVES)
                if (wave != 0) mask = mask or (1 shl (wave - 1))
                wave.toByte()
            }
            return if (mask == 0) null else NativeConstructionSlice(tags, mask)
        }
        internal fun vertices(mask: Int): NativeConstructionSlice {
            require(mask in 1 until (1 shl NativeConstructionArrival.MAX_WAVES))
            return NativeConstructionSlice(null, mask)
        }
    }
}

/** Lift the actual target model's newly admitted rows, in at most four waves.
 * The renderer holds only marked owners while playing; offsets of zero are the
 * exact ordinary draw, also used for cold loads and reduced motion. */
class NativeConstructionArrival private constructor(val previousRevision:Long, owners:Set<String>, val mask:Int) {
    val owners: Set<String> = owners.toSet()
    val waveCount:Int get()=Int.SIZE_BITS - mask.countLeadingZeroBits()
    val durationMs:Long get()=(waveCount-1)*STAGGER_MS+FALL_MS

    /** The last sample reaches exactly the pose in the adopted building. */
    fun height(wave:Int,elapsedMs:Long):Float? {
        val time=elapsedMs-wave*STAGGER_MS
        if(time<0)return null
        val progress=(time.toFloat()/FALL_MS).coerceAtMost(1f)
        val remaining = if (progress < .72f) {
            val fall = progress / .72f
            1f - .79f * fall * fall
        } else {
            val seat = (1f - progress) / .28f
            .21f * seat * seat * seat
        }
        return (8f+wave*.9f)*remaining
    }

    companion object {
        const val MAX_WAVES=4
        const val MAX_HEIGHT=11f
        fun forSources(previousRevision: Long, changed: List<NativePacketSource>): NativeConstructionArrival? {
            require(previousRevision >= 0)
            val participating = changed.filter { it.constructionSlices.isNotEmpty() }
            val mask = participating.fold(0) { all, source ->
                source.constructionSlices.values.fold(all) { a, slice -> a or slice.mask }
            }
            return if (mask == 0) null else NativeConstructionArrival(previousRevision, participating.map { it.owner }.toSet(), mask)
        }
        private const val STAGGER_MS=145L
        private const val FALL_MS=720L
    }
}
