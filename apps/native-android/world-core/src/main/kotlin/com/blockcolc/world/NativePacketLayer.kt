package com.blockcolc.world

enum class NativePacketLayer(val wire:String){STATIC("static"),CLOUDS("clouds"),PRECIPITATION("precipitation"),SKY("sky"),LIGHTNING("lightning"),ANIMALS("animals")}

object PacketOwners {
    const val NEIGHBOURS="village:lights"
    const val INTERFACE="interface:district"
    const val INTERFACE_CONTOUR="interface:contour"
    const val INTERFACE_READOUT="interface:readout"
    const val INTERIOR="interior:study"
    const val CLOUDS="atmosphere:clouds"
    const val PRECIPITATION="atmosphere:precipitation"
    const val SKY="atmosphere:sky"
    const val LIGHTNING="atmosphere:lightning"
    const val ANIMALS="wildlife:animals"
    const val BLUEPRINT_PLACEHOLDER="preview:unknown-blueprint"
    const val CONSTRUCTION_WAVE="effect:construction"
    fun valid(owner:String)=owner.length in 1..256&&(owner=="world"||replaceable(owner))
    fun replaceable(owner:String)=owner.startsWith("building:")||owner.startsWith("reward:")||owner==CLOUDS||owner==PRECIPITATION||owner==SKY||owner==LIGHTNING||owner==ANIMALS||owner==INTERIOR||owner==NEIGHBOURS||owner==BLUEPRINT_PLACEHOLDER||owner==CONSTRUCTION_WAVE||
        owner==INTERFACE||owner==INTERFACE_READOUT||owner==INTERFACE_CONTOUR
}
