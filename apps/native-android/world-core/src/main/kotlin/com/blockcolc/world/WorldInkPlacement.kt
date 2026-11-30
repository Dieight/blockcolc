package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.*

/** Choose physical ink positions for the arrival shot. This runs on world preparation, once
 * per scene/viewport. Afterwards the anchors stay in the town; orbiting introduces real
 * parallax and intervening meshes can occlude them. */
class WorldInkPlacement(private val camera:NativeSceneCamera,private val homes:List<NativeOrbitTarget>,
                        private val room:NativeInteriorPose?,private val width:Int,private val height:Int,
                        private val world:NativeWorldPickIndex,private val occlusion:WorldInterfaceOcclusion) {
    private data class Mark(val x:Double,val y:Double,val w:Double,val h:Double,val depth:Double=1.0)
    fun place(layout:WorldInterfaceLayout):WorldInterfaceLayout{
        if(width<=0 || height<=0)return layout
        val orbit=NativeWorldNavigation(camera,homes,width.toDouble()/height)
        orbit.interior(room)
        orbit.interfaceFraming(layout.framing)
        orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,layout.framing.anchor.subject?.id),true)
        val projection=orbit.projection(width,height)
        val framing=layout.framing
        val shot=framing.shot
        val short=min(width,height).toDouble()
        val near=if(room==null).6 else .18
        val subject=if(room!=null) 3.5 else max(near*2,projection.frame.distance-framing.nearDepth)
        val viewportSlope=2*tan(projection.frame.fov*PI/360)/height
        val body=layout.objects.map{it.obj}
        val cells=body.filter{it.role==WorldInterfaceRole.CELL}
        val hero=body.firstOrNull{it.role==WorldInterfaceRole.DISPLAY}
        val ordinary=body.filter{it!==hero && it.role!=WorldInterfaceRole.CELL}
        val wide=width>height
        fun actions(items:List<WorldInterfaceObject>,item:WorldInterfaceObject,top:Double,bottom:Double):Mark{
            val i=max(0,items.indexOf(item))
            val cols=if(wide)min(4,max(1,items.size)) else if(items.size==1)1 else 2
            val rows=max(1,(items.size+cols-1)/cols)
            val x=(i%cols+.5)/cols
            val y=if(rows==1)(bottom+top)*.5 else top+(bottom-top)*(i/cols)/(rows-1)
            return Mark(x,y,.85/cols,(if(wide).105 else .136).coerceAtMost((bottom-top+.10)*height/short/rows),.72+i/cols*.015)
        }
        fun mark(o:WorldInterfaceObject):Mark{
            val close=shot in setOf(WorldInterfaceShot.QUICK,WorldInterfaceShot.ARMED,WorldInterfaceShot.FOCUS,WorldInterfaceShot.REST)
            if(close){
                if(o===hero)return Mark(if(wide).23 else .30,if(shot==WorldInterfaceShot.FOCUS).80 else .71,
                    if(wide).34 else .53,if(shot==WorldInterfaceShot.FOCUS).156 else .21,.92)
                if(o.id=="clock/scale")return Mark(if(wide).22 else .28,.78,if(wide).255 else .45,.073,.90)
                if(o.id=="clock/info")return Mark(.79,.195,if(wide).26 else .34,.174,.99)
                if(o.action=="timer/start")return Mark(if(wide).22 else .28,.86,if(wide).31 else .47,.102,.87)
                if(o.action=="open/end")return Mark(if(wide).34 else .62,.83,.25,.08,.89)
                return actions(ordinary.filterNot{it.id in setOf("clock/scale","clock/info")||it.action=="timer/start"},o,.64,.87)
            }
            if(shot==WorldInterfaceShot.OVERVIEW){
                if(o===hero)return Mark(.36,.17,.64,.205,.94)
                if(o.id=="overview/goal")return Mark(.26,.31,.43,.141,.87)
                if(o.id=="overview/buildings")return Mark(.73,.31,.43,.141,.89)
                val links=ordinary.filterNot{it.id in setOf("overview/goal","overview/buildings")}
                return actions(links,o,.68,.86)
            }
            if(o===hero)return Mark(if(wide).28 else .46,.15,if(wide).47 else .77,.168,.94)
            if(o.role==WorldInterfaceRole.CELL){
                val i=cells.indexOf(o)
                val cellW=if(wide).073 else .122
                return Mark(.5+(i%7-3)*cellW,.239+(i/7)*.047,cellW*.86,if(wide).062 else .084,.88+i/7*.014)
            }
            return actions(ordinary,o,if(wide).65 else .661,if(wide).90 else .892)
        }
        data class Position(val center:BlockPoint,val width:Double,val height:Double)
        fun position(m:Mark):Position{
            val x=m.x*width;val y=m.y*height
            val ray=projection.ray(x,y)
            val forward=NativeWorldNavigation.dot(ray.direction,projection.forward)
            val distance=(subject*m.depth+projection.eyeOffset)/forward
            val nearest=min(world.pick(ray)?.distance?:distance,world.nearestOpaque(ray,distance)?:distance)
            var limit=min(nearest,distance)
            if(occlusion.blocked(ray,limit)){
                var low=0.0;var high=limit
                repeat(8){val mid=(low+high)*.5;if(occlusion.blocked(ray,mid))high=mid else low=mid}
                limit=low
            }
            val safe=(limit-min(if(room!=null).23 else 1.75,limit*.085)).coerceAtLeast(near)*forward
            val units=(if(projection.orthographic)projection.frame.distance else safe)*viewportSlope
            return Position(projection.at(x,y,safe),m.w*width*units,m.h*short*units)
        }
        val marks=layout.objects.associate{it.obj.id to position(mark(it.obj))}
        val byOriginal=layout.objects.associateBy{it.center}
        val objects=layout.objects.map{item->val p=marks.getValue(item.obj.id);item.copy(center=p.center,width=p.width,height=p.height)}
        val letters=layout.lettering.map{word->
            val item=byOriginal[word.center]
            val p=if(item!=null)marks.getValue(item.obj.id) else position(Mark(if(wide).24 else .29,.647,if(wide).35 else .48,.067,.94))
            word.copy(center=p.center,width=p.width,height=p.height)
        }
        return WorldInterfaceLayout(layout.scene,framing,letters,objects)
    }
}
