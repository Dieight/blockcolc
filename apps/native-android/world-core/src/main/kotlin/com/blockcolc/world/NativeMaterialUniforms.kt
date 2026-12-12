package com.blockcolc.world

/** The sky uses xyz columns for its gradient and celestial position. Solid
 * surfaces reuse the dormant gradient slots for weather and ground bounds.
 * The w channels retain the role, direct colour policy and exposure. */
object NativeMaterialUniforms {
    /** The dark maquette carries a 0.22 lamp floor even at noon. Do not
     * mistake it for twilight or move daylight pigment values. */
    fun nightPhase(nightFactor:Float):Float {
        val t=((nightFactor-.22f)/.78f).coerceIn(0f,1f)
        return t*t*(3f-2f*t)
    }
    fun pack(role:NativeSkyRole?,sky:NativeSkyState?,exposure:Float,direct:Boolean,toneMapped:Boolean,
        weather:NativeSurfaceWeather=NativeSurfaceWeather.DRY,weatherBounds:List<Double>?=null,season:SeasonalPalette?=null,terrainWater:Boolean=false,nightFactor:Float=0f):FloatArray {
        require(exposure.isFinite()&&exposure in .01f..100f)
        val data=FloatArray(16)
        if(role==NativeSkyRole.DOME){val gradient=checkNotNull(sky).gradient
            for((column,color)in listOf(gradient.horizon,gradient.zenith,gradient.lower).withIndex()){
                data[column*4]=color.red;data[column*4+1]=color.green;data[column*4+2]=color.blue
            };data[3]=1f
        }else if(role!=null)data[3]=2f
        else if(weatherBounds!=null){
            data[0]=weather.snow;data[1]=weather.wet
            data[4]=weatherBounds[0].toFloat();data[5]=weatherBounds[1].toFloat()
            data[8]=weatherBounds[2].toFloat();data[9]=weatherBounds[3].toFloat()
        }
        // The dome needs all of column zero. On surfaces its xy channels
        // carry weather; z was spare, so no material or texture is added.
        if(role==null)data[2]=nightPhase(nightFactor)
        val direction=when(role){NativeSkyRole.SUN->checkNotNull(sky).sunDirection;NativeSkyRole.MOON->checkNotNull(sky).moonDirection;else->null}
        val radius=NativeSky.RADIUS*NativeSky.CELESTIAL_RATIO
        data[12]=((direction?.x?:0.0)*radius).toFloat();data[13]=((direction?.y?:0.0)*radius).toFloat();data[14]=((direction?.z?:0.0)*radius).toFloat()
        // Solids have no celestial position. Reuse that column so the
        // instanced program stays inside Filament's parameter budget.
        if (role == null && season != null) {
            data[12] = season.firstChannel(terrainWater)
            data[13] = season.summer
            data[14] = season.autumn
            data[15] = season.winter
        }
        data[7]=exposure;data[11]=if(!direct)0f else if(toneMapped)1f else 2f
        return data
    }
}
