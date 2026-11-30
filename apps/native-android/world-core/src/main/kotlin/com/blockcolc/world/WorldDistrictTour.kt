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
    fun anchor(site:WorldInterfaceSite,camera:NativeSceneCamera,building:NativeOrbitTarget?,town:List<NativeOrbitTarget>,
               room:NativeInteriorPose?,shot:WorldInterfaceShot=WorldInterfaceShot.STANDARD):WorldInterfaceAnchor {
        val anchor=WorldInterfaceAnchor.place(site,camera,building,room)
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
