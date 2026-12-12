package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.*

/** A single selection light follows the installed silhouette. The material never outlines voxel seams. */
class WorldContourLight {
    data class Sample(val opacity:Float,val warmth:Float) {
        val featherWidth get() = .28f + .72f * opacity
    }
    private var shot:WorldInterfaceShot?=null
    private var selectedAt=0L
    private var releasedAt=0L
    private var releaseFrom=0f
    private var drag:Float?=null
    fun change(next:WorldInterfaceShot?,now:Long){
        if(next==shot)return
        releaseFrom=sample(now,false).opacity
        releasedAt=now;selectedAt=now;shot=next;drag=null
    }
    fun drag(fraction:Float?){drag=fraction?.coerceIn(0f,1f)}
    fun sample(now:Long,stationary:Boolean):Sample {
        val seconds=(now-selectedAt).coerceAtLeast(0)/1e9
        if (shot == WorldInterfaceShot.QUICK || shot == WorldInterfaceShot.ARMED) {
            drag?.let { return Sample(.65f + .30f * it, .40f + .50f * it) }
        }
        return when(shot){
            WorldInterfaceShot.QUICK -> Sample(if(stationary).61f else (.61+.14*sin(seconds*2*PI/3.8)).toFloat(),.40f)
            WorldInterfaceShot.ARMED -> Sample(if(stationary).76f else (.74+.045*cos(seconds*2*PI/3.8)).toFloat(),.72f)
            WorldInterfaceShot.FOCUS -> Sample(if(stationary)0f else releaseFrom*(1-((now-releasedAt)/390_000_000.0).coerceIn(0.0,1.0)).toFloat(),.52f)
            else -> Sample(0f,.40f)
        }
    }
}

/** Intermediate outdoor material and sky uniforms, independent of clock, weather-provider and saved state. */
object WorldDaylightFlight {
    fun mix(from:NativeSceneEnvironment,to:NativeSceneEnvironment,fraction:Double):NativeSceneEnvironment {
        if(fraction<=0.0)return from
        if(fraction>=1.0)return to
        require(from.directColor==to.directColor)
        val t=(fraction*fraction*(3.0-2.0*fraction)).toFloat()
        fun f(a:Float,b:Float)=a+(b-a)*t
        fun rgb(a:LinearRgb,b:LinearRgb)=LinearRgb(f(a.red,b.red),f(a.green,b.green),f(a.blue,b.blue))
        fun vec(a:List<Float>,b:List<Float>)=a.indices.map{f(a[it],b[it])}
        fun direction(a:BlockPoint,b:BlockPoint):BlockPoint {
            val dot=NativeWorldNavigation.dot(a,b).coerceIn(-1.0,1.0)
            if(dot>.9998)return NativeWorldNavigation.unit(BlockPoint(f(a.x.toFloat(),b.x.toFloat()).toDouble(),f(a.y.toFloat(),b.y.toFloat()).toDouble(),f(a.z.toFloat(),b.z.toFloat()).toDouble()))
            val theta=acos(dot)
            val tangent=if(dot<-.9998)NativeWorldNavigation.unit(NativeWorldNavigation.cross(a,if(abs(a.y)<.9)BlockPoint(0.0,1.0,0.0) else BlockPoint(1.0,0.0,0.0)))
                else NativeWorldNavigation.unit(BlockPoint(b.x-dot*a.x,b.y-dot*a.y,b.z-dot*a.z))
            return NativeWorldNavigation.unit(BlockPoint(a.x*cos(theta*t)+tangent.x*sin(theta*t),a.y*cos(theta*t)+tangent.y*sin(theta*t),a.z*cos(theta*t)+tangent.z*sin(theta*t)))
        }
        fun norm(a:List<Float>,b:List<Float>):List<Float>{
            fun point(v:List<Float>)=BlockPoint(v[0].toDouble(),v[1].toDouble(),v[2].toDouble())
            val d=direction(point(a),point(b));return listOf(d.x.toFloat(),d.y.toFloat(),d.z.toFloat())
        }
        fun night(a:NightField,b:NightField)=b.copy(stars=f(a.stars,b.stars),galaxy=f(a.galaxy,b.galaxy),aurora=f(a.aurora,b.aurora),
            gain=f(a.gain,b.gain),density=f(a.density,b.density),meteor=f(a.meteor,b.meteor))
        val old=from.lighting;val dest=to.lighting
        val lights=dest.lights.mapIndexed { i,b ->
            val a=old.lights.getOrNull(i)?.takeIf{it.type==b.type}?:return@mapIndexed b
            b.copy(color=vec(a.color,b.color),groundColor=vec(a.groundColor,b.groundColor),intensity=f(a.intensity,b.intensity),
                direction=if(b.type=="PointLight")b.direction else norm(a.direction,b.direction),position=vec(a.position,b.position))
        }
        val fog=dest.fog?.let{b->old.fog?.let{a->SourceFog(vec(a.color,b.color),f(a.near,b.near),f(a.far,b.far))}?:b}
        val lighting=dest.copy(clearColor=vec(old.clearColor,dest.clearColor),exposure=f(old.exposure,dest.exposure),lights=lights,fog=fog)
        val surface=to.surfaceState?.let{b->from.surfaceState?.let{a->
            b.copy(nightFactor=f(a.nightFactor,b.nightFactor),clearSky=f(a.clearSky,b.clearSky),night=night(a.night,b.night))
        }?:b}
        val sky=to.sky?.let{b->from.sky?.let{a->
            b.copy(gradient=NativeSkyGradient(rgb(a.gradient.zenith,b.gradient.zenith),rgb(a.gradient.horizon,b.gradient.horizon),rgb(a.gradient.lower,b.gradient.lower)),
                sunDirection=direction(a.sunDirection,b.sunDirection),moonDirection=direction(a.moonDirection,b.moonDirection),
                sunColor=rgb(a.sunColor,b.sunColor),moonColor=rgb(a.moonColor,b.moonColor),opacity=f(a.opacity,b.opacity),
                sunVisible=if(t<.5f)a.sunVisible else b.sunVisible,moonVisible=if(t<.5f)a.moonVisible else b.moonVisible,
                night=night(a.night,b.night))
        }?:b}
        val cloud=to.cloudColor?.let{b->from.cloudColor?.let{a->rgb(a,b)}?:b}
        return NativeSceneEnvironment(lighting,surface,cloud,sky,to.fogProjection,to.directColor,if(t<.5f)from.storm else to.storm)
    }
}
