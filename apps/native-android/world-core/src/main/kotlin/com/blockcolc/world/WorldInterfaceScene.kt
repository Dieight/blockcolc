package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.*

enum class WorldInterfaceSite { CLOCK, TASKS, STATISTICS, FRIENDS, SETTINGS, STUDY, REPORT }
enum class WorldInterfaceRole { DISPLAY, ACTION, ENTRY, METER, CELL, NAVIGATION }
data class WorldInterfaceObject(val id: String, val role: WorldInterfaceRole, val text: String, val value: String = "",
                                val action: String? = null, val level: Int = 0, val selected: Boolean = false,
                                val rangeStart:Boolean=false,val rangeEnd:Boolean=false,val samples:List<Int> = emptyList(),
                                val position:Int = 0, val count:Int = 0)
enum class WorldInterfaceShot {
    STANDARD, QUICK, ARMED, FOCUS, REST, REPORT, OVERVIEW, GALLERY;
    fun atmosphere(live:NativeAtmosphereFacts):NativeAtmosphereFacts {
        if(this!=OVERVIEW)return live
        val clear=NativeWeatherOverride(NativeWeatherKind.CLEAR,precipitationIntensity=0.0)
        return live.inputs.copy(timeMinutes=720,weather=clear).sample(live.time)
    }
}

data class WorldInterfaceTimeScale(val minutes:Int, val minMinutes:Int, val maxMinutes:Int, val stepMinutes:Int) {
    init {
        require(minMinutes > 0 && maxMinutes >= minMinutes && stepMinutes > 0)
        require(minutes in minMinutes..maxMinutes)
    }
    fun move(fraction:Double):Int {
        val steps = (fraction * minOf(40,maxMinutes-minMinutes) / stepMinutes).roundToInt()
        return (minutes + steps * stepMinutes).coerceIn(minMinutes,maxMinutes)
    }
}
data class WorldInterfaceScene(val site:WorldInterfaceSite, val title:String, val objects:List<WorldInterfaceObject>,
                               val shot:WorldInterfaceShot=WorldInterfaceShot.STANDARD,
                               val timeScale:WorldInterfaceTimeScale?=null, val buildingId:String?=null)

data class WorldInterfaceTarget(val id: String, val action: String, val text: String, val x: Float, val y: Float,
                                val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Coordinates for lettering around the selected real facade or in the occupied room. */
data class WorldInterfaceAnchor(val origin:BlockPoint, val bearing:Double, val scale:Double, val indoors:Boolean,
                                val subject:NativeOrbitTarget?=null,val pivot:BlockPoint=origin,val roomEye:BlockPoint?=null) {
    private val sine=sin(bearing)
    private val cosine=cos(bearing)
    fun point(x:Double,y:Double,z:Double)=BlockPoint(origin.x+scale*(sine*x+cosine*z), origin.y+y*scale,
        origin.z+scale*(-cosine*x+sine*z))
    companion object {
        fun place(site:WorldInterfaceSite,camera:NativeSceneCamera,building:NativeOrbitTarget?,room:NativeInteriorPose?,viewBearing:Double?=null):WorldInterfaceAnchor {
            if(room!=null){
                val eye=room.eye.copy(x=room.eye.x+.74,y=room.eye.y+.33,z=room.eye.z+4.40)
                val centre=room.eye.copy(x=room.eye.x+.16,y=room.eye.y-.25,z=room.eye.z-.42)
                val angle=atan2(eye.z-centre.z,eye.x-centre.x)
                return WorldInterfaceAnchor(centre,angle,.22,true,building,centre,eye)
            }
            val angle=viewBearing?:building?.facadeBearing?:Math.toRadians(72.0)
            val foot=building?.position ?: BlockPoint(camera.target.x,camera.target.y-2,camera.target.z)
            val width=building?.let{abs(sin(angle))*it.width+abs(cos(angle))*it.depth}?:11.0
            val depth=building?.let{(abs(cos(angle))*it.width+abs(sin(angle))*it.depth)*.5}?:0.0
            val scale=(width/10.5).coerceIn(.55,7.5)
            val door=BlockPoint(foot.x+(depth+scale*.42)*cos(angle),foot.y+scale*.12,foot.z+(depth+scale*.42)*sin(angle))
            return WorldInterfaceAnchor(door,angle,scale,false,building,foot.copy(y=foot.y+(building?.height?:7.0)*.28))
        }
    }
}

data class WorldInterfaceFraming(val site:WorldInterfaceSite,val anchor:WorldInterfaceAnchor,val pivot:BlockPoint,
                                 val width:Double,val height:Double,val nearDepth:Double,val shot:WorldInterfaceShot,
                                 val galleryPitchDegrees:Double=34.0, val galleryFit:Double=1.0)
enum class WorldInkType { TIMER, CAPTION, TITLE, NOTE, LABEL, FIGURE, DATE, SKY_CAPTION, SKY_METRIC, SKY_NAV }
enum class WorldInkDetail { MAIN, CAPTION_ABOVE, CAPTION_BELOW, WEEK, ANCHOR, AIR }
data class SiteLettering(val text:String,val center:BlockPoint,val width:Double,val height:Double,
                         val live:Boolean=false,val tint:Int=0xffffff,val graphic:WorldInkGraphic?=null,val brightBackground:Boolean=false,
                         val type:WorldInkType=WorldInkType.LABEL,val plane:WorldInkPlane?=null,
                         val sourceId:String?=null,val detail:WorldInkDetail=WorldInkDetail.MAIN)
data class SiteObject(val obj:WorldInterfaceObject,val center:BlockPoint,val width:Double,val height:Double,val plane:WorldInkPlane?=null)

/** The mesh transform, projected bounds, and ray intersection share this fixed basis.
 * A camera orbit changes the apparent slope and distance of the lettering. */
data class WorldInkPlane(val right:BlockPoint,val up:BlockPoint) {
    constructor(frame:NativeOrbitFrame):this(fromNormal(NativeWorldNavigation.sub(frame.eye,frame.target),0.0,0.0))
    private constructor(other:WorldInkPlane):this(other.right,other.up)
    val normal=NativeWorldNavigation.cross(right,up)
    fun corner(c:BlockPoint,x:Double,y:Double)=BlockPoint(c.x+right.x*x+up.x*y,c.y+right.y*x+up.y*y,c.z+right.z*x+up.z*y)
    fun intersect(ray:NativePickRay,item:SiteObject):Double? {
        val denom=NativeWorldNavigation.dot(normal,ray.direction)
        if(abs(denom)<1e-8)return null
        val c=NativeWorldNavigation.sub(item.center,ray.origin)
        val t=NativeWorldNavigation.dot(normal,c)/denom
        if(t<=0.0)return null
        val offset=BlockPoint(ray.direction.x*t-c.x,ray.direction.y*t-c.y,ray.direction.z*t-c.z)
        return t.takeIf{abs(NativeWorldNavigation.dot(offset,right))<=item.width*.5 && abs(NativeWorldNavigation.dot(offset,up))<=item.height*.5}
    }
    companion object {
        fun fromNormal(direction:BlockPoint,yaw:Double,pitch:Double):WorldInkPlane {
            val back=NativeWorldNavigation.unit(direction)
            val right=NativeWorldNavigation.unit(NativeWorldNavigation.cross(BlockPoint(0.0,1.0,0.0),back))
            val up=NativeWorldNavigation.cross(back,right)
            val angle=Math.toRadians(yaw);val rise=Math.toRadians(pitch)
            fun turn(a:BlockPoint,s:Double,b:BlockPoint,t:Double)=BlockPoint(a.x*s+b.x*t,a.y*s+b.y*t,a.z*s+b.z*t)
            val tiltedRight=turn(right,cos(angle),back,-sin(angle))
            val tiltedNormal=turn(right,sin(angle),back,cos(angle))
            return WorldInkPlane(tiltedRight,turn(up,cos(rise),tiltedNormal,sin(rise)))
        }
    }
}

class WorldInterfaceLayout internal constructor(val scene:WorldInterfaceScene,val framing:WorldInterfaceFraming,
                                                val lettering:List<SiteLettering>, val objects:List<SiteObject>,
                                                val arrival:WorldScreenProjection?=null) {
    fun pick(ray:NativePickRay,plane:WorldInkPlane):Pair<WorldInterfaceObject,Double>? {
        var nearest=Double.POSITIVE_INFINITY
        var hit:WorldInterfaceObject?=null
        for(item in objects){
            val face=item.plane?:plane
            if(NativeWorldNavigation.dot(face.normal,ray.direction)>=-.025)continue
            val distance=face.intersect(ray,item)?:continue
            if(distance<nearest){nearest=distance;hit=item.obj}
        }
        return hit?.let{it to nearest}
    }
    fun targets(orbit:NativeWorldNavigation,width:Int,height:Int,top:Int,world:NativeWorldPickIndex,
                occlusion:WorldInterfaceOcclusion=WorldInterfaceOcclusion()):List<WorldInterfaceTarget> {
        val result=ArrayList<WorldInterfaceTarget>()
        val projection=orbit.projection(width,height)
        val plane=WorldInkPlane(projection.frame)
        val arrived=arrival?.let{p->p.width==width && p.height==height && abs(p.frame.fov-projection.frame.fov)<.001 &&
            (0..2).all{axis->abs(p.frame.eye[axis]-projection.frame.eye[axis])<.001 && abs(p.forward[axis]-projection.forward[axis])<.00001}}==true
        for(item in objects){
            val center=projection.screen(item.center)?:continue
            if(center.first !in 0.0..width.toDouble() || center.second !in 0.0..height.toDouble())continue
            val ray=projection.ray(center.first,center.second)
            val hit=pick(ray,plane)?:continue
            if(hit.first.id!=item.obj.id || !arrived && (occlusion.blocked(ray,hit.second) || world.frontDistance(ray,hit.second-.025)!=null))continue
            val face=item.plane?:plane
            val points=(0..3).mapNotNull{bit->projection.screen(face.corner(item.center,(if(bit and 1==0)-.5 else .5)*item.width,
                (if(bit and 2==0)-.5 else .5)*item.height))}
            if(points.size!=4)continue
            result+=WorldInterfaceTarget(item.obj.id,item.obj.action.orEmpty(),listOf(item.obj.text,item.obj.value).filter{it.isNotBlank()}.joinToString(" "),
                center.first.toFloat(),(center.second+top).toFloat(),max(0.0,points.minOf{it.first}).toFloat(),(top+max(0.0,points.minOf{it.second})).toFloat(),
                min(width.toDouble(),points.maxOf{it.first}).toFloat(),(top+min(height.toDouble(),points.maxOf{it.second})).toFloat())
        }
        return result
    }
}
/** Existing terrain elevation and furniture meshes stop shortcuts through a hillside, desk or wall.
 * The terrain map is reused from precipitation preparation, avoiding a second terrain mesh/BVH. */
class WorldInterfaceOcclusion(private val ground:NativePrecipitationGround?=null,
                              private val room:NativeWorldPickIndex=NativeWorldPickIndex.EMPTY) {
    fun furnitureDistance(ray:NativePickRay)=room.nearestOpaque(ray,18.0)
    fun groundHeight(point:BlockPoint):Double?=ground?.at(point.x,point.z)?.toDouble()
    fun blocked(ray:NativePickRay,distance:Double):Boolean {
        if(room.occluded(ray,distance))return true
        val land=ground?:return false
        val limit=distance-.04
        if(limit<=0.0)return false
        val dy=ray.direction.y;val origin=ray.origin
        val endY=origin.y+dy*limit
        if(min(origin.y,endY)>land.maxY+.18)return false
        val start=if(dy<-.00001 && origin.y>land.maxY+.18) ((land.maxY+.18-origin.y)/dy).coerceIn(0.0,limit) else 0.0
        val stride=(min(land.spanX/land.texture.width,land.spanZ/land.texture.height)*.42).coerceIn(.25,1.2)
        val samples=ceil((limit-start)/stride).toInt().coerceIn(1,512)
        for(i in 0..samples){
            val t=start+(limit-start)*i/samples
            val x=origin.x+ray.direction.x*t;val z=origin.z+ray.direction.z*t
            if(x>=land.minX && x<=land.minX+land.spanX && z>=land.minZ && z<=land.minZ+land.spanZ &&
                land.at(x,z)>origin.y+dy*t+.18)return true
        }
        return false
    }
}
