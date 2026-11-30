package com.blockcolc.world

import kotlin.math.*

/** A clock gantry, timber yard, terraced garden, post office, workshop, desk and bell tower.
 * All dimensions are in the district's local block space; there is no viewport-sized surface. */
object WorldInterfaceArchitecture {
    private const val timber=0x624834
    private const val limestone=0xddc79f
    private const val slate=0x37504e
    private const val brass=0xe8aa4e
    private const val tile=0xa75944
    private const val copper=0x3f887b
    private val colors=listOf(0x626c53,0x9db870,0x79b36e,0x418e64,0x166552)
    fun layout(scene:WorldInterfaceScene,anchor:WorldInterfaceAnchor):WorldInterfaceLayout {
        val boxes=ArrayList<SiteBox>();val words=ArrayList<SiteLettering>();val objects=ArrayList<SiteObject>()
        fun b(x:Double,y:Double,z:Double,w:Double,h:Double,d:Double,col:Int){boxes+=SiteBox(x,y,z,w,h,d,col)}
        fun text(value:String,x:Double,y:Double,z:Double,w:Double,h:Double,live:Boolean=false){
            if(value.isNotBlank())words+=SiteLettering(value,x,y,z,w,h,live)
        }
        fun pier(x:Double,z:Double,h:Double,col:Int){
            b(x,-.45,z,.65,.95,.72,slate);b(x,h/2,z,.38,h,.41,col);b(x,h,z,.59,.16,.56,limestone)
        }
        val hero=scene.objects.firstOrNull{it.role==WorldInterfaceRole.DISPLAY}
        // The main inscription belongs to a different working structure in each district.
        when(scene.site){
            WorldInterfaceSite.CLOCK -> {
                for(side in listOf(-1,1)){val x=side*3.9;pier(x,-.45,4.0,timber)
                    b(x,4.05,-.45,1.1,.5,1.0,copper);b(x,4.41,-.45,.72,.28,.75,brass)
                    b(x,2.85,-.04,.48,.48,.44,brass)}
                b(0.0,3.9,-.46,8.0,.29,.49,timber);b(0.0,3.53,-.45,.15,.62,.16,brass)
                b(0.0,.44,-.45,.32,.65,.31,brass);b(0.0,.25,-.45,.74,.36,.5,brass)
            }
            WorldInterfaceSite.TASKS -> {
                for(x in listOf(-3.9,3.9))pier(x,-.7,3.4,timber)
                b(0.0,3.5,-.7,9.1,.36,.64,timber)
                for(i in 0..4)b(-3.7+i*.48,3.84+i*.17,-.7,.65,.24,.68,brass)
                b(3.4,2.76,-.69,.1,1.25,.12,slate);b(3.15,2.14,-.69,.62,.16,.2,brass)
                for(i in 0..2)b(-3.6+i*.5,.3,0.0,.42,.59,1.46,timber)
            }
            WorldInterfaceSite.STATISTICS -> {
                for(i in 0..4){val x=(i-2)*1.43;val h=1.0+i*.52
                    b(x,h/2,-1.05,.62,h,.75,colors[i]);b(x,h,-1.05,.86,.16,.92,limestone)}
                b(0.0,.05,-.72,7.9,.28,1.33,slate)
            }
            WorldInterfaceSite.FRIENDS -> {
                pier(-3.42,-.75,3.6,copper);pier(3.42,-.75,3.6,copper)
                for(i in 0..4)b(0.0,3.64+i*.18,-.68,8.0-i*.78,.2,1.75-i*.22,tile)
                for(x in listOf(-3.35,3.35)){b(x,2.6,-.05,.65,.8,.58,brass);b(x,3.05,-.05,.78,.18,.7,slate)}
            }
            WorldInterfaceSite.SETTINGS -> {
                for(i in 0..2){val x=-3.35+i*.65;b(x,(2.4+i*.52)/2,-.6,.43,2.4+i*.52,.53,copper)
                    b(x,2.4+i*.52,-.6,.67,.27,.72,brass)}
                pier(3.62,-.6,3.67,timber);b(.7,3.78,-.6,6.2,.25,.52,slate)
            }
            WorldInterfaceSite.STUDY -> {
                b(0.0,.75,-.66,7.1,.24,1.1,timber)
                for(x in listOf(-2.9,2.9)){b(x,.37,-.66,.3,.75,.62,timber);pier(x,-1.12,2.98,timber)}
                for(i in 0..4)b(-3.0+i*.37,1.45,-.65,.3,1.16-(i%3)*.2,.7,listOf(copper,tile,brass)[i%3])
                b(2.7,2.7,-.7,.65,.64,.61,brass)
            }
            WorldInterfaceSite.REPORT -> {
                for(x in listOf(-3.55,3.55))pier(x,-.7,4.2,limestone)
                for(i in 0..3)b(0.0,4.25+i*.19,-.7,8.1-i*1.45,.22,1.5-i*.22,copper)
                b(0.0,3.65,-.75,.4,.7,.4,brass);b(0.0,3.38,-.75,.85,.24,.69,brass)
            }
        }
        if(scene.site==WorldInterfaceSite.CLOCK){
            when(hero?.id){
                "clock/focus","clock/extension"->{
                    val extension=hero.id=="clock/extension"
                    for(side in listOf(-1,1)) {
                        b(side*3.53,2.38,-.52,.13,2.64,.14,brass)
                        b(side*3.53,if(extension)2.45 else 1.42,-.51,.52,.65,.49,if(extension)tile else copper)
                    }
                    for(i in 0..7)b((i-3.5)*.51,.48,-.44,.22,.16,.31,brass)
                }
                "clock/rest"->{
                    for(side in listOf(-1,1)){
                        b(side*3.6,.41,.53,.94,.81,.84,tile);b(side*3.6,1.16,.53,.22,1.17,.22,timber)
                        for(i in 0..2)b(side*3.6,1.55+i*.33,.53,1.36-i*.32,.4,1.05-i*.24,colors[i+2])
                    }
                }
                "clock/prepared","clock/waiting"->{
                    for(side in listOf(-1,1)){b(side*3.55,2.94,.05,.45,.64,.39,brass)
                        b(side*3.55,3.34,.05,.63,.18,.55,slate)}
                }
            }
        }
        // Narrow rails carry the cut-out lettering. The gaps between strokes open onto the town.
        b(0.0,4.18,-.37,7.15,.14,.25,brass)
        for(x in listOf(-2.7,2.7))b(x,3.74,-.39,.14,.97,.2,timber)
        if(hero!=null){
            b(0.0,1.52,-.2,6.0,.13,.24,slate)
            for(x in listOf(-2.51,2.51))b(x,.78,-.21,.17,1.52,.2,timber)
        }
        // Hero inscriptions are seated between the uprights. Individual glyphs have transparent
        // space around their strokes, so the existing building is visible through the lettering.
        text(scene.title,0.0,4.58,-.10,7.4,.62)
        if(hero!=null){
            val large=hero.value.isNotBlank()
            text(if(large)hero.value else hero.text,0.0,2.32,.05,7.7,if(large)1.65 else .97,live=large)
            if(large)text(hero.text,0.0,1.05,.16,7.3,.72)
            objects+=SiteObject(hero,0.0,2.0,.03,7.5,2.3,.44)
        }
        val entries=scene.objects.filter{it!==hero && it.role!=WorldInterfaceRole.NAVIGATION && it.role!=WorldInterfaceRole.CELL}
        val cells=scene.objects.filter{it.role==WorldInterfaceRole.CELL}
        val navigation=scene.objects.filter{it.role==WorldInterfaceRole.NAVIGATION}
        var lastZ=2.2
        if(cells.isNotEmpty()){
            val columns=7
            cells.forEachIndexed{i,obj->
                val x=(i%columns-3)*1.15;val z=2.3+i/columns*.78
                val h=.22+.16*obj.level.coerceIn(0,4);b(x,h/2,z,1.02,h,.67,colors[obj.level.coerceIn(0,4)])
                if(obj.selected)b(x,h+.09,z,.58,.17,.35,brass)
                objects+=SiteObject(obj,x,h/2,z,1.03,h+.14,.67);lastZ=max(lastZ,z+.7)
            }
        }
        entries.forEachIndexed{i,obj->
            val row=i/2
            val single=i==entries.lastIndex && i%2==0
            val side=if(i%2==0)-1 else 1
            val x=if(single)0.0 else side*(2.37+(row%2)*.16)
            val z=if(cells.isEmpty())2.2+row*2.68 else lastZ+1.25+row*2.68
            val top=1.1+(i%2)*.16
            val col=if(obj.selected)brass else when(scene.site){
                WorldInterfaceSite.TASKS -> timber
                WorldInterfaceSite.FRIENDS,WorldInterfaceSite.REPORT -> tile
                WorldInterfaceSite.STUDY -> if(i%2==0)copper else tile
                else -> copper
            }
            when(scene.site){
                WorldInterfaceSite.TASKS -> {
                    for(dx in listOf(-1.48,1.48)){b(x+dx,.65,z-.4,.27,1.6,.32,timber);b(x+dx,.2,z,.54,.42,.92,slate)}
                    b(x,1.44,z-.4,3.55,.24,.4,col);b(x,.33,z,2.64,.2,.85,limestone)
                }
                WorldInterfaceSite.STATISTICS -> {
                    repeat(4){j->val h=.22+j*.18; b(x-1.37+j*.43,h/2,z-.35,.32,h,.48,colors[(j+obj.level).coerceIn(0,4)])}
                    b(x,.13,z,3.55,.26,.91,slate)
                }
                WorldInterfaceSite.FRIENDS -> {
                    b(x-.96,.59,z-.18,.2,1.18,.24,timber);b(x-.85,1.1,z-.18,1.38,.72,.82,col)
                    b(x-.85,1.49,z-.18,1.13,.18,.75,brass)
                }
                WorldInterfaceSite.STUDY -> {
                    for(j in 0..2)b(x,.14+j*.22,z-.18,2.8-j*.22,.19,.94,if(j%2==0)col else limestone)
                    b(x-.98,.98,z-.35,.3,.81,.52,brass)
                }
                WorldInterfaceSite.SETTINGS -> {
                    b(x,.22,z,2.8,.45,.93,slate);b(x-1.16,.74,z-.15,.35,.88,.38,col)
                    b(x-1.16,1.2,z-.15,.77,.27,.72,brass);b(x+.98,.58,z-.15,.5,.43,.54,col)
                }
                else -> {
                    b(x,.18,z,2.82,.48,1.1,slate);b(x,.68,z-.2,2.36,.52,.7,col)
                    b(x,top,z-.28,1.88,.2,.57,brass)
                }
            }
            text(obj.text,x,top+.29,z+.46,4.32,.84)
            if(obj.value.isNotBlank())text(obj.value,x,top-.46,z+.64,4.23,.56,live=obj.role==WorldInterfaceRole.DISPLAY)
            objects+=SiteObject(obj,x,top+.05,z+.35,4.25,1.56,.87)
        }
        val paths=if(entries.isEmpty())lastZ+1.2 else (if(cells.isEmpty())2.2 else lastZ+1.25)+(entries.lastIndex/2)*2.68+2.35
        // Engraved district waystones form a shallow arc along the front of the site.
        val navColumns=min(5,navigation.size).coerceAtLeast(1)
        navigation.forEachIndexed{i,obj->
            val row=i/navColumns
            val count=min(navColumns,navigation.size-row*navColumns)
            val gap=if(count==1)0.0 else min(2.54,8.7/(count-1))
            val x=(i%navColumns-(count-1)*.5)*gap
            val z=paths+row*2.9+(1-abs(x)/4.6)*.48
            b(x,.15,z,1.72,.46,.91,slate);b(x,.6,z-.18,1.17,.55,.72,if(obj.selected)brass else limestone)
            b(x,.95,z-.21,.84,.22,.56,if(obj.selected)brass else colForDistrict(i))
            text(obj.text,x,1.31,z+.19,2.46,.66);objects+=SiteObject(obj,x,.92,z+.1,2.44,1.55,1.00)
        }
        val end=paths+(if(navigation.isEmpty())0.0 else (navigation.lastIndex/navColumns)*2.9)+1
        val pitch=Math.toRadians(scene.site.pitch)
        val spanY=end*sin(pitch)+cos(pitch)*4.9
        val framing=WorldInterfaceFraming(scene.site,anchor,anchor.point(0.0,1.75,end*.34),10.8*anchor.scale,
            (spanY+3.0)*anchor.scale,(end*.62+1.0)*anchor.scale)
        return WorldInterfaceLayout(framing,boxes,words,objects)
    }
    private fun colForDistrict(index:Int)=listOf(copper,tile,slate,timber,brass)[index%5]
}
