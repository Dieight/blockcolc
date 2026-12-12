package com.blockcolc.world

/** Public workspace interaction contract. Implementations project only current, visible world objects. */
interface WorldInterfaceControls {
    fun settledInterfaceShot(): WorldInterfaceShot? = null
    fun interfaceTargets(): List<WorldInterfaceTarget>
    fun reframeInterface()
    fun focusFurniture(id: String)
}
