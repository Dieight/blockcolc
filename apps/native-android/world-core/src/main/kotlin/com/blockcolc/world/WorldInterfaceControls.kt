package com.blockcolc.world

/** Public workspace interaction contract. Implementations project only current, visible world objects. */
interface WorldInterfaceControls {
    fun settledInterfaceShot(): WorldInterfaceShot? = null
    fun interfaceTargets(): List<WorldInterfaceTarget>
    fun presentScreen(layout: WorldScreenLayout?) {}
    fun observeHorizon(listener: ((WorldHorizon) -> Unit)?) {}
    /** An opt-in observation, active only while a short world menu is open. */
    fun observePanelAnchor(observer: (WorldRoof?) -> Unit): () -> Unit = {}
    fun reframeInterface()
    fun focusFurniture(id: String)
}
