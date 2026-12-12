package com.blockcolc.world

data class WorldInkVisibility(val structure:Float,val readout:Float)

/** The old physical ink stays in its world positions while its touch targets are already revoked.
 * Confirming or revisiting a duration keeps the readout on both sides of the GPU owner exchange. */
class WorldInkHandoff(private val start:Long,private val old:WorldInkVisibility,
                      private val keepTime:Boolean,private val stationary:Boolean) {
    fun finished(time:Long)=stationary || time-start>=220_000_000L
    fun outgoing(time:Long):WorldInkVisibility {
        val alpha=if(stationary)0f else 1f-smooth((time-start)/220_000_000.0)
        return WorldInkVisibility(old.structure*alpha,if(keepTime)old.readout else old.readout*alpha)
    }
    companion object {
        // Check the installed clock, not just the last requested shot: Back can
        // reverse a push before its replacement packets have been adopted.
        fun sharesDuration(previous: WorldInterfaceScene?, next: WorldInterfaceScene): Boolean =
            previous?.site == WorldInterfaceSite.CLOCK && next.site == WorldInterfaceSite.CLOCK &&
                previous.buildingId == next.buildingId && previous.timeScale != null && next.timeScale != null

        private fun smooth(x:Double):Float {
            val p=x.coerceIn(0.0,1.0)
            return (p*p*(3-2*p)).toFloat()
        }
        fun arrival(travel:Double,age:Long,keepTime:Boolean,stationary:Boolean):WorldInkVisibility{
            if(stationary)return WorldInkVisibility(1f,1f)
            val camera=if(keepTime)smooth((travel-.24)/.55) else smooth((travel-.65)/.33)
            val alpha=camera*smooth(age/150_000_000.0)
            return WorldInkVisibility(alpha,if(keepTime)1f else alpha)
        }
    }
}
