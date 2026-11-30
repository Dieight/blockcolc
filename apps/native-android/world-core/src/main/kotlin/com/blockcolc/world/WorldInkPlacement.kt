package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.*

/** Choose physical ink positions for the arrival shot. This runs on world preparation, once
 * per scene/viewport. Afterwards the anchors stay in the town; orbiting introduces real
 * parallax and intervening meshes can occlude them. */
class WorldInkPlacement(private val camera:NativeSceneCamera,private val homes:List<NativeOrbitTarget>,
                        private val room:NativeInteriorPose?,private val width:Int,private val height:Int,
                        private val world:NativeWorldPickIndex,private val occlusion:WorldInterfaceOcclusion,private val meshes:List<NativePacketSource> = emptyList()) {
    private data class Mark(val x:Double,val y:Double,val w:Double,val h:Double,val depth:Double=1.0)
    fun place(layout:WorldInterfaceLayout):WorldInterfaceLayout{
        if(width<=0 || height<=0)return layout
        val orbit=NativeWorldNavigation(camera,homes,width.toDouble()/height)
        orbit.interior(room)
        orbit.interfaceFraming(layout.framing)
        orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,layout.framing.anchor.subject?.id),true)
        val projection=orbit.projection(width,height)
        val framing=layout.framing
        val shot=framing.shot
        val short=min(width,height).toDouble()
        val near=if(room==null).6 else .18
        val subject=if(room!=null) 3.5 else max(near*2,projection.frame.distance-framing.nearDepth)
        // Only geometry between the eye and the lettering can occlude it. Keep the nearby
        // backdrop for material contrast; distant sky uses the bright-background treatment.
        val backdropLimit=if(room!=null)18.0 else max(30.0,projection.frame.distance*1.75+framing.nearDepth)
        val depth=if(meshes.isEmpty())null else WorldMeshDepth(projection,144,includeTone=shot!=WorldInterfaceShot.OVERVIEW,maxDepth=backdropLimit).apply{for(mesh in meshes)add(mesh)}
        val viewportSlope=2*tan(projection.frame.fov*PI/360)/height
        val body=layout.objects.map{it.obj}
        val cells=body.filter{it.role==WorldInterfaceRole.CELL}
        val hero=body.firstOrNull{it.role==WorldInterfaceRole.DISPLAY}
        val ordinary=body.filter{it!==hero && it.role!=WorldInterfaceRole.CELL}
        val wide=width>height
        fun actions(items:List<WorldInterfaceObject>,item:WorldInterfaceObject,top:Double,bottom:Double):Mark{
            val i=max(0,items.indexOf(item))
            val cols=if(wide)min(4,max(1,items.size)) else if(items.size==1)1 else 2
            val rows=max(1,(items.size+cols-1)/cols)
            val x=(i%cols+.5)/cols
            val y=if(rows==1)(bottom+top)*.5 else top+(bottom-top)*(i/cols)/(rows-1)
            return Mark(x,y,.85/cols,(if(wide).125 else .153).coerceAtMost((bottom-top+.10)*height/short/rows),.72+i/cols*.015)
        }
        fun mark(o:WorldInterfaceObject):Mark{
            val close=shot in setOf(WorldInterfaceShot.QUICK,WorldInterfaceShot.ARMED,WorldInterfaceShot.FOCUS,WorldInterfaceShot.REST)
            if(close){
                if(o===hero)return Mark(if(wide).23 else .27,if(shot==WorldInterfaceShot.FOCUS).676 else .617,
                    if(wide).37 else .55,if(shot==WorldInterfaceShot.FOCUS).175 else .24,.63)
                if(o.id=="clock/scale")return Mark(if(wide).22 else .26,.695,if(wide).255 else .45,.073,.60)
                if(o.id=="clock/info")return Mark(.771,.195,if(wide).27 else .39,.18,.99)
                if(o.action=="timer/start")return Mark(if(wide).22 else .27,.787,if(wide).31 else .47,.102,.60)
                if(o.action=="open/end")return Mark(if(wide).34 else .63,.755,.25,.08,.60)
                return actions(ordinary.filterNot{it.id in setOf("clock/scale","clock/info")||it.action=="timer/start"},o,.64,.87)
            }
            if(shot==WorldInterfaceShot.GALLERY){
                return when(o.id){
                    "gallery/subject" -> {
                        val x=if(wide).30 else .43;val y=if(wide).22 else .25
                        val base=Mark(x,y,if(wide).43 else .66,.168,.80)
                        val raster=depth?:return base
                        listOf(base,base.copy(x=x+.08),base.copy(x=x-.05,y=y+.025),base.copy(y=y-.026))
                            .minBy{m->raster.backdrop(m.x*width,m.y*height,m.w*width*.43,m.h*short*.46).second+
                                9.0*(abs(m.x-x)+abs(m.y-y))}
                    }
                    "gallery/previous" -> Mark(.17,.79,if(wide).16 else .28,.15,.73)
                    "gallery/next" -> Mark(.82,.79,if(wide).16 else .28,.15,.73)
                    "gallery/track" -> Mark(.5,.805,if(wide).31 else .39,.12,.74)
                    "gallery/exit" -> Mark(.50,.915,.37,.103,.69)
                    else -> actions(ordinary.filterNot{it.id in setOf("gallery/previous","gallery/next","gallery/track","gallery/exit")},o,.65,.705)
                }
            }
            if(shot==WorldInterfaceShot.OVERVIEW){
                if(o===hero)return Mark(.36,.17,.64,.205,.94)
                if(o.id=="overview/goal")return Mark(.26,.31,.43,.141,.87)
                if(o.id=="overview/buildings")return Mark(.73,.31,.43,.141,.89)
                val routes=ordinary.filter{it.id.startsWith("nav/")}
                if(o in routes){
                    val i=routes.indexOf(o)
                    if(wide)return Mark((i+.5)/routes.size,.73,.87/routes.size,.17,.76+i*.012)
                    val top=min(3,routes.size)
                    val second=routes.size-top
                    val x=if(i<top)(i+.5)/top else (i-top+.5)/second
                    return Mark(x,if(i<top).625+abs(x-.5)*.08 else .755-abs(x-.5)*.04,if(i<top).29 else .37,.148,.77+i*.012)
                }
                val links=ordinary.filterNot{it in routes || it.id in setOf("overview/goal","overview/buildings")}
                return if(routes.isNotEmpty())actions(links,o,.86,.93) else actions(links,o,.68,.86)
            }
            if(o===hero && room!=null)return Mark(.39,.325,if(wide).43 else .65,.134,.42)
            if(o===hero)return Mark(if(wide).28 else .46,.15,if(wide).47 else .77,.168,.94)
            if(o.role==WorldInterfaceRole.CELL){
                val i=cells.indexOf(o)
                val cellW=if(wide).073 else .122
                return Mark(.5+(i%7-3)*cellW,.239+(i/7)*.047,cellW*.86,if(wide).062 else .084,.88+i/7*.014)
            }
            return actions(ordinary,o,if(wide).65 else .661,if(wide).90 else .892)
        }
        data class Position(val center:BlockPoint,val width:Double,val height:Double,val bright:Boolean)
        fun position(m:Mark):Position{
            val x=m.x*width;val y=m.y*height
            fun frontAt(px:Double,py:Double):Double {
                val ray=projection.ray(px,py)
                val forward=NativeWorldNavigation.dot(ray.direction,projection.forward)
                val distance=(subject*m.depth+projection.eyeOffset)/forward
                val nearest=if(depth!=null)distance else world.frontDistance(ray,distance)?:distance
                var limit=min(nearest,distance)
                if(occlusion.blocked(ray,limit)){
                    var low=0.0;var high=limit
                    repeat(8){val mid=(low+high)*.5;if(occlusion.blocked(ray,mid))high=mid else low=mid}
                    limit=low
                }
                return (limit-min(if(room!=null).25 else 1.75,limit*.10)).coerceAtLeast(near)*forward
            }
            // A roof can cover the last word while the centre ray is clear. Check the complete
            // physical lettering footprint at both ends, upper/lower edges and the centre.
            var safe=subject*m.depth-min(if(room!=null).25 else 1.75,subject*m.depth*.10)
            if(depth==null){
                safe=Double.POSITIVE_INFINITY
                for(column in -1..1)for(row in -1..1)safe=min(safe,frontAt(x+column*m.w*width*.52,y+row*m.h*short*.53))
            }else depth.let{map->
                val surface=map.nearest(x,y,m.w*width*.55,m.h*short*.58)
                if(surface.isFinite())safe=min(safe,(surface-min(1.65,surface*.12)).coerceAtLeast(.11))
            }
            // Keep the whole readout above the walking surface. A passing cow or sheep should not erase digits.
            if(room==null && shot in setOf(WorldInterfaceShot.QUICK,WorldInterfaceShot.ARMED,WorldInterfaceShot.FOCUS,WorldInterfaceShot.REST) && m.y>.48){
                fun clearsLivestock(d:Double):Boolean {
                    val point=projection.at(x,y,d)
                    val level=occlusion.groundHeight(point)?:framing.anchor.subject?.position?.y?:return true
                    return point.y-m.h*short*d*viewportSlope*.5>level+2.1
                }
                if(!clearsLivestock(safe)){
                    var low=near;var high=safe
                    repeat(8){val mid=(low+high)*.5;if(clearsLivestock(mid))low=mid else high=mid}
                    safe=low
                }
            }
            val units=(if(projection.orthographic)projection.frame.distance else safe)*viewportSlope
            val bright=shot==WorldInterfaceShot.OVERVIEW || depth?.backdrop(x,y,m.w*width*.48,m.h*short*.48)?.first==true
            return Position(projection.at(x,y,safe),m.w*width*units,m.h*short*units,bright)
        }
        val close=room==null && shot in setOf(WorldInterfaceShot.QUICK,WorldInterfaceShot.ARMED,WorldInterfaceShot.FOCUS,WorldInterfaceShot.REST)
        val readoutOffset=if(close && depth!=null){
            val candidates=listOf(0.0 to 0.0,.025 to -.09,.07 to -.16,.11 to -.21)
            candidates.maxBy{(dx,dy)->
                val free=depth.nearest((.285+dx)*width,(.655+dy)*height,.235*width,.115*height)
                min(subject,free)-subject*(abs(dx)*.16+abs(dy)*.12)
            }
        }else 0.0 to 0.0
        fun offset(m:Mark):Mark=if(close && m.y>=.48 && m.x<.6)m.copy(x=m.x+readoutOffset.first,y=m.y+readoutOffset.second)else m
        val marks=layout.objects.associate{it.obj.id to position(offset(mark(it.obj)))}
        val byOriginal=layout.objects.associateBy{it.center}
        val objects=layout.objects.map{item->val p=marks.getValue(item.obj.id);item.copy(center=p.center,width=p.width,height=p.height)}
        val letters=layout.lettering.map{word->
            val item=byOriginal[word.center]
            val p=if(item!=null)marks.getValue(item.obj.id) else position(offset(Mark(if(wide).24 else .27,.542,if(wide).35 else .48,.067,.67)))
            word.copy(center=p.center,width=p.width,height=p.height,brightBackground=p.bright)
        }
        return WorldInterfaceLayout(layout.scene,framing,letters,objects,projection)
    }
}
