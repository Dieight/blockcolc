package com.blockcolc.world

/** Small, temporary groups of blocks that lead into an already compiled
 * building update. No extra world mesh or intermediate save is needed. */
class NativeConstructionArrival(val previousRevision:Long,waves:List<NativePacketSource>) {
    val waves=waves.toList()
    init {
        require(previousRevision>=0&&this.waves.size in 1..MAX_WAVES)
        require(this.waves.all{it.owner==PacketOwners.CONSTRUCTION_WAVE&&it.world!=null})
    }
    val durationMs:Long get()=(waves.size-1)*STAGGER_MS+FALL_MS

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
        const val MAX_BLOCKS=32
        private const val STAGGER_MS=145L
        private const val FALL_MS=720L
    }
}
