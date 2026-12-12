package com.blockcolc.world

import kotlin.math.*
import com.blockcolc.world.generation.BlockPoint

/** Stable town addresses. Clock and reports use the active project, while public districts
 * choose different actual buildings around the town centre whenever enough buildings exist. */
object WorldDistrictTour {
    fun building(site:WorldInterfaceSite,subject:String?,targets:List<NativeOrbitTarget>):NativeOrbitTarget? {
        val town=targets.filterNot{it.id.startsWith("reward:")}.sortedBy{it.id}.ifEmpty{targets.sortedBy{it.id}}
        val home=town.find{it.id==subject}?:town.firstOrNull()?:return null
        if(site in setOf(WorldInterfaceSite.CLOCK,WorldInterfaceSite.TASKS,WorldInterfaceSite.REPORT)||town.size==1)return home
        val cx=town.map{it.position.x}.average();val cz=town.map{it.position.z}.average()
        val available=(town-home).toMutableList()
        val publicSites=listOf(WorldInterfaceSite.STATISTICS to .20,WorldInterfaceSite.FRIENDS to 2.25,
            WorldInterfaceSite.SETTINGS to 4.25,WorldInterfaceSite.STUDY to 5.36)
        for((district,angle)in publicSites){
            if(available.isEmpty())available.addAll(town.filter{it!=home})
            val address=available.maxBy{(it.position.x-cx)*cos(angle)+(it.position.z-cz)*sin(angle)}
            if(district==site)return address
            available.remove(address)
        }
        return home
    }
    /** Building metadata describes its completed blueprint. A construction close-up frames the
     * installed mesh, including the current wall heights. Saved identity and address stay intact. */
    fun constructed(subject: NativeOrbitTarget, pick: NativeWorldPickIndex): NativeOrbitTarget {
        val extent=pick.owner(subject.id)?.extent() ?: return subject
        val lo=extent.low; val hi=extent.high
        if ((0..2).any { !lo[it].isFinite() || !hi[it].isFinite() || hi[it] <= lo[it] }) return subject
        return subject.copy(position=BlockPoint((lo[0]+hi[0])*.5,lo[1],(lo[2]+hi[2])*.5),
            width=hi[0]-lo[0],height=hi[1]-lo[1],depth=hi[2]-lo[2])
    }
    /** Inspect the installed walls, nearby houses and grazing positions once when an actual
     * construction owner changes. This only selects a vantage point, never edits a building. */
    fun facadeBearing(camera:NativeSceneCamera,building:NativeOrbitTarget,town:List<NativeOrbitTarget>,
                      world:NativeWorldPickIndex,livestock:List<AnimalPoint>,aspect:Double,
                      occlusion:WorldInterfaceOcclusion=WorldInterfaceOcclusion(),sun:BlockPoint?=null,
                      sources:List<NativePacketSource> = emptyList()):Double {
        val nominal=building.facadeBearing?:Math.toRadians(72.0)
        val owner=world.owner(building.id)?:return nominal
        val box=owner.extent()?:return nominal
        val height=256
        val width=(height*aspect).roundToInt().coerceAtLeast(16)
        val scene=WorldInterfaceScene(WorldInterfaceSite.CLOCK,"",emptyList(),WorldInterfaceShot.QUICK)
        val feet=building.position
        val buildings=sources.filter{it.owner.startsWith("building:") || it.owner.startsWith("reward:")}
        val selected=buildings.find{it.owner=="building:"+building.id}
        val candidates=ArrayList<Pair<Double,Double>>()
        // Both lit faces remain legible from a three-quarter angle. Preserve straight-on
        // fallback directions when every oblique route is blocked by neighboring houses.
        for(delta in listOf(-159,-123,-96,-33,0,40,78,82,129,175,110)){
            val angle=nominal+Math.toRadians(delta.toDouble())
            val anchor=WorldInterfaceAnchor.place(scene.site,camera,building,null,angle)
            val framing=WorldInterfaceArchitecture.layout(scene,anchor).framing
            val orbit=NativeWorldNavigation(camera,town,aspect)
            orbit.interfaceFraming(framing);orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,building.id),true)
            val projection=orbit.projection(width,height)
            val offAxis=abs(sin(2*(angle-nominal-Math.toRadians(18.0))))
            var score=-abs(delta)*.007 - (1.0-offAxis).pow(2)*15
            val eye=projection.frame.eye
            val beside=town.any{t->t.id!=building.id && world.owner(t.id)?.extent()?.let{extent->
                eye.x in extent.low[0]-2.0..extent.high[0]+2.0 && eye.z in extent.low[2]-2.0..extent.high[2]+2.0 &&
                    eye.y in extent.low[1]-1.0..extent.high[1]+2.5
            }==true}
            if(beside || (occlusion.groundHeight(eye)?:-1000.0)>eye.y-1.5)score-=600.0
            sun?.let{light->val horizontal=hypot(light.x,light.z)
                if(light.y>-.04 && horizontal>.12){
                    val facing=(cos(angle)*light.x+sin(angle)*light.z)/horizontal
                    // Three-quarter side light gives timber/stone a readable relief. A dark wall
                    // pointed away from the setting sun loses to an equally clear lit facade.
                    score+=34.0*(1.0-abs(facing-.64)*.72) - 28.0*max(0.0,-facing)
                }}
            if(selected!=null){
                val face=WorldMeshDepth(projection,44).apply{add(selected,false)}
                val neighbors=WorldMeshDepth(projection,44).apply{for(other in buildings)if(other!==selected)add(other)}
                var silhouette=0;var hidden=0;var foreground=0;var lit=0.0;var normals=0
                for(row in 1..12){
                    var before=Double.NaN;var last=Double.NaN
                    for(col in 1..15){
                        val x=col/16.0*width;val y=(.17+row*.048)*height
                        val surface=face.at(x,y);val neighbor=neighbors.at(x,y)
                        if(surface.isFinite()){
                            silhouette++
                            if(neighbor<surface-.05)hidden++
                            else if(sun!=null && sun.y>-.04){
                                val sx=x+width*.009;val sy=y+height*.009
                                val dzx=face.at(sx,y);val dzy=face.at(x,sy)
                                if(dzx.isFinite() && dzy.isFinite() && abs(dzx-surface)<.6 && abs(dzy-surface)<.6){
                                    val pos=projection.at(x,y,surface)
                                    val ex=NativeWorldNavigation.sub(projection.at(sx,y,dzx),pos)
                                    val ey=NativeWorldNavigation.sub(projection.at(x,sy,dzy),pos)
                                    val raw=NativeWorldNavigation.cross(ex,ey)
                                    val length=sqrt(NativeWorldNavigation.dot(raw,raw))
                                    if(length>1e-7){
                                        val sign=if(NativeWorldNavigation.dot(raw,NativeWorldNavigation.sub(eye,pos))>=0)1 else -1
                                        lit+=max(0.0,sign*NativeWorldNavigation.dot(raw,sun)/length);normals++
                                    }
                                }
                            }
                            if(last.isFinite() && before.isFinite() && last-max(before,surface)>.48)score+=1.0
                        }
                        if(col<10 && row>=6 && min(surface,neighbor)<projection.frame.distance*.59)foreground++
                        before=last;last=surface
                    }
                }
                val obscured=hidden.toDouble()/max(1,silhouette)
                score+=42.0*lit/max(1,normals)
                score-=obscured*190.0+foreground*3.6
                if(obscured>.27 || foreground>20)score-=170.0
            }else{
                // With no installed triangles, keep the actual project address and its ordinary bearing.
                val wallHeight=box.high[1]-box.low[1]
                for(row in 1..3){
                    val y=box.low[1]+wallHeight*row/4
                    val depths=DoubleArray(9){i->val across=(i-4)*anchor.scale*.95
                        val point=BlockPoint(feet.x+sin(angle)*across,y,feet.z-cos(angle)*across)
                        owner.hit(NativePickRay(eye,NativeWorldNavigation.unit(NativeWorldNavigation.sub(point,eye))),projection.frame.distance*1.45)}
                    for(i in 1 until depths.lastIndex)if(depths[i]-max(depths[i-1],depths[i+1])>.60)score+=1.2
                }
            }
            for(home in town.filter{it.id!=building.id && !it.id.startsWith("reward:")}){
                val top=home.position.copy(y=home.position.y+home.height*.79)
                val screen=projection.screen(top)?:continue
                val x=screen.first/width;val y=screen.second/height
                if(x in -.12..1.12 && y in .05.. .67){
                    val ray=projection.ray(screen.first,screen.second)
                    val offset=NativeWorldNavigation.sub(top,ray.origin)
                    val length=sqrt(NativeWorldNavigation.dot(offset,offset))
                    if(owner.hit(ray,length)>=length-.01)score-=if(x in .22.. .86)15.0 else 4.0
                }
            }
            for(animal in livestock){
                val point=BlockPoint(animal.x,animal.y+.8,animal.z)
                val screen=projection.screen(point)?:continue
                if(screen.first/width !in -.20..1.2 || screen.second/height !in .38..1.20)continue
                val depth=NativeWorldNavigation.dot(NativeWorldNavigation.sub(point,projection.frame.eye),projection.forward)
                if(depth<projection.frame.distance*.78)score-=min(12.0,2.8*projection.frame.distance/max(1.0,depth))
            }
            candidates+=angle to score
        }
        fun facadeAngle(bearing:Double)=Math.toDegrees(atan2(min(abs(sin(bearing)),abs(cos(bearing))),max(abs(sin(bearing)),abs(cos(bearing)))))
        val ordered=candidates.sortedByDescending{it.second}
        if(selected==null)return ordered.firstOrNull()?.first?:nominal
        // Survey complete silhouettes at every close stopping distance, including the real
        // terrain owner where the wooded coast keeps its tree trunks, crowns and ridges.
        val others=sources.filter{it!==selected && it.layer==NativePacketLayer.STATIC && it.world!=null}
        var best=ordered.first().first;var bestGrade=-1.0
        val routes=ordered.flatMapIndexed{position,entry->
            if(position<3)listOf(entry.first,entry.first-Math.toRadians(4.0),entry.first+Math.toRadians(4.0)) else listOf(entry.first)
        }.distinct()
        // Voxel walls follow the world axes. Face-on views lose the adjoining wall, while a
        // diagonal aimed at a corner can hide details. Only fall back if clear oblique routes fail.
        val (oblique,fallback)=routes.partition{facadeAngle(it) in 15.0..35.0}
        val light=sun?.takeIf{it.y>0.0 && hypot(it.x,it.z)>.25}
        fun litSide(angle:Double)=light?.let{(cos(angle)*it.x+sin(angle)*it.z)/hypot(it.x,it.z)} ?: 1.0
        val (warm,shade)=oblique.partition{litSide(it)>.54}
        val approaches=warm+shade+fallback
        for(angle in approaches){
            var minimum=1.0
            // The selected side must still show the facade when a thumb moves a few degrees.
            // Test the two edges first, to reject a trunk at the edge without surveying every phase.
            val corridor=listOf(WorldInterfaceShot.QUICK to 0.0,WorldInterfaceShot.QUICK to -3.5,WorldInterfaceShot.QUICK to 3.5,
                WorldInterfaceShot.FOCUS to 0.0)
            for((shot,offset) in corridor){
                val anchor=WorldInterfaceAnchor.place(scene.site,camera,building,null,angle+Math.toRadians(offset))
                val orbit=NativeWorldNavigation(camera,town,aspect)
                orbit.interfaceFraming(WorldInterfaceArchitecture.layout(scene.copy(shot=shot),anchor).framing)
                orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,building.id),true)
                val projection=orbit.projection(width,height)
                val range=projection.frame.distance+maxOf(building.width,building.height,building.depth)
                val facade=WorldMeshDepth(projection,44,maxDepth=range).apply{add(selected,false)}
                val landscape=WorldMeshDepth(projection,44,maxDepth=range).apply{
                    if(shot==WorldInterfaceShot.QUICK)recordSteepFaces()
                    for(source in others)add(source)
                }
                var samples=0;var visible=0
                for(y in 0 until 80)for(x in 0 until 40){
                    val px=(x+.5)*width/40;val py=(y+.5)*height/80
                    val facadeDepth=facade.at(px,py)
                    if(facadeDepth.isFinite()){
                        samples++
                        if(landscape.at(px,py)>=facadeDepth-.07)visible++
                    }
                }
                var darkFaces=0
                if(shot==WorldInterfaceShot.QUICK){
                    // A nearby vertical earth platform below the subject projects as a black wedge.
                    // Measure real mesh slope and depth; keep horizontal grass and distant walls.
                    for(y in 0 until 10)for(x in 0 until 18){
                        val px=(x+.5)*width/18;val py=(.65+y*.029)*height
                        if(landscape.at(px,py)<projection.frame.distance*.49 && landscape.steepAt(px,py))darkFaces++
                    }
                }
                val view=visible.toDouble()/samples.coerceAtLeast(1)
                val flatPenalty=max(0.0,15.0-facadeAngle(angle))*.006
                val grade=view-min(.26,darkFaces/180.0*1.65)-flatPenalty-max(0.0,.30-litSide(angle))*.025
                minimum=min(minimum,grade)
                if(minimum<=bestGrade)break
            }
            if(minimum>bestGrade){best=angle;bestGrade=minimum}
            if(minimum>=.973)break
        }
        return best
    }
    /**
     * Prefer the incoming azimuth. Raise the lens or move around a nearer roof only
     * when it obscures the exhibit or inscription. Inspect the installed mesh rather
     * than the completed blueprint. This runs
     * on the placement worker, not on a render frame or while the user drags.
     */
    internal fun visibleGallery(
        preferred: WorldInterfaceFraming,
        meshes: List<NativePacketSource>,
        project: (WorldInterfaceFraming) -> WorldScreenProjection
    ): WorldInterfaceFraming = visibleGallery(preferred, meshes, { true }, project)

    internal fun visibleGallery(
        preferred: WorldInterfaceFraming,
        meshes: List<NativePacketSource>,
        captionFits: (WorldScreenProjection) -> Boolean,
        project: (WorldInterfaceFraming) -> WorldScreenProjection
    ): WorldInterfaceFraming {
        if (preferred.shot != WorldInterfaceShot.GALLERY) return preferred
        val subject = preferred.anchor.subject ?: return preferred
        val exhibit = meshes.firstOrNull { it.owner == "building:" + subject.id && it.world != null }
            ?: return preferred
        val neighbors = meshes.filter { it !== exhibit && it.world != null &&
            (it.owner.startsWith("building:") || it.owner.startsWith("reward:")) }
        var best = preferred
        var leastHidden = Double.POSITIVE_INFINITY
        // Prefer the incoming bearing. Only sidestep a crowded roofline if no pitch or
        // framing distance at that bearing leaves room for the screen-facing caption.
        val pitches = listOf(preferred.galleryPitchDegrees, 41.0, 48.0, 55.0, 62.0)
        val distances = listOf(1.0, 1.16, 1.36)
        for (turn in listOf(0.0, 10.0, -10.0, 22.0, -22.0, 35.0, -35.0, 49.0, -49.0, 65.0, -65.0)) {
            val bearing = preferred.anchor.bearing + Math.toRadians(turn)
            val anchor = if (turn == 0.0) preferred.anchor else preferred.anchor.copy(bearing = bearing)
            for (fit in distances) for (pitch in pitches) {
                val candidate = if (pitch == preferred.galleryPitchDegrees && fit == 1.0 && turn == 0.0) preferred
                    else preferred.copy(anchor = anchor, galleryPitchDegrees = pitch, galleryFit = fit)
                val view = project(candidate)
                val caption = captionFits(view)
                if (!caption && (fit != 1.0 || turn != 0.0)) continue
                if (neighbors.isEmpty()) {
                    if (caption) return candidate
                    continue
                }
                val limit = view.frame.distance + maxOf(subject.height, subject.width, subject.depth)
                val walls = WorldMeshDepth(view, 64, maxDepth = limit).apply { add(exhibit, false) }
                val foreground = WorldMeshDepth(view, 64, maxDepth = limit).apply {
                    for (neighbor in neighbors) add(neighbor)
                }
                val hidden = walls.coveredFraction(foreground) ?: continue
                val score = hidden + if (caption) 0.0 else .075
                if (score < leastHidden) {
                    leastHidden = score
                    best = candidate
                }
                if (caption && hidden <= .005) return candidate
            }
        }
        return best
    }
    /** Keep the incoming bearing whenever the valley shows each roof. Mountains that stand
     * between the eye and the town redirect the arrival along the nearest clear arc. */
    fun visibleOverview(scene:WorldInterfaceScene, preferred:WorldInterfaceAnchor, camera:NativeSceneCamera,
                        town:List<NativeOrbitTarget>, aspect:Double, ground:NativePrecipitationGround?):WorldInterfaceAnchor {
        if(scene.shot!=WorldInterfaceShot.OVERVIEW || ground==null || aspect<=0.0)return preferred
        val houses=town.filterNot{it.id.startsWith("reward:")}
        if(houses.isEmpty())return preferred
        val sample=if(houses.size<=24)houses else (0 until 24).map{houses[it*houses.size/24]}
        val terrain=WorldInterfaceOcclusion(ground)
        var best=preferred
        var bestScore=Double.NEGATIVE_INFINITY
        for(degrees in listOf(0,25,-25,50,-50,75,-75,105,-105,140,-140,180)){
            val anchor=preferred.copy(bearing=preferred.bearing+Math.toRadians(degrees.toDouble()))
            val orbit=NativeWorldNavigation(camera,town,aspect)
            orbit.interfaceFraming(WorldInterfaceArchitecture.layout(scene,anchor).framing)
            orbit.direct(ImmersiveCameraCue(ImmersiveShot.PANORAMA),true)
            val eye=orbit.frame.eye
            var roofs=0;var visible=0
            for(home in sample){
                var clear=0
                for(level in listOf(.48,.76,.94)){
                    val point=home.position.copy(y=home.position.y+home.height*level)
                    val delta=NativeWorldNavigation.sub(point,eye)
                    val distance=sqrt(NativeWorldNavigation.dot(delta,delta))
                    if(distance>.01 && !terrain.blocked(NativePickRay(eye,NativeWorldNavigation.unit(delta)),distance))clear++
                }
                if(clear>=2)roofs++
                visible+=clear
            }
            if(degrees==0 && roofs==sample.size)return preferred
            val score=(roofs*5.0+visible)/sample.size-abs(degrees)*.0008
            if(score>bestScore){bestScore=score;best=anchor}
            if(roofs==sample.size && visible==sample.size*3)return anchor
        }
        return best
    }
    fun anchor(site:WorldInterfaceSite,camera:NativeSceneCamera,building:NativeOrbitTarget?,town:List<NativeOrbitTarget>,
               room:NativeInteriorPose?,shot:WorldInterfaceShot=WorldInterfaceShot.STANDARD,viewBearing:Double?=null):WorldInterfaceAnchor {
        val anchor=WorldInterfaceAnchor.place(site,camera,building,room,viewBearing)
        if(shot!=WorldInterfaceShot.OVERVIEW||room!=null)return anchor
        val homes=town.filterNot{it.id.startsWith("reward:")}.ifEmpty{town}
        if(homes.isEmpty())return anchor.copy(scale=camera.volume.framingRadius*.09)
        val minX=homes.minOf{it.position.x-it.width*.5};val maxX=homes.maxOf{it.position.x+it.width*.5}
        val minZ=homes.minOf{it.position.z-it.depth*.5};val maxZ=homes.maxOf{it.position.z+it.depth*.5}
        val span=max(maxX-minX,maxZ-minZ).coerceAtLeast(18.0)
        val height=homes.maxOf{it.position.y+it.height}
        val centre=BlockPoint((minX+maxX)*.5,height*.6,(minZ+maxZ)*.5)
        return anchor.copy(origin=centre.copy(y=height+span*.15),scale=span*.084,pivot=centre)
    }
}
