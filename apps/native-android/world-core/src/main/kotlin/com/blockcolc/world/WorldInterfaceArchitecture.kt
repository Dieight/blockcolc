package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.*

/** The town and room own all solid scenery. Each datum lives at a point in those spaces. */
object WorldInterfaceArchitecture {
    fun layout(scene:WorldInterfaceScene,anchor:WorldInterfaceAnchor):WorldInterfaceLayout {
        val ink=ArrayList<SiteLettering>()
        val targets=ArrayList<SiteObject>()
        val unit=anchor.scale
        val height=anchor.subject?.let{it.height/unit}?:6.8
        val facadeTop=if(anchor.indoors)7.7 else height.coerceIn(5.0,10.5)
        fun inscribe(item:WorldInterfaceObject,text:String,x:Double,y:Double,z:Double,w:Double,h:Double,
                     live:Boolean=false,tint:Int=0xffffff,graphic:WorldInkGraphic?=null){
            val c=anchor.point(x,y,z)
            ink+=SiteLettering(text,c,w*unit,h*unit,live,tint,graphic)
            targets+=SiteObject(item,c,w*unit,h*unit)
        }
        fun legend(o:WorldInterfaceObject)=listOf(o.text,o.value).filter{it.isNotBlank()}.joinToString("\n")
        val primary=scene.objects.firstOrNull{it.role==WorldInterfaceRole.DISPLAY}
        val close=scene.shot in setOf(WorldInterfaceShot.QUICK,WorldInterfaceShot.ARMED,WorldInterfaceShot.FOCUS,WorldInterfaceShot.REST)
        val cluster=HashSet<String>()
        if(close){
            primary?.let{
                val focused=scene.shot==WorldInterfaceShot.FOCUS || scene.shot==WorldInterfaceShot.REST
                inscribe(it,it.value.ifBlank{it.text},if(focused)-2.25 else -2.70,if(focused)1.0 else 1.94,1.10,
                    if(focused)3.15 else 4.70,if(focused).93 else 1.38,true)
                cluster+=it.id
            }
            scene.objects.find{it.id=="clock/scale"}?.let{
                val scale=scene.timeScale
                val tick=scale?.let{s->((s.minutes-s.minMinutes).toDouble()/(s.maxMinutes-s.minMinutes).coerceAtLeast(1)*12).roundToInt().coerceIn(0,12)}?:6
                inscribe(it,it.text,-2.68,.93,1.18,4.78,.61,true,graphic=WorldInkGraphic.Scale(tick));cluster+=it.id
            }
            scene.objects.find{it.id=="clock/info"}?.let{
                val metric=it.value.ifBlank{it.text}
                inscribe(it,"⌁\n"+metric,3.5,facadeTop+.65,-.45,3.25,1.51)
                cluster+=it.id
            }
            scene.objects.find{it.action=="timer/start"}?.let{
                inscribe(it,"▸ "+it.text,-2.60,.16,1.39,3.82,.69);cluster+=it.id
            }
        }
        val overview=scene.shot==WorldInterfaceShot.OVERVIEW
        if(!close && primary!=null){
            inscribe(primary,legend(primary),if(overview)-1.60 else -.85,if(overview)3.35 else facadeTop+.62,-.30,
                if(overview)7.2 else 7.85,if(overview)1.90 else 1.40)
            cluster+=primary.id
        }
        val trend=scene.objects.filter{it.id.startsWith("overview/day/")}.sortedBy{it.id.substringAfterLast('/').toIntOrNull()}
        if(overview && trend.size in 2..14){
            val counts=trend.map{it.value.toIntOrNull()?.coerceAtLeast(0)?:0}
            ink+=SiteLettering("",anchor.point(1.05,1.80,-.2),6.4*unit,1.60*unit,graphic=WorldInkGraphic.Trend(counts))
            cluster+=trend.map{it.id}
        }
        val days=scene.objects.filter{it.role==WorldInterfaceRole.CELL}
        val colors=intArrayOf(0xaaa998,0xb7d398,0x95d88c,0x66ce93,0x46bc94)
        for((i,day) in days.withIndex()){
            val x=(i%7-3)*1.03
            val y=facadeTop-.72-i/7*.86
            val dayText=if(day.rangeStart)"‹"+day.text else if(day.rangeEnd)day.text+"›" else day.text
            inscribe(day,dayText,x,y,.28+i/7*.06,.87,.72,tint=if(day.selected)0xffdf7d else colors[day.level.coerceIn(0,4)])
            cluster+=day.id
        }
        val remainder=scene.objects.filterNot{it.id in cluster}
        val columns=when{close->1;remainder.size>5->3;remainder.size>1->2;else->1}
        val rows=(remainder.size+columns-1)/columns
        for((i,o) in remainder.withIndex()){
            val row=i/columns
            val column=i%columns
            val x=if(close)2.95 else (column-(columns-1)*.5)*(9.0/columns)
            val y=when{close->facadeTop*.57-row*1.08;overview->.18-row*1.14
                days.isNotEmpty()->facadeTop-5.45-row*.94;else->facadeTop-.91-row*1.20}
            val depth=if(close).82 else .30+row*.15+abs(x)*.06
            val text=when{ o.selected && o.role!=WorldInterfaceRole.DISPLAY->"› "+legend(o);else->legend(o) }
            val tint=if(o.role==WorldInterfaceRole.ACTION && o.action==null)0xb1b2a6 else 0xffffff
            inscribe(o,text,x,y,depth,if(close)3.45 else 8.65/columns,if(close).83 else .97,tint=tint)
        }
        val front=if(anchor.indoors).0 else anchor.subject?.let{hypot(anchor.origin.x-it.position.x,anchor.origin.z-it.position.z)}?:0.0
        val span=when(scene.shot){WorldInterfaceShot.QUICK->12.15;WorldInterfaceShot.ARMED->11.35
            WorldInterfaceShot.FOCUS->9.90;WorldInterfaceShot.REST->11.80;else->12.9}
        val heightExtent=if(close)facadeTop+3.15 else max(facadeTop+3.0,rows*1.22+4.0)
        val framing=WorldInterfaceFraming(scene.site,anchor,anchor.pivot,span*unit,heightExtent*unit,front+1.48*unit,scene.shot)
        return WorldInterfaceLayout(scene,framing,ink,targets)
    }
}
