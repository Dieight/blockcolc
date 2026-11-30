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
            return Mark(x,y,.84/cols,(if(wide).109 else .128).coerceAtMost((bottom-top+.10)*height/short/rows),.75+i/cols*.015)
        }
        fun mark(o:WorldInterfaceObject):Mark{
            val close=shot in setOf(WorldInterfaceShot.QUICK,WorldInterfaceShot.ARMED,WorldInterfaceShot.FOCUS,WorldInterfaceShot.REST)
            if(close){
                val left=if(wide).22 else .29
                if(o===hero)return Mark(left,.681,if(wide).31 else .52,.186,.64)
                if(o.id=="clock/scale")return Mark(left,.681+.137*short/height,if(wide).26 else .43,.075,.61)
                if(o.id=="clock/info")return Mark(if(wide).811 else .789,.185,if(wide).238 else .349,.124,.92)
                if(o.id=="timer/start")return Mark(left,.681+.152*short/height,if(wide).26 else .43,.093,.62)
                if(o.action=="open/end")return Mark(if(wide).34 else .63,.755,.25,.08,.60)
                return actions(ordinary.filterNot{it.id in setOf("clock/scale","clock/info")||it.action=="timer/start"},o,.64,.87)
            }
            if(shot==WorldInterfaceShot.GALLERY){
                return when(o.id){
                    "gallery/subject" -> Mark(if(wide).255 else .38,.738,if(wide).40 else .65,.255,.72)
                    "gallery/previous" -> Mark(.17,.79,if(wide).16 else .28,.15,.73)
                    "gallery/next" -> Mark(.82,.79,if(wide).16 else .28,.15,.73)
                    "gallery/track" -> Mark(.822,.173,if(wide).19 else .29,.090,.91)
                    "gallery/exit" -> Mark(.50,.915,.37,.103,.69)
                    else -> actions(ordinary.filterNot{it.id in setOf("gallery/previous","gallery/next","gallery/track","gallery/exit")},o,.65,.705)
                }
            }
            if(shot==WorldInterfaceShot.OVERVIEW){
                if(o.id=="overview/summary")return Mark(if(wide).223 else .288,.229,if(wide).30 else .48,.168,.86)
                if(o.id=="overview/directory")return Mark(if(wide).775 else .731,.686,if(wide).29 else .45,.125,.76)
                if(o.id=="directory/destination")return Mark(.60,.703,if(wide).27 else .48,.143,.75)
                if(o.id=="directory/previous")return Mark(if(wide).418 else .286,.705,if(wide).074 else .12,.105,.755)
                if(o.id=="directory/next")return Mark(if(wide).784 else .921,.701,if(wide).074 else .12,.105,.765)
                if(o===hero)return Mark(.36,.17,.54,.164,.94)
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
            if(o===hero && room!=null)return Mark(.355,.292,if(wide).38 else .59,.129,.55)
            if(o===hero)return Mark(if(wide).27 else .388,.155,if(wide).42 else .672,.142,.90)
            if(cells.isNotEmpty() && o.id in setOf("stats/directory","gallery/open"))
                return Mark(if(o.id=="gallery/open").744 else .27,.702,if(wide).27 else .44,.121,.73)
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
            val candidates=listOf(0.0 to 0.0,.022 to -.033,.035 to .016,-.014 to -.041)
            candidates.maxBy{(dx,dy)->
                val free=depth.nearest(((if(wide).22 else .29)+dx)*width,(.681+dy)*height,.235*width,.106*height)
                min(subject,free)-subject*(abs(dx)*.16+abs(dy)*.12)
            }
        }else 0.0 to 0.0
        fun offset(m:Mark):Mark=if(close && m.y>=.48 && m.x<.6)m.copy(x=m.x+readoutOffset.first,y=m.y+readoutOffset.second)else m
        val back=NativeWorldNavigation.sub(projection.frame.eye,projection.frame.target)
        data class Anchor(val mark:Mark,val position:Position,val plane:WorldInkPlane)
        val marks=layout.objects.associate{item->
            val m=offset(mark(item.obj))
            val plane=WorldInkPlane.fromNormal(back,when{m.x<.46->-8.5;m.x>.63->10.0;else->3.1},if(m.y<.42)-2.8 else 3.0)
            item.obj.id to Anchor(m,position(m),plane)
        }
        val objects=layout.objects.map{item->
            val anchor=marks.getValue(item.obj.id);val p=anchor.position
            item.copy(center=p.center,width=p.width,height=p.height,plane=anchor.plane)
        }
        val letters=layout.lettering.map{word->
            val source=marks[word.sourceId]?:return@map word
            val p=source.position;val plane=source.plane
            val field=word.detail==WorldInkDetail.AIR
            val calendarField=field && cells.isNotEmpty() && word.sourceId==hero?.id
            // Decorative ink is coplanar with its inscription. Offset it along that face,
            // so orbiting reveals a coherent group and never leaves a caption on the glass.
            val dimensions=when(word.detail){
                WorldInkDetail.MAIN -> when(word.type){
                    WorldInkType.TIMER -> .77 to .90
                    WorldInkType.NOTE -> .73 to .86
                    WorldInkType.CAPTION -> .84 to .74
                    WorldInkType.DATE -> .83 to .81
                    WorldInkType.LABEL -> .85 to .74
                    else -> .93 to .87
                }
                WorldInkDetail.CAPTION_ABOVE -> .77 to .25
                WorldInkDetail.CAPTION_BELOW -> .88 to .55
                WorldInkDetail.WEEK -> .53 to .31
                WorldInkDetail.ANCHOR -> .16 to .16
                WorldInkDetail.AIR -> when{
                    calendarField -> 1.5 to 3.8
                    word.sourceId==hero?.id && close -> 1.17 to 1.75
                    else -> 1.15 to 1.26
                }
            }
            val dy=when(word.detail){
                WorldInkDetail.CAPTION_ABOVE -> .50
                WorldInkDetail.CAPTION_BELOW -> -.72
                WorldInkDetail.WEEK -> -.65
                WorldInkDetail.ANCHOR -> if(word.sourceId=="clock/info").13 else .41
                WorldInkDetail.AIR -> when{calendarField->-1.45;word.sourceId==hero?.id && close -> -.23;else->0.0}
                else -> 0.0
            }
            val dx=if(word.detail==WorldInkDetail.ANCHOR)(if(word.sourceId=="clock/info")-.47 else -.31)*p.width else 0.0
            val c=plane.corner(p.center,dx,dy*p.height)
            val separation=if(field)p.height*.073 else 0.0
            val center=BlockPoint(c.x-plane.normal.x*separation,c.y-plane.normal.y*separation,c.z-plane.normal.z*separation)
            word.copy(center=center,width=p.width*dimensions.first,height=p.height*dimensions.second,
                brightBackground=p.bright,plane=plane)
        }
        return WorldInterfaceLayout(layout.scene,framing,letters,objects,projection)
    }
}
