package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import org.json.JSONObject
import java.util.concurrent.CancellationException
import kotlin.math.*

/** A bounded CPU depth image of the same installed vertex/instance buffers as the GPU.
 * A full glyph footprint and an exterior contour reuse its samples instead of tracing a BVH for each pixel. */
class WorldMeshDepth(val projection:WorldScreenProjection,columns:Int,includeTone:Boolean=false){
    private val nx=columns.coerceIn(32,256)
    private val ny=ceil(nx*projection.height.toDouble()/projection.width).toInt().coerceIn(24,512)
    private val depth=FloatArray(nx*ny){Float.POSITIVE_INFINITY}
    private val tone=if(includeTone)ByteArray(nx*ny){255.toByte()}else null
    private var surfaceTone:Byte=0
    private val slope=tan(projection.frame.fov*PI/360)
    private val xScale=projection.height.toDouble()/projection.width*nx/(2*slope)
    private val yScale=ny/(2*slope)
    private val minZ=.075
    fun at(x:Double,y:Double):Double {
        val ix=floor(x*nx/projection.width).toInt()
        val iy=floor(y*ny/projection.height).toInt()
        return if(ix in 0 until nx && iy in 0 until ny)depth[iy*nx+ix].toDouble() else Double.POSITIVE_INFINITY
    }
    fun nearest(x:Double,y:Double,halfWidth:Double,halfHeight:Double):Double {
        val x0=floor((x-halfWidth)*nx/projection.width).toInt().coerceIn(0,nx-1)
        val x1=ceil((x+halfWidth)*nx/projection.width).toInt().coerceIn(0,nx-1)
        val y0=floor((y-halfHeight)*ny/projection.height).toInt().coerceIn(0,ny-1)
        val y1=ceil((y+halfHeight)*ny/projection.height).toInt().coerceIn(0,ny-1)
        var result=Float.POSITIVE_INFINITY
        for(row in y0..y1)for(col in x0..x1)result=min(result,depth[row*nx+col])
        return result.toDouble()
    }
    /** Sample the actual material albedo and depth changes behind a word. The uncovered sky
     * also benefits from a fine contrast rim; it never becomes an opaque UI background. */
    fun backdrop(x:Double,y:Double,halfWidth:Double,halfHeight:Double):Pair<Boolean,Double>{
        var bright=0;var textureEdges=0.0;var depthEdges=0.0
        for(row in -1..1){
            var lastTone=-1;var lastDepth=0.0
            for(col in -3..3){
                val px=x+col*halfWidth/3;val py=y+row*halfHeight
                val ix=(px*nx/projection.width).toInt().coerceIn(0,nx-1);val iy=(py*ny/projection.height).toInt().coerceIn(0,ny-1)
                val at=iy*nx+ix;val light=tone?.get(at)?.toInt()?.and(255)?:255
                val surface=min(depth[at].toDouble(),projection.frame.distance*2)
                if(light>128)bright++
                if(lastTone>=0){textureEdges+=abs(light-lastTone)/255.0;depthEdges+=min(1.0,abs(surface-lastDepth)/(projection.frame.distance*.2))}
                lastTone=light;lastDepth=surface
            }
        }
        return (bright>=3) to (textureEdges+depthEdges)
    }
    private fun raster(x0:Double,y0:Double,z0:Double,x1:Double,y1:Double,z1:Double,x2:Double,y2:Double,z2:Double){
        val area=(x1-x0)*(y2-y0)-(y1-y0)*(x2-x0)
        if(abs(area)<.0001)return
        val firstX=floor(min(x0,min(x1,x2))).toInt().coerceAtLeast(0)
        val lastX=ceil(max(x0,max(x1,x2))).toInt().coerceAtMost(nx-1)
        val firstY=floor(min(y0,min(y1,y2))).toInt().coerceAtLeast(0)
        val lastY=ceil(max(y0,max(y1,y2))).toInt().coerceAtMost(ny-1)
        for(y in firstY..lastY)for(x in firstX..lastX){
            val dx=x+.5-x0;val dy=y+.5-y0
            val b=(dx*(y2-y0)-dy*(x2-x0))/area
            val c=((x1-x0)*dy-(y1-y0)*dx)/area
            val a=1-b-c
            if(min(a,min(b,c))<-.008)continue
            val z=if(projection.orthographic)a*z0+b*z1+c*z2 else 1/(a/z0+b/z1+c/z2)
            val index=y*nx+x
            if(z<depth[index]){depth[index]=z.toFloat();tone?.set(index,surfaceTone)}
        }
    }
    private fun screenX(x:Double,z:Double)=nx*.5+x*xScale/(if(projection.orthographic)projection.frame.distance else z)
    private fun screenY(y:Double,z:Double)=ny*.5-y*yScale/(if(projection.orthographic)projection.frame.distance else z)
    private fun clipAndDraw(a:BlockPoint,b:BlockPoint,c:BlockPoint){
        val clipped=ArrayList<BlockPoint>(4)
        var last=c
        for(p in listOf(a,b,c)){
            if((last.z>=minZ)!=(p.z>=minZ)){
                val t=(minZ-last.z)/(p.z-last.z)
                clipped+=BlockPoint(last.x+(p.x-last.x)*t,last.y+(p.y-last.y)*t,minZ)
            }
            if(p.z>=minZ)clipped+=p
            last=p
        }
        for(i in 1 until clipped.lastIndex){
            val p=clipped[0];val q=clipped[i];val t=clipped[i+1]
            raster(screenX(p.x,p.z),screenY(p.y,p.z),p.z,screenX(q.x,q.z),screenY(q.y,q.z),q.z,screenX(t.x,t.z),screenY(t.y,t.z),t.z)
        }
    }
    fun add(source:NativePacketSource,opaqueOnly:Boolean=true){
        val buffers=source.world?:return
        val descriptors=buffers.materials.map(::JSONObject)
        val materials=descriptors.map{m->
            !opaqueOnly || m.getBoolean("depthWrite") && !m.getBoolean("transparent") && m.getInt("billboard")==0}
        val albedos=if(tone==null)emptyList() else descriptors.map{material->
            val c=material.getJSONArray("color")
            val base=doubleArrayOf(c.getDouble(0),c.getDouble(1),c.getDouble(2))
            val texture=if(material.isNull("texture"))null else source.textures.getOrNull(material.getInt("texture"))
            texture?.let{t->val pixels=t.pixels();val average=DoubleArray(3)
                for(y in 0..3)for(x in 0..3){
                    val ix=((2*x+1)*t.width/8).coerceIn(0,t.width-1);val iy=((2*y+1)*t.height/8).coerceIn(0,t.height-1)
                    for(k in 0..2){val v=(pixels[(iy*t.width+ix)*4+k].toInt() and 255)/255.0;average[k]+=if(t.srgb)v.pow(2.2) else v}
                }
                for(k in 0..2)base[k]*=average[k]/16
            };base
        }
        val origin=projection.frame.eye;val right=projection.right;val up=projection.up;val forward=projection.forward
        val matrix=FloatArray(16)
        for(packet in buffers.packets){
            if(Thread.currentThread().isInterrupted)throw CancellationException()
            if(!materials[packet.material] || packet.layer!="static")continue
            val geometry=buffers.geometries[packet.geometry]
            val vertices=buffers.section(geometry.vertex);val indices=buffers.section(geometry.index).asIntBuffer()
            val transforms=buffers.section(packet.instances).asFloatBuffer()
            val coordinates=DoubleArray(geometry.vertexCount*5)
            for(instance in 0 until packet.count){
                if(instance%32==0 && Thread.currentThread().isInterrupted)throw CancellationException()
                transforms.position(instance*20);transforms.get(matrix)
                if(tone!=null){
                    val c=albedos[packet.material];val color=instance*20+16
                    val luminance=.2126*c[0]*transforms[color]+.7152*c[1]*transforms[color+1]+.0722*c[2]*transforms[color+2]
                    surfaceTone=(255*luminance.coerceIn(0.0,1.0).pow(1/2.2)).toInt().toByte()
                }
                for(i in 0 until geometry.vertexCount){
                    if(i%4096==0 && Thread.currentThread().isInterrupted)throw CancellationException()
                    val pos=i*geometry.vertexStride
                    val px=vertices.getFloat(pos).toDouble();val py=vertices.getFloat(pos+4).toDouble();val pz=vertices.getFloat(pos+8).toDouble()
                    val x=matrix[0]*px+matrix[4]*py+matrix[8]*pz+matrix[12]-origin.x
                    val y=matrix[1]*px+matrix[5]*py+matrix[9]*pz+matrix[13]-origin.y
                    val z=matrix[2]*px+matrix[6]*py+matrix[10]*pz+matrix[14]-origin.z
                    val vx=x*right.x+y*right.y+z*right.z
                    val vy=x*up.x+y*up.y+z*up.z
                    val vz=x*forward.x+y*forward.y+z*forward.z
                    val at=i*5
                    coordinates[at]=vx;coordinates[at+1]=vy;coordinates[at+2]=vz
                    if(vz>=minZ){coordinates[at+3]=screenX(vx,vz);coordinates[at+4]=screenY(vy,vz)}
                }
                var i=0
                while(i<geometry.indexCount){
                    if(i%12288==0 && Thread.currentThread().isInterrupted)throw CancellationException()
                    val a=indices[i++]*5;val b=indices[i++]*5;val c=indices[i++]*5
                    val az=coordinates[a+2];val bz=coordinates[b+2];val cz=coordinates[c+2]
                    if(min(az,min(bz,cz))>=minZ)raster(coordinates[a+3],coordinates[a+4],az,coordinates[b+3],coordinates[b+4],bz,coordinates[c+3],coordinates[c+4],cz)
                    else if(max(az,max(bz,cz))>=minZ){
                        fun point(n:Int)=BlockPoint(coordinates[n],coordinates[n+1],coordinates[n+2])
                        clipAndDraw(point(a),point(b),point(c))
                    }
                }
            }
        }
    }
}
