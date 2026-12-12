package com.blockcolc.world

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class NativeMaterialUniformsTest {
    @Test fun twilightUsesOnlyTheUnusedSurfaceChannelAndLeavesTheSkyAndNoonIntact() {
        val sky=checkNotNull(sample().sky)
        fun packed(role:NativeSkyRole?,night:Float)=NativeMaterialUniforms.pack(role,sky,1.12f,true,true,nightFactor=night)
        val noon=packed(null,0f)
        assertArrayEquals(noon,packed(null,.22f),0f)
        val dark=packed(null,1f)
        assertEquals(1f,dark[2],1e-6f)
        assertEquals(.5f,packed(null,.61f)[2],1e-6f)
        for(i in noon.indices)if(i!=2)assertEquals(noon[i],dark[i],0f)
        for(role in NativeSkyRole.entries)assertArrayEquals(packed(role,0f),packed(role,1f),0f)
    }

    private fun sample(quality:NativeLightingQuality=NativeLightingQuality.HIGH)=NativeEnvironment.sample(1_792_886_400_000L,
        TimeZone.getTimeZone("UTC"),quality,40.0,240.0,100.0,override=NativeWeatherOverride(NativeWeatherKind.CLEAR))
    @Test fun directExposureAndMaterialPolicyUseOnlyPreviouslyUnusedSkyChannels(){
        val sky=checkNotNull(sample().sky)
        for(role in listOf(null)+NativeSkyRole.entries){
            val legacy=NativeMaterialUniforms.pack(role,sky,1.1f,false,true)
            val direct=NativeMaterialUniforms.pack(role,sky,1.6f,true,true)
            assertEquals(16,direct.size);assertEquals(1.6f,direct[7],0f);assertEquals(1f,direct[11],0f)
            for(i in 0..15)if(i !in listOf(7,11))assertEquals("$role channel $i",legacy[i],direct[i],0f)
            assertEquals(0f,legacy[11],0f)
        }
        assertEquals(2f,NativeMaterialUniforms.pack(null,null,1f,true,false)[11],0f)
        assertThrows(IllegalArgumentException::class.java){NativeMaterialUniforms.pack(null,null,Float.NaN,true,true)}
    }

    @Test fun snowTiersAndWetnessUseOnlySurfaceChannelsAndLeaveTheSkyUntouched() {
        val date="2026-10-26"
        fun state(kind:NativeWeatherKind,intensity:Double,storm:Boolean=false)=NativeSurfaceWeather.from(
            NativeEnvironment.externalWeather(date,NativeWeatherOverride(kind,storm,precipitationIntensity=intensity)))
        val tiers=listOf(.03,.12,.35,.84).map{state(NativeWeatherKind.SNOW,it).snow}
        assertTrue(tiers.zipWithNext().all{(a,b)->a>0f&&b>a})
        assertTrue(state(NativeWeatherKind.RAIN,.12).wet<state(NativeWeatherKind.RAIN,1.0,storm=true).wet)
        assertEquals(NativeSurfaceWeather.DRY,state(NativeWeatherKind.CLEAR,0.0))
        val weather=state(NativeWeatherKind.SNOW,.35)
        val bounds=listOf(-10.0,-12.0,20.0,25.0)
        val sky=checkNotNull(sample().sky)
        val surface=NativeMaterialUniforms.pack(null,null,1.6f,true,true,weather,bounds)
        assertEquals(listOf(weather.snow,0f,-10f,-12f,20f,25f),listOf(0,1,4,5,8,9).map(surface::get))
        assertEquals(1.6f,surface[7],0f)
        assertArrayEquals(NativeMaterialUniforms.pack(NativeSkyRole.DOME,sky,1f,true,true),
            NativeMaterialUniforms.pack(NativeSkyRole.DOME,sky,1f,true,true,weather,bounds),0f)
    }
    @Test fun celestialAndDomePoliciesMatchTheFormalMaterialsWithoutChangingSkyCoordinates(){
        val sky=checkNotNull(sample().sky);val source=NativeSkyCompiler().prepare(false);val materials=checkNotNull(source.world).materials.map(::JSONObject)
        for((index,role)in NativeSkyRole.entries.withIndex()){
            assertEquals(role==NativeSkyRole.DOME,materials[index].getBoolean("toneMapped"))
            val data=NativeMaterialUniforms.pack(role,sky,1.4f,true,materials[index].getBoolean("toneMapped"))
            assertEquals(if(role==NativeSkyRole.DOME)1f else 2f,data[3],0f)
            assertEquals(if(role==NativeSkyRole.DOME)1f else 2f,data[11],0f)
            val direction=if(role==NativeSkyRole.SUN)sky.sunDirection else sky.moonDirection
            if(role!=NativeSkyRole.DOME){val radius=NativeSky.RADIUS*NativeSky.CELESTIAL_RATIO
                assertEquals((direction.x*radius).toFloat(),data[12],0f);assertEquals((direction.y*radius).toFloat(),data[13],0f);assertEquals((direction.z*radius).toFloat(),data[14],0f)}
        }
    }
    @Test fun samplingKeepsTheColourPathTiedToTheQualityAndCannotMutateEarlierUniformBlocks(){
        assertTrue(sample(NativeLightingQuality.LOW).uniforms().directColor)
        assertTrue(sample(NativeLightingQuality.BALANCED).uniforms().directColor)
        assertFalse(sample().uniforms().directColor)
        val first=NativeMaterialUniforms.pack(null,null,1f,true,true);first[7]=99f
        assertEquals(1f,NativeMaterialUniforms.pack(null,null,1f,true,true)[7],0f)
        assertEquals(0f,NativeColorEncoding.srgb(0f),0f);assertEquals(1f,NativeColorEncoding.srgb(1f),1e-5f)
        assertThrows(IllegalArgumentException::class.java){NativeColorEncoding.srgb(Float.NaN)}
    }
}
