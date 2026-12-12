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
        val plane=WorldInkPlane.fromNormal(BlockPoint(cos(anchor.bearing),.15,sin(anchor.bearing)),6.0,-2.0)
        fun inscribe(item:WorldInterfaceObject,text:String,x:Double,y:Double,z:Double,w:Double,h:Double,
                     live:Boolean=false,tint:Int=0xffffff,graphic:WorldInkGraphic?=null,type:WorldInkType=WorldInkType.LABEL){
            val c=anchor.point(x,y,z)
            ink+=SiteLettering(text,c,w*unit,h*unit,live,tint,graphic,type=type,plane=plane,sourceId=item.id)
            targets+=SiteObject(item,c,w*unit,h*unit,plane)
        }
        fun detail(item:WorldInterfaceObject,text:String,kind:WorldInkDetail,type:WorldInkType,w:Double,h:Double,
                   graphic:WorldInkGraphic?=null){
            val source=targets.last{it.obj.id==item.id}
            val delta=when(kind){WorldInkDetail.CAPTION_ABOVE->source.height*.65;WorldInkDetail.CAPTION_BELOW,WorldInkDetail.WEEK->-source.height*.59;else->0.0}
            val center=plane.corner(source.center,0.0,delta)
            ink+=SiteLettering(text,center,w*unit,h*unit,graphic=graphic,type=type,plane=plane,sourceId=item.id,detail=kind)
        }
        fun legend(o:WorldInterfaceObject)=listOf(o.text,o.value).filter{it.isNotBlank()}.joinToString("\n")
        val primary=scene.objects.firstOrNull{it.role==WorldInterfaceRole.DISPLAY}
        val close=scene.shot in setOf(WorldInterfaceShot.QUICK,WorldInterfaceShot.ARMED,WorldInterfaceShot.FOCUS,WorldInterfaceShot.REST)
        val cluster=HashSet<String>()
        if(close){
            primary?.let{
                val focused=scene.shot==WorldInterfaceShot.FOCUS || scene.shot==WorldInterfaceShot.REST
                inscribe(it,it.value.ifBlank{it.text},if(focused)-2.25 else -2.70,if(focused)1.0 else 1.94,1.10,
                    if(focused)3.15 else 4.70,if(focused).93 else 1.38,true,type=WorldInkType.TIMER)
                if(!focused && it.text.isNotBlank())detail(it,it.text,WorldInkDetail.CAPTION_ABOVE,WorldInkType.CAPTION,3.7,.44)
                cluster+=it.id
            }
            scene.objects.find{it.id=="clock/scale"}?.let{
                val scale=scene.timeScale
                val tick=scale?.let{s->((s.minutes-s.minMinutes).toDouble()/(s.maxMinutes-s.minMinutes).coerceAtLeast(1)*12).roundToInt().coerceIn(0,12)}?:6
                inscribe(it,it.text,-2.68,.93,1.18,4.78,.61,true,graphic=WorldTimeTicks(tick))
                cluster+=it.id
            }
            scene.objects.find{it.id=="clock/info"}?.let{
                inscribe(it,legend(it),3.5,facadeTop+.65,-.45,3.25,1.51,type=WorldInkType.NOTE)
                detail(it,"",WorldInkDetail.ANCHOR,WorldInkType.FIGURE,.70,.20,WorldInkAnchor)
                cluster+=it.id
            }
            scene.objects.find{it.id=="timer/start"}?.let{
                inscribe(it,it.text,-2.60,.16,1.39,3.82,.69);cluster+=it.id
            }
        }
        val overview=scene.shot==WorldInterfaceShot.OVERVIEW
        if(!close && primary!=null){
            val weekly=overview && primary.id=="overview/summary"
            val exhibit = scene.shot == WorldInterfaceShot.GALLERY && primary.id == "gallery/subject"
            // The date and lifetime total can change width without rescaling the building name.
            val headline = when { weekly -> primary.value; exhibit -> primary.text; else -> legend(primary) }
            inscribe(primary,headline,if(overview)-1.60 else -.85,if(overview)3.35 else facadeTop+.62,-.30,
                if(overview)7.2 else 7.85,if(overview)1.90 else 1.40,type=if(weekly)WorldInkType.SKY_METRIC else WorldInkType.TITLE)
            if(weekly)detail(primary,primary.text,WorldInkDetail.CAPTION_ABOVE,WorldInkType.SKY_CAPTION,4.25,.53)
            if(overview && primary.samples.size==7)detail(primary,"",WorldInkDetail.WEEK,WorldInkType.FIGURE,2.75,.42,
                WorldWeekInk(primary.samples.map{it.coerceIn(0,4)}))
            if (exhibit) {
                if (primary.value.isNotBlank())
                    detail(primary,primary.value,WorldInkDetail.CAPTION_BELOW,WorldInkType.CAPTION,7.85,.82)
                detail(primary,"",WorldInkDetail.ANCHOR,WorldInkType.FIGURE,.70,.20,WorldInkAnchor)
            }
            cluster+=primary.id
        }
        val days=scene.objects.filter{it.role==WorldInterfaceRole.CELL}
        val colors=intArrayOf(0xc3cecf,0xe1eeee,0xb4e7e2,0x8ce3d9,0x72e1d3)
        for((i,day) in days.withIndex()){
            val x=(i%7-3)*1.03
            val y=facadeTop-.72-i/7*.86
            val dayText=day.text
            inscribe(day,dayText,x,y,.28+i/7*.06,.87,.72,tint=if(day.selected)0xffffff else colors[day.level.coerceIn(0,4)],type=WorldInkType.DATE)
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
            val text=legend(o)
            val tint=if(o.role==WorldInterfaceRole.ACTION && o.action==null)0xb6c2c7 else 0xffffff
            val type=when{ overview && (o.id=="overview/directory" || o.id.startsWith("directory/"))->WorldInkType.SKY_NAV
                o.id=="gallery/subject" || o.id=="directory/destination"->WorldInkType.TITLE
                o.id=="gallery/track" ->WorldInkType.SKY_METRIC
                o.role==WorldInterfaceRole.METER ->WorldInkType.FIGURE
                else->WorldInkType.LABEL }
            inscribe(o,text,x,y,depth,if(close)3.45 else 8.65/columns,if(close).83 else .97,tint=tint,type=type)
            if (o.id == "gallery/track") {
                if (!o.rangeStart) detail(o,"",WorldInkDetail.PREVIOUS,WorldInkType.FIGURE,.28,.40,WorldGalleryArrow.PREVIOUS)
                if (!o.rangeEnd) detail(o,"",WorldInkDetail.NEXT,WorldInkType.FIGURE,.28,.40,WorldGalleryArrow.NEXT)
            }
            if(o.id=="overview/directory")detail(o,"",WorldInkDetail.ANCHOR,WorldInkType.FIGURE,.72,.20,WorldInkAnchor)
        }
        // Bind a small, finite air field to the main reading groups. Calendar
        // dates and directory arrows share the field of their heading.
        val airSources=when {
            close -> listOfNotNull(primary,scene.objects.find{it.id=="clock/info"})
            overview -> listOfNotNull(primary?:scene.objects.find{it.id=="directory/destination"},scene.objects.find{it.id=="overview/directory"})
            scene.shot==WorldInterfaceShot.GALLERY -> listOfNotNull(scene.objects.find{it.id=="gallery/subject"})
            else -> listOfNotNull(primary,ordinaryAnchor(remainder))
        }
        for(source in airSources.distinctBy{it.id})detail(source,"",WorldInkDetail.AIR,WorldInkType.CAPTION,6.8,2.7,WorldAirField)
        val front=if(anchor.indoors).0 else anchor.subject?.let{hypot(anchor.origin.x-it.position.x,anchor.origin.z-it.position.z)}?:0.0
        val span=when(scene.shot){WorldInterfaceShot.QUICK->11.4;WorldInterfaceShot.ARMED->10.4
            WorldInterfaceShot.FOCUS->8.8;WorldInterfaceShot.REST->11.4;WorldInterfaceShot.GALLERY->13.8;else->12.9}
        val heightExtent=if(close)facadeTop+3.15 else max(facadeTop+3.0,rows*1.22+4.0)
        val pivot=if(close && !anchor.indoors)anchor.pivot.copy(
            x=anchor.pivot.x-sin(anchor.bearing)*unit*.78,
            y=anchor.pivot.y+min(.95,unit),
            z=anchor.pivot.z+cos(anchor.bearing)*unit*.78
        )else anchor.pivot
        val framing=WorldInterfaceFraming(scene.site,anchor,pivot,span*unit,heightExtent*unit,front+1.48*unit,scene.shot)
        return WorldInterfaceLayout(scene,framing,ink,targets)
    }
    private fun ordinaryAnchor(objects:List<WorldInterfaceObject>)=objects.firstOrNull{it.role==WorldInterfaceRole.ENTRY || it.role==WorldInterfaceRole.ACTION}
}
