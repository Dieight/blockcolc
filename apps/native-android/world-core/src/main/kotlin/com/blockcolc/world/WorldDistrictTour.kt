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
    /** Inspect the installed walls, nearby houses and grazing positions once when an actual
     * construction owner changes. This only selects a vantage point, never edits a building. */
    fun facadeBearing(camera:NativeSceneCamera,building:NativeOrbitTarget,town:List<NativeOrbitTarget>,
                      world:NativeWorldPickIndex,livestock:List<AnimalPoint>,aspect:Double):Double {
        val nominal=building.facadeBearing?:Math.toRadians(72.0)
        val owner=world.owner(building.id)?:return nominal
        val box=owner.extent()?:return nominal
        val height=256
        val width=(height*aspect).roundToInt().coerceAtLeast(16)
        val scene=WorldInterfaceScene(WorldInterfaceSite.CLOCK,"",emptyList(),WorldInterfaceShot.QUICK)
        val feet=building.position
        var best=nominal;var bestScore=Double.NEGATIVE_INFINITY
        for(delta in listOf(-150,-112,-67,-32,0,34,69,112,150)){
            val angle=nominal+Math.toRadians(delta.toDouble())
            val anchor=WorldInterfaceAnchor.place(scene.site,camera,building,null,angle)
            val framing=WorldInterfaceArchitecture.layout(scene,anchor).framing
            val orbit=NativeWorldNavigation(camera,town,aspect)
            orbit.interfaceFraming(framing);orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,building.id),true)
            val projection=orbit.projection(width,height)
            var score=-abs(delta)*.007
            // A door, portico or opening into the actual room gives a locally recessed ray.
            // Sloping solid walls have a linear progression in depth and receive no such credit.
            val wallHeight=box.high[1]-box.low[1]
            for(row in 1..5){
                val y=box.low[1]+wallHeight*row/6
                val depths=DoubleArray(15){i->
                    val across=(i-7)*anchor.scale*.62
                    val point=BlockPoint(feet.x+sin(angle)*across,y,feet.z-cos(angle)*across)
                    val direction=NativeWorldNavigation.unit(NativeWorldNavigation.sub(point,projection.frame.eye))
                    owner.hit(NativePickRay(projection.frame.eye,direction),Double.POSITIVE_INFINITY)
                }
                for(i in 1 until depths.lastIndex){
                    val side=max(depths[i-1],depths[i+1])
                    if(side.isFinite() && (!depths[i].isFinite() || depths[i]-side>.48))score+=if(row<4)2.2 else 1.3
                    if(depths[i].isFinite() && depths[i-1].isFinite() && abs(depths[i]-depths[i-1])>1.35)score+=.32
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
                    if(owner.hit(ray,length)>=length-.01)score+=if(x<.48)7.0 else 4.0
                }
            }
            for(animal in livestock){
                val point=BlockPoint(animal.x,animal.y+.8,animal.z)
                val screen=projection.screen(point)?:continue
                if(screen.first/width !in -.20..1.2 || screen.second/height !in .38..1.20)continue
                val depth=NativeWorldNavigation.dot(NativeWorldNavigation.sub(point,projection.frame.eye),projection.forward)
                if(depth<projection.frame.distance*.78)score-=min(12.0,2.8*projection.frame.distance/max(1.0,depth))
            }
            if(score>bestScore){bestScore=score;best=angle}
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
