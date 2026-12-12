package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.*

/** Immutable capture of the exact projection submitted to the GPU. Safe for a geometry worker
 * and for hit-testing a touch down while the render thread starts its next frame. */
class WorldScreenProjection(val frame:NativeOrbitFrame,val width:Int,val height:Int,
                            val orthographic:Boolean,val eyeOffset:Double) {
    val forward=NativeWorldNavigation.unit(NativeWorldNavigation.sub(frame.target,frame.eye))
    val right=NativeWorldNavigation.unit(NativeWorldNavigation.cross(forward,BlockPoint(0.0,1.0,0.0)))
    val up=NativeWorldNavigation.cross(right,forward)
    private val scale=tan(frame.fov*PI/360)
    init{require(width>0 && height>0)}
    fun screen(point:BlockPoint):Pair<Double,Double>? {
        val delta=NativeWorldNavigation.sub(point,frame.eye)
        val depth=NativeWorldNavigation.dot(delta,forward)
        if(depth+(if(orthographic)eyeOffset else 0.0)<=0)return null
        val span=scale*(if(orthographic)frame.distance else depth)
        return width*.5+NativeWorldNavigation.dot(delta,right)*height/(2*span) to height*.5-NativeWorldNavigation.dot(delta,up)*height/(2*span)
    }
    fun ray(x:Double,y:Double):NativePickRay {
        val px=(2*x-width)*scale/height
        val py=(1-2*y/height)*scale
        val off=BlockPoint(right.x*px+up.x*py,right.y*px+up.y*py,right.z*px+up.z*py)
        val e=frame.eye
        if(orthographic)return NativePickRay(BlockPoint(e.x-forward.x*eyeOffset+off.x*frame.distance,
            e.y-forward.y*eyeOffset+off.y*frame.distance,e.z-forward.z*eyeOffset+off.z*frame.distance),forward)
        return NativePickRay(e,NativeWorldNavigation.unit(BlockPoint(forward.x+off.x,forward.y+off.y,forward.z+off.z)))
    }
    fun at(x:Double,y:Double,depth:Double):BlockPoint {
        val ray=ray(x,y)
        val t=depth/NativeWorldNavigation.dot(ray.direction,forward)
        return BlockPoint(ray.origin.x+t*ray.direction.x,ray.origin.y+t*ray.direction.y,ray.origin.z+t*ray.direction.z)
    }
}
