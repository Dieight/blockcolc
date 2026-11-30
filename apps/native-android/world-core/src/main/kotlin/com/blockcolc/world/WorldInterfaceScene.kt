package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import com.blockcolc.world.generation.BlockTransform
import kotlin.math.*

enum class WorldInterfaceSite(val bearing: Double, val pitch: Double) {
    CLOCK(48.0, 31.0), TASKS(16.0, 38.0), STATISTICS(84.0, 44.0), FRIENDS(126.0, 31.0),
    SETTINGS(174.0, 37.0), STUDY(90.0, 24.0), REPORT(57.0, 35.0)
}
enum class WorldInterfaceRole { DISPLAY, ACTION, ENTRY, METER, CELL, NAVIGATION }
data class WorldInterfaceObject(val id: String, val role: WorldInterfaceRole, val text: String, val value: String = "",
                                val action: String? = null, val level: Int = 0, val selected: Boolean = false)
data class WorldInterfaceScene(val site: WorldInterfaceSite, val title: String, val objects: List<WorldInterfaceObject>)
data class WorldInterfaceTarget(val id: String, val action: String, val text: String, val x: Float, val y: Float,
                                val left: Float, val top: Float, val right: Float, val bottom: Float)

/** A district is planted outside a real building's footprint. Its compass alignment stays fixed
 * as the user walks the camera around it. Desk miniatures instead sit on the physical desktop. */
data class WorldInterfaceAnchor(val origin: BlockPoint, val bearing: Double, val scale: Double, val indoors: Boolean) {
    val transform = BlockTransform.translation(origin.x, origin.y, origin.z) *
        BlockTransform.rotationY(PI / 2 - bearing) * scale(scale, scale, scale)
    fun point(x: Double, y: Double, z: Double) = transform.point(BlockPoint(x,y,z))
    companion object {
        fun place(site: WorldInterfaceSite, camera: NativeSceneCamera, building: NativeOrbitTarget?, room: NativeInteriorPose?): WorldInterfaceAnchor {
            if (room != null) return WorldInterfaceAnchor(BlockPoint(room.eye.x, room.eye.y - .61, room.eye.z - 1.62), PI/2, .078, true)
            val a = Math.toRadians(site.bearing)
            val base = building?.position ?: BlockPoint(camera.target.x, 0.0, camera.target.z)
            val unit = building?.let { (min(it.width, it.depth) / 10).coerceIn(.8, 1.6) } ?: 1.0
            val front = building?.let { (abs(cos(a))*it.width + abs(sin(a))*it.depth)/2 + 1.3*unit } ?: 0.0
            return WorldInterfaceAnchor(BlockPoint(base.x + front*cos(a), base.y+.15, base.z+front*sin(a)), a, unit, false)
        }
    }
}
private fun scale(w: Double, h: Double, d: Double) = BlockTransform.fromElements(doubleArrayOf(
    w,0.0,0.0,0.0, 0.0,h,0.0,0.0, 0.0,0.0,d,0.0, 0.0,0.0,0.0,1.0))

data class WorldInterfaceFraming(val site: WorldInterfaceSite, val anchor: WorldInterfaceAnchor,
                                 val pivot: BlockPoint, val width: Double, val height: Double, val nearDepth: Double)
internal data class SiteBox(val x: Double,val y: Double,val z: Double,val w: Double,val h: Double,val d: Double,val color: Int)
internal data class SiteLettering(val text:String,val x:Double,val y:Double,val z:Double,val w:Double,val h:Double,val live:Boolean=false)
internal data class SiteObject(val obj:WorldInterfaceObject,val x:Double,val y:Double,val z:Double,val w:Double,val h:Double,val d:Double)

/** One layout supplies the packet compiler, pick rays, accessibility projection and the shot. */
class WorldInterfaceLayout internal constructor(val framing:WorldInterfaceFraming, internal val boxes:List<SiteBox>,
                                                internal val lettering:List<SiteLettering>, internal val objects:List<SiteObject>) {
    private val anchor get() = framing.anchor
    private fun intersect(ray: NativePickRay, item: SiteObject): Double? {
        val ox=ray.origin.x-anchor.origin.x
        val oz=ray.origin.z-anchor.origin.z
        val c=cos(anchor.bearing);val s=sin(anchor.bearing)
        val origin=doubleArrayOf((ox*s-oz*c)/anchor.scale, (ray.origin.y-anchor.origin.y)/anchor.scale, (ox*c+oz*s)/anchor.scale)
        val direction=doubleArrayOf((ray.direction.x*s-ray.direction.z*c)/anchor.scale, ray.direction.y/anchor.scale, (ray.direction.x*c+ray.direction.z*s)/anchor.scale)
        val center=doubleArrayOf(item.x,item.y,item.z)
        val half=doubleArrayOf(item.w/2,item.h/2,item.d/2)
        var near=0.0;var far=Double.POSITIVE_INFINITY
        for (axis in 0..2) {
            val lo=center[axis]-half[axis]-origin[axis];val hi=center[axis]+half[axis]-origin[axis]
            if(abs(direction[axis])<1e-9){if(lo>0||hi<0)return null}
            else {val a=lo/direction[axis];val b=hi/direction[axis];near=max(near,min(a,b));far=min(far,max(a,b));if(near>far)return null}
        }
        return near
    }
    fun pick(ray: NativePickRay): Pair<WorldInterfaceObject,Double>? = objects.asSequence()
        .mapNotNull { item -> intersect(ray,item)?.let { item.obj to it } }.minByOrNull { it.second }
    fun targets(orbit:NativeWorldNavigation,width:Int,height:Int,top:Int,world:NativeWorldPickIndex):List<WorldInterfaceTarget> {
        val result=ArrayList<WorldInterfaceTarget>()
        for (item in objects) {
            val center=orbit.screen(anchor.point(item.x,item.y,item.z+item.d*.45),width,height) ?: continue
            if(center.first !in 0.0..width.toDouble() || center.second !in 0.0..height.toDouble())continue
            val ray=orbit.ray(center.first,center.second,width,height)
            val hit=pick(ray) ?: continue
            if(hit.first.id!=item.obj.id || world.occluded(ray,hit.second) || (world.pick(ray)?.distance ?: Double.POSITIVE_INFINITY)<hit.second-.02)continue
            val corners=(0..7).mapNotNull { mask ->
                orbit.screen(anchor.point(item.x+(if(mask and 1==0)-.5 else .5)*item.w,
                    item.y+(if(mask and 2==0)-.5 else .5)*item.h,item.z+(if(mask and 4==0)-.5 else .5)*item.d),width,height)
            }
            if(corners.isEmpty())continue
            result+=WorldInterfaceTarget(item.obj.id,item.obj.action.orEmpty(),listOf(item.obj.text,item.obj.value).filter{it.isNotBlank()}.joinToString(" "),
                center.first.toFloat(),(center.second+top).toFloat(),max(0.0,corners.minOf{it.first}).toFloat(),(top+max(0.0,corners.minOf{it.second})).toFloat(),
                min(width.toDouble(),corners.maxOf{it.first}).toFloat(),(top+min(height.toDouble(),corners.maxOf{it.second})).toFloat())
        }
        return result
    }
}

