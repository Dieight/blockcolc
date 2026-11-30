package com.blockcolc.world

import com.blockcolc.world.generation.AttributeBlockGeometry
import com.blockcolc.world.generation.BlockPoint
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.math.*

/** Trace the union of the installed building triangles from a settled viewpoint. Flooding the
 * outside ignores windows, door holes and all shared voxel edges. Every resulting strip is
 * placed at the adjacent real surface depth, so terrain and neighbouring buildings still hide it. */
object WorldBuildingContour {
    private data class Edge(val x:Double,val y:Double,val depth:Double,val outX:Double,val outY:Double)
    private val feather by lazy {
        val alpha=intArrayOf(0,90,182,201,175,137,102,74,52,35,22,13,7,3,0)
        val pixels=ByteBuffer.allocate(4*alpha.size)
        for(a in alpha)pixels.put(255.toByte()).put(255.toByte()).put(255.toByte()).put(a.toByte())
        pixels.flip()
        NativePixelTexture(alpha.size,1,pixels,mipmaps=false,wrapS=1001,wrapT=1001,minFilter=1006,magFilter=1006,anisotropy=1f)
    }
    fun trace(index:NativeWorldPickIndex,id:String,projection:WorldScreenProjection,source:NativePacketSource?=null):NativePacketSource {
        val empty=WorldInterfaceCompiler.emptyContour
        val owner=index.owner(id)?:return empty
        val bounds=owner.extent()?:return empty
        val box=(0..7).map{i->BlockPoint(if(i and 1==0)bounds.low[0] else bounds.high[0],
            if(i and 2==0)bounds.low[1] else bounds.high[1],if(i and 4==0)bounds.low[2] else bounds.high[2])}
        fun forward(p:BlockPoint)=NativeWorldNavigation.dot(NativeWorldNavigation.sub(p,projection.frame.eye),projection.forward)
        val visible=box.filter{forward(it)>.08}.toMutableList()
        for(i in box.indices)for(bit in listOf(1,2,4))if(i and bit==0){
            val a=box[i];val b=box[i or bit];val za=forward(a);val zb=forward(b)
            if((za>.08)!=(zb>.08)){
                val t=(.08-za)/(zb-za)
                visible+=BlockPoint(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t,a.z+(b.z-a.z)*t)
            }
        }
        val corners=visible.mapNotNull(projection::screen)
        if(corners.isEmpty())return empty
        val mesh=source?.let{WorldMeshDepth(projection,230).apply{add(it,false)}}
        val x0=max(-4.0,corners.minOf{it.first}-4);val x1=min(projection.width+4.0,corners.maxOf{it.first}+4)
        val y0=max(-4.0,corners.minOf{it.second}-4);val y1=min(projection.height+4.0,corners.maxOf{it.second}+4)
        if(x1-x0<3 || y1-y0<3)return empty
        val stride=max(2.0,max(x1-x0,y1-y0)/76)
        val nx=ceil((x1-x0)/stride).toInt()+3
        val ny=ceil((y1-y0)/stride).toInt()+3
        fun x(i:Int)=x0+(i%nx-1)*stride
        fun y(i:Int)=y0+(i/nx-1)*stride
        fun depth(px:Double,py:Double):Double {
            if(mesh!=null)return mesh.at(px,py)
            val ray=projection.ray(px,py)
            val hit=owner.hit(ray,Double.POSITIVE_INFINITY)
            return hit*NativeWorldNavigation.dot(ray.direction,projection.forward)
        }
        val depths=DoubleArray(nx*ny){Double.POSITIVE_INFINITY}
        for(j in 1 until ny-1)for(i in 1 until nx-1){val n=j*nx+i;depths[n]=depth(x(n),y(n))}
        val outside=BooleanArray(depths.size)
        val queue=java.util.ArrayDeque<Int>()
        fun visit(n:Int){if(n in depths.indices&&!outside[n]&&!depths[n].isFinite()){outside[n]=true;queue.add(n)}}
        visit(0)
        while(queue.isNotEmpty()){
            val n=queue.remove()
            if(n%nx>0)visit(n-1)
            if(n%nx<nx-1)visit(n+1)
            visit(n-nx);visit(n+nx)
        }
        val edges=HashMap<Long,Edge>()
        fun crossing(a:Int,b:Int):Edge?{
            if(outside[a]==outside[b])return null
            val inside=if(outside[a])b else a;val out=if(outside[a])a else b
            if(!depths[inside].isFinite())return null
            val key=min(a,b).toLong()*depths.size+max(a,b)
            return edges.getOrPut(key){
                var sx=x(inside);var sy=y(inside);var ex=x(out);var ey=y(out);var d=depths[inside]
                repeat(4){
                    val mx=(sx+ex)*.5;val my=(sy+ey)*.5;val sampled=depth(mx,my)
                    if(sampled.isFinite()){sx=mx;sy=my;d=sampled}else{ex=mx;ey=my}
                }
                Edge((sx+ex)*.5,(sy+ey)*.5,d,(x(out)-x(inside))/stride,(y(out)-y(inside))/stride)
            }
        }
        val vertices=ArrayList<Float>();val uvs=ArrayList<Float>();val indices=ArrayList<Int>()
        val width=(min(projection.width,projection.height)*.010).coerceIn(3.5,12.5)
        fun segment(a:Edge,b:Edge){
            val dx=b.x-a.x;val dy=b.y-a.y;val len=hypot(dx,dy)
            if(len<.15)return
            val side=if((-dy*(a.outX+b.outX)+dx*(a.outY+b.outY))<0)-1 else 1
            val ox=-dy/len*side;val oy=dx/len*side
            val start=vertices.size/3
            for((end,edge) in listOf(a,b).withIndex())for(k in 0..1){
                val expansion=if(k==0)-width*.07 else width
                val along=if(end==0)-.20 else .20
                val point=projection.at(edge.x+ox*expansion+along*dx/len,edge.y+oy*expansion+along*dy/len,edge.depth-.015)
                vertices.add(point.x.toFloat());vertices.add(point.y.toFloat());vertices.add(point.z.toFloat())
                uvs.add(k.toFloat());uvs.add(.5f)
            }
            for(i in intArrayOf(0,1,2,1,3,2))indices.add(start+i)
        }
        for(j in 0 until ny-1)for(i in 0 until nx-1){
            val a=j*nx+i;val b=a+1;val c=b+nx;val d=a+nx
            val row=listOfNotNull(crossing(a,b),crossing(b,c),crossing(c,d),crossing(d,a))
            if(row.size>=2)segment(row[0],row[1])
            if(row.size==4)segment(row[2],row[3])
        }
        if(vertices.isEmpty())return empty
        val geo=AttributeBlockGeometry(vertices.toFloatArray(),FloatArray(vertices.size){if(it%3==1)1f else 0f},uvs.toFloatArray(),index=indices.toIntArray())
        val mat=NativeRenderMaterial(texture=feather,transparent=true,side=NativeFaceSide.DOUBLE,unlit=true,
            depthTest=true,depthWrite=false,fog=false,toneMapped=false)
        return NativePacketBuilder(PacketOwners.INTERFACE_CONTOUR).also{
            it.add(geo,mat,FloatBuffer.wrap(FloatArray(16){i->if(i%5==0)1f else 0f}),castShadow=false,receiveShadow=false)
        }.build()
    }
}
