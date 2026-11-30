package com.blockcolc.world

import kotlin.math.*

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
        val span=camera.volume.framingRadius.coerceIn(14.0,200.0)
        val height=town.maxOfOrNull{it.position.y+it.height}?:camera.target.y+5.0
        val sky=camera.target.copy(y=height+span*.22)
        return anchor.copy(origin=sky,scale=span*.102,pivot=camera.target)
    }
}
