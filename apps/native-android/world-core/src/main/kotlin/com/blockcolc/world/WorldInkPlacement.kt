package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.*

/** Android uses cameraFrame only: it submits no world lettering. The physical
 * placement routine below remains available to the offline geometry fixtures. */
class WorldInkPlacement(private val camera:NativeSceneCamera,private val homes:List<NativeOrbitTarget>,
                        private val room:NativeInteriorPose?,private val width:Int,private val height:Int,
                        private val world:NativeWorldPickIndex,private val occlusion:WorldInterfaceOcclusion,private val meshes:List<NativePacketSource> = emptyList(),
                        private val lightSky:Boolean=true) {
    private data class Mark(val x:Double,val y:Double,val w:Double,val h:Double,val depth:Double=1.0)
    companion object {
        fun lightSky(facts:NativeAtmosphereFacts?):Boolean {
            val sun=facts?.sun?:return true
            val rgb=sun.skyHorizonColor
            val luminance=((rgb shr 16 and 255)*.2126+(rgb shr 8 and 255)*.7152+(rgb and 255)*.0722)
            return sun.nightFactor<.76 && luminance>94
        }
    }
    /** Camera-only path. The Android workspace owns all readable ink and hit areas. */
    fun cameraFrame(scene: WorldInterfaceScene, anchor: WorldInterfaceAnchor,
                    area: WorldSafeArea = WorldSafeArea(width, height, 1f)): WorldInterfaceLayout {
        val raw = WorldInterfaceArchitecture.layout(scene.copy(objects = emptyList()), anchor)
        if (width <= 0 || height <= 0) return WorldInterfaceLayout(scene, raw.framing, emptyList(), emptyList())
        fun project(framing: WorldInterfaceFraming): WorldScreenProjection {
            val orbit = NativeWorldNavigation(camera, homes, width.toDouble() / height)
            orbit.interior(room)
            orbit.interfaceFraming(framing)
            orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER, framing.anchor.subject?.id), true)
            return orbit.projection(width, height)
        }
        val gallery = scene.shot == WorldInterfaceShot.GALLERY
        val installed = if (!gallery) emptyList() else homes.filterNot { it.id.startsWith("reward:") }
            .map { WorldDistrictTour.constructed(it, world) }
        val framing = WorldDistrictTour.visibleGallery(raw.framing, meshes, { projection ->
            val roofs = installed.mapNotNull { WorldRoof.project(projection, it) }
            WorldScreenLayout.arrange(scene, area, WorldHorizon(lightSky, roofs)).targets.any { it.id == "gallery/subject" }
        }, ::project)
        return WorldInterfaceLayout(scene, framing, emptyList(), emptyList(), project(framing))
    }

    fun place(layout:WorldInterfaceLayout):WorldInterfaceLayout{
        if(width<=0 || height<=0)return layout
        fun project(framing: WorldInterfaceFraming): WorldScreenProjection {
            val orbit = NativeWorldNavigation(camera,homes,width.toDouble()/height)
            orbit.interior(room)
            orbit.interfaceFraming(framing)
            orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,framing.anchor.subject?.id),true)
            return orbit.projection(width,height)
        }
        val framing = WorldDistrictTour.visibleGallery(layout.framing, meshes, ::project)
        val projection = project(framing)
        val shot=framing.shot
        val short=min(width,height).toDouble()
        val near=if(room==null).6 else .18
        val subject=if(room!=null) 3.5 else max(near*2,projection.frame.distance-framing.nearDepth)
        // Only geometry between the eye and the lettering can occlude it. Keep the nearby
        // backdrop for material contrast; distant sky uses the bright-background treatment.
        val backdropLimit=if(room!=null)18.0 else max(30.0,projection.frame.distance*1.75+framing.nearDepth)
        val depth=if(meshes.isEmpty())null else WorldMeshDepth(projection,144,includeTone=shot!=WorldInterfaceShot.OVERVIEW,maxDepth=backdropLimit).apply {
            if (shot == WorldInterfaceShot.GALLERY) recordBuildings()
            for (mesh in meshes) add(mesh)
        }
        val viewportSlope=2*tan(projection.frame.fov*PI/360)/height
        val body=layout.objects.map{it.obj}
        val cells=body.filter{it.role==WorldInterfaceRole.CELL}
        val hero=body.firstOrNull{it.role==WorldInterfaceRole.DISPLAY}
        val ordinary=body.filter{it!==hero && it.role!=WorldInterfaceRole.CELL}
        val wide=width>height
        // Search only the top margin of the arrival frame. Prefer the authored position
        // when uncovered, shifting a little sideways or higher if a tall roof enters it.
        fun skySlot(x:Double,y:Double,w:Double,h:Double,d:Double,fullHeight:Double):Mark {
            val base=Mark(x,y,w,h,d)
            val map=depth?:return base
            val candidates=listOf(base,base.copy(x=x-.025),base.copy(x=x+.025),
                base.copy(y=y-.013),base.copy(x=x+.031,y=y-.013),base.copy(x=x-.031,y=y-.013))
            val safeTop=if(wide).079 else .075
            return candidates.filter{it.y-fullHeight*short/height*.5>safeTop}.ifEmpty{listOf(base)}.minBy{m->
                var covered=0
                for(row in -2..2)for(col in -3..3){
                    if(map.at(m.x*width+col*m.w*width*.15,m.y*height+row*fullHeight*short*.25).isFinite())covered++
                }
                covered+abs(m.x-x)+abs(m.y-y)
            }
        }
        // Give the exhibit first claim on the frame. Keep the same lower-left baseline
        // when clear; a near roof can instead leave a quiet margin above the building.
        fun galleryCaption(): Mark {
            val span = if (wide) min(.40, .72*short/width) else .65
            val base = Mark(.055+span*.5,.744,span,.188,.72)
            val map = depth ?: return base
            val upperSpan = min(span,.58)
            val upper = base.copy(x=.055+upperSpan*.5,y=.245,w=upperSpan)
            fun covered(m: Mark): Int {
                var hits = 0
                for (row in -2..2) for (col in -4..4) {
                    val x = (m.x + m.w*col*.115)*width
                    val y = m.y*height + row*m.h*short*.24
                    if (map.buildingAt(x,y)) hits++
                }
                return hits
            }
            if (covered(base) == 0) return base
            return listOf(base,base.copy(y=.802),upper,upper.copy(y=.193)).minBy(::covered)
        }
        // Avoid straddling the shoreline: the same stroke cannot contrast against both
        // the bright horizon and a dark bank. Visit a few quiet spots in the same corner.
        fun galleryCounter(): Mark {
            val mark = Mark(.822,if (wide) .154 else .122,if (wide) .19 else .27,.124,.91)
            val map = depth ?: return mark
            return listOf(mark, mark.copy(y=mark.y+.044), mark.copy(x=mark.x-.046),
                mark.copy(x=mark.x-.046,y=mark.y+.044)).minBy { m ->
                val edges = map.backdrop(m.x*width,m.y*height,m.w*width*.32,m.h*short*.38).second
                edges + abs(m.x-mark.x) + abs(m.y-mark.y)
            }
        }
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
                if(o.id=="clock/scale")return Mark(left,.681+.137*short/height,if(wide).26 else .43,.075,.64)
                if(o.id=="clock/info")return Mark(if(wide).762 else .701,.186,if(wide).208 else .292,.146,.92)
                if(o.id=="timer/start")return Mark(left,.681+.152*short/height,if(wide).26 else .43,.093,.64)
                if(o.id=="overview/open")return Mark(.79,.756,if(wide).18 else .27,.09,.73)
                if(o.id=="cancel/prepared")return Mark(.79,.846,if(wide).20 else .31,.087,.73)
                if(o.action=="open/end")return Mark(if(wide).34 else .63,.755,.25,.08,.60)
                return actions(ordinary.filterNot{it.id in setOf("clock/scale","clock/info","timer/start","overview/open","cancel/prepared")},o,.64,.87)
            }
            if(shot==WorldInterfaceShot.GALLERY){
                return when(o.id){
                    "gallery/subject" -> galleryCaption()
                    "gallery/track" -> galleryCounter()
                    "gallery/exit" -> Mark(.50,.915,.37,.103,.69)
                    else -> actions(ordinary.filterNot{it.id in setOf("gallery/track","gallery/exit")},o,.65,.705)
                }
            }
            if(shot==WorldInterfaceShot.OVERVIEW){
                val upper=(if(wide).087 else .084)+(if(wide).082 else .107)*short/height
                if(o.id=="overview/summary")return skySlot(if(wide).208 else .302,upper,if(wide).285 else .448,
                    .147,.82,if(wide).183 else .191)
                if(o.id=="overview/back")return skySlot(if(wide).774 else .739,upper-.002,if(wide).218 else .292,.096,.91,.13)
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
        fun position(m:Mark,id:String):Position{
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
            val sky=room==null && depth?.at(x,y)?.isInfinite()!=false
            val bright = when {
                shot == WorldInterfaceShot.OVERVIEW -> true
                id == "gallery/track" && depth != null ->
                    lightSky && depth.backdrop(x,y,m.w*width*.43,m.h*short*.26,majority=true).first
                sky -> lightSky
                else -> lightSky && depth?.backdrop(x,y,m.w*width*.48,m.h*short*.48)?.first==true
            }
            return Position(projection.at(x,y,safe),m.w*width*units,m.h*short*units,bright)
        }
        val close=room==null && shot in setOf(WorldInterfaceShot.QUICK,WorldInterfaceShot.ARMED,WorldInterfaceShot.FOCUS,WorldInterfaceShot.REST)
        val subjectId = framing.anchor.subject?.id?.takeIf { close }
        val facade = subjectId?.let { id -> meshes.firstOrNull { it.owner == "building:$id" && it.world != null } }
        val silhouette = facade?.let {
            WorldMeshDepth(projection, 96).apply { add(it, opaqueOnly = false) }
        }
        // A picking-only scene still knows the installed construction bounds.
        val bounds = if (silhouette == null) subjectId?.let { world.owner(it)?.extent() } else null
        val readoutOffset=if(silhouette!=null || bounds!=null){
            val left=if(wide).22 else .29
            val choices=if(wide)listOf(0.0 to 0.0,-.04 to .016,-.066 to .025,-.034 to .065,0.0 to .085)
                else listOf(.019 to 0.0,.019 to .042,.019 to .076,.022 to .105,.019 to .138,.02 to .152)
            // Sample the same projected house for every possible clock position.
            // Walking the building's picking tree for each sample stalls the camera handoff.
            val hasCommand = body.any { it.id=="clock/scale" || it.id=="timer/start" }
            val safeChoices = if (!hasCommand) choices else choices.filter { (_,dy) ->
                .681 + dy + .25*short/height < .97
            }
            safeChoices.minBy{(dx,dy)->
                var hits=0
                val extent=if(wide).109 else .196
                for(row in listOf(-.105,-.056,.0,.066,.142))for(col in -2..2){
                    val x=(left+dx+extent*col*.5)*width
                    val y=(.681+dy)*height+row*short
                    val depthAtSample = silhouette?.at(x,y) ?: bounds!!.near(projection.ray(x,y),Double.POSITIVE_INFINITY)
                    if(depthAtSample.isFinite())hits++
                }
                hits+abs(dx)*.45+abs(dy)*.65
            }
        }else if(close && depth!=null){
            val candidates=listOf(0.0 to 0.0,.022 to -.033,.035 to .016,-.014 to -.041)
            candidates.maxBy{(dx,dy)->
                val free=depth.nearest(((if(wide).22 else .29)+dx)*width,(.681+dy)*height,.235*width,.106*height)
                min(subject,free)-subject*(abs(dx)*.16+abs(dy)*.12)
            }
        }else 0.0 to 0.0
        fun offset(m:Mark):Mark=if(close && m.y>=.48 && m.x<.6)
            m.copy(x=if(wide)m.x+readoutOffset.first else max(.309,m.x+readoutOffset.first),y=m.y+readoutOffset.second)else m
        val back=NativeWorldNavigation.sub(projection.frame.eye,projection.frame.target)
        data class Anchor(val mark:Mark,val position:Position,val plane:WorldInkPlane)
        val marks=layout.objects.associateTo(linkedMapOf()){item->
            val m=offset(mark(item.obj))
            val plane=WorldInkPlane.fromNormal(back,when{m.x<.46->-8.5;m.x>.63->10.0;else->3.1},if(m.y<.42)-2.8 else 3.0)
            item.obj.id to Anchor(m,position(m,item.obj.id),plane)
        }
        // The time, ruler and start command form one instrument. Each footprint first
        // checks the world independently; the closest safe tilted plane wins. Keep the
        // ray of each centre (and its apparent size) while bringing the others forward.
        // Pick geometry, lettering and motion now share this physical plane.
        if (close && hero != null) {
            val group = listOf(hero.id, "clock/scale", "timer/start").filter { it in marks }
            if (group.size > 1) {
                val face = marks.getValue(hero.id).plane
                val normal = face.normal
                val planeOffset = group.maxOf { id -> NativeWorldNavigation.dot(normal,marks.getValue(id).position.center) }
                for (id in group) {
                    val anchor = marks.getValue(id)
                    val p = anchor.position
                    val ray = projection.ray(anchor.mark.x*width,anchor.mark.y*height)
                    val divisor = NativeWorldNavigation.dot(normal,ray.direction)
                    if (divisor >= -1e-8) continue
                    val along = (planeOffset - NativeWorldNavigation.dot(normal,ray.origin)) / divisor
                    if (along <= 0.0) continue
                    val old = NativeWorldNavigation.dot(NativeWorldNavigation.sub(p.center,ray.origin),ray.direction)
                    val scale = if (projection.orthographic || old <= 0.0) 1.0 else along / old
                    val center = BlockPoint(ray.origin.x + along*ray.direction.x,ray.origin.y + along*ray.direction.y,
                        ray.origin.z + along*ray.direction.z)
                    marks[id] = anchor.copy(position=p.copy(center=center,width=p.width*scale,height=p.height*scale),plane=face)
                }
            }
        }
        val objects=layout.objects.map{item->
            val anchor=marks.getValue(item.obj.id);val p=anchor.position
            // Grow only the tappable face, below the clock's lower edge. The existing
            // ticks and start text keep their optical size and share the clock's plane.
            if (close && hero != null && item.obj.id in setOf("clock/scale","timer/start")) {
                val dial = marks.getValue(hero.id).position
                val unit = p.height / anchor.mark.h
                val height = .15 * unit
                val below = dial.height*.5 + .006*unit + height*.5
                return@map item.copy(center=anchor.plane.corner(dial.center,0.0,-below),
                    width=dial.width*.79,height=height,plane=anchor.plane)
            }
            // The title, seven-day trace and figure open the same real statistics page.
            val touchHeight = when (item.obj.id) {
                "overview/summary" -> p.height*1.52
                "overview/back" -> p.height*1.5
                // Keep the counter visually quiet while giving each half a thumb-sized hit area.
                "gallery/track" -> p.height*1.38
                else -> p.height
            }
            val touchWidth = if (close && item.obj===hero) p.width*.79 else p.width
            item.copy(center=p.center,width=touchWidth,height=touchHeight,plane=anchor.plane)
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
                    WorldInkType.SKY_METRIC -> if (word.sourceId=="gallery/track") .64 to .66 else .50 to .82
                    WorldInkType.TITLE -> if (word.sourceId=="gallery/subject") .93 to .46 else .93 to .87
                    WorldInkType.SKY_NAV -> .78 to .62
                    WorldInkType.CAPTION -> .84 to .74
                    WorldInkType.DATE -> .83 to .81
                    WorldInkType.LABEL -> if (close && word.sourceId in setOf("clock/scale","timer/start")) {
                        // The compiler pins each label to its leading edge. Reuse
                        // the same left margin for time, ruler and start text.
                        (.77 * (if (wide) .31 else .52) / source.mark.w) to .74
                    } else .85 to .74
                    else -> .93 to .87
                }
                WorldInkDetail.CAPTION_ABOVE -> if(word.sourceId=="overview/summary").93 to .40 else .77 to .25
                WorldInkDetail.CAPTION_BELOW -> .93 to .33
                WorldInkDetail.WEEK -> .40 to .43
                WorldInkDetail.ANCHOR -> .16 to .16
                WorldInkDetail.AIR -> when{
                    calendarField -> 1.5 to 3.8
                    word.sourceId==hero?.id && close -> 1.17 to 1.75
                    else -> 1.15 to 1.26
                }
            }
            val dy=when(word.detail){
                WorldInkDetail.CAPTION_ABOVE -> if(word.sourceId=="overview/summary").55 else .50
                WorldInkDetail.CAPTION_BELOW -> -.29
                WorldInkDetail.MAIN -> if (word.sourceId=="gallery/subject") .125 else 0.0
                WorldInkDetail.WEEK -> -.04
                WorldInkDetail.ANCHOR -> when(word.sourceId){"clock/info"->.13;"overview/back"->0.0;else->.43}
                WorldInkDetail.AIR -> when{calendarField->-1.45;word.sourceId==hero?.id && close -> -.23;else->0.0}
                else -> 0.0
            }
            val dx=when(word.detail){
                WorldInkDetail.ANCHOR->(when(word.sourceId){"clock/info"->-.47;"overview/back"->-.35;else->-.40})*p.width
                WorldInkDetail.WEEK->.267*p.width
                else->if(word.type==WorldInkType.SKY_METRIC && word.sourceId!="gallery/track")-.215*p.width else 0.0
            }
            val c=plane.corner(p.center,dx,dy*p.height)
            val separation=if(field)p.height*.073 else 0.0
            val center=BlockPoint(c.x-plane.normal.x*separation,c.y-plane.normal.y*separation,c.z-plane.normal.z*separation)
            word.copy(center=center,width=p.width*dimensions.first,height=p.height*dimensions.second,
                brightBackground=p.bright,plane=plane)
        }
        return WorldInterfaceLayout(layout.scene,framing,letters,objects,projection)
    }
}
