package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import org.json.JSONObject
import java.util.concurrent.CancellationException
import kotlin.math.*

/** A bounded CPU depth image of the same installed vertex/instance buffers as the GPU.
 * A full glyph footprint and an exterior contour reuse its samples instead of tracing a BVH for each pixel. */
class WorldMeshDepth(val projection:WorldScreenProjection,columns:Int,includeTone:Boolean=false,private val maxDepth:Double=Double.POSITIVE_INFINITY){
    private val nx=columns.coerceIn(32,256)
    private val ny=ceil(nx*projection.height.toDouble()/projection.width).toInt().coerceIn(24,512)
    private val depth=FloatArray(nx*ny){Float.POSITIVE_INFINITY}
    private val tone=if(includeTone)ByteArray(nx*ny){255.toByte()}else null
    private var surfaceTone:Byte=0
    private var buildings: BooleanArray? = null
    private var building = false
    internal fun recordBuildings() = apply { buildings = BooleanArray(nx*ny) }
    internal fun buildingAt(x: Double, y: Double): Boolean {
        val col = floor(x*nx/projection.width).toInt()
        val row = floor(y*ny/projection.height).toInt()
        return col in 0 until nx && row in 0 until ny && buildings?.get(row*nx+col) == true
    }
    private var steepFaces:BooleanArray?=null
    private var steepTriangle=false
    /** Fraction of my projected silhouette occluded by a different owner in the same view. */
    internal fun coveredFraction(other: WorldMeshDepth): Double? {
        require(projection === other.projection && nx == other.nx && ny == other.ny)
        var samples = 0
        var hidden = 0
        for (index in depth.indices) {
            val surface = depth[index]
            if (!surface.isFinite()) continue
            samples++
            if (other.depth[index] < surface - .05f) hidden++
        }
        return if (samples == 0) null else hidden.toDouble() / samples
    }
    fun recordSteepFaces():WorldMeshDepth = apply { steepFaces=BooleanArray(nx*ny) }
    fun steepAt(x:Double,y:Double):Boolean {
        val ix=floor(x*nx/projection.width).toInt()
        val iy=floor(y*ny/projection.height).toInt()
        return ix in 0 until nx && iy in 0 until ny && steepFaces?.get(iy*nx+ix)==true
    }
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
    fun backdrop(x:Double,y:Double,halfWidth:Double,halfHeight:Double,majority:Boolean=false):Pair<Boolean,Double>{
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
        // On a white inscription a few bright samples enable a stronger rim. Inverting
        // the entire counter to dark ink, however, requires a majority of its 7 × 3 samples.
        return (bright >= if (majority) 11 else 3) to (textureEdges+depthEdges)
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
            if(z<depth[index]){depth[index]=z.toFloat();tone?.set(index,surfaceTone);steepFaces?.set(index,steepTriangle);buildings?.set(index,building)}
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
    private class MaterialTable(source:NativePacketSource) {
        private val descriptors=checkNotNull(source.world).materials.map(::JSONObject)
        val opaque=descriptors.map{m->m.getBoolean("depthWrite") && !m.getBoolean("transparent") && m.getInt("billboard")==0}
        private var colors:List<DoubleArray>?=null
        @Synchronized fun albedos(source:NativePacketSource):List<DoubleArray>{
            colors?.let{return it}
            return descriptors.map{material->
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
            }.also{colors=it}
        }
    }
    companion object {
        // Descriptors and texture averages belong to an immutable packet source. Weak keys
        // release the tables when a world, quality or resource pack leaves the session.
        private val tables=java.util.WeakHashMap<NativePacketSource,MaterialTable>()
        private fun table(source:NativePacketSource)=synchronized(tables){tables.getOrPut(source){MaterialTable(source)}}
    }
    private val origin=projection.frame.eye
    private val basisRight=projection.right
    private val basisUp=projection.up
    private val basisForward=projection.forward
    private val halfX=slope*projection.width/projection.height
    private val normalX=sqrt(1+halfX*halfX)
    private val normalY=sqrt(1+slope*slope)
    private fun outside(x:Double,y:Double,z:Double,dx:Double,dy:Double,dz:Double):Boolean{
        val vx=x-origin.x;val vy=y-origin.y;val vz=z-origin.z
        val reach=sqrt(dx*dx+dy*dy+dz*dz)
        val depth=vx*basisForward.x+vy*basisForward.y+vz*basisForward.z
        if(depth+reach<minZ || depth-reach>maxDepth)return true
        val span=if(projection.orthographic)projection.frame.distance else depth
        val lateral=vx*basisRight.x+vy*basisRight.y+vz*basisRight.z
        val vertical=vx*basisUp.x+vy*basisUp.y+vz*basisUp.z
        return abs(lateral)>span*halfX+reach*normalX || abs(vertical)>span*slope+reach*normalY
    }
    fun add(source:NativePacketSource,opaqueOnly:Boolean=true){
        val buffers=source.world?:return
        building = source.owner.startsWith("building:") || source.owner.startsWith("reward:")
        val table=table(source)
        val materials=table.opaque
        val albedos=if(tone==null)emptyList() else table.albedos(source)
        val origin=projection.frame.eye;val right=projection.right;val up=projection.up;val forward=projection.forward
        val matrix=FloatArray(16)
        for(packet in buffers.packets){
            if(Thread.currentThread().isInterrupted)throw CancellationException()
            if(opaqueOnly && !materials[packet.material] || packet.layer!="static")continue
            val box=packet.bounds
            if(outside((box.min.x.toDouble()+box.max.x)*.5,(box.min.y.toDouble()+box.max.y)*.5,(box.min.z.toDouble()+box.max.z)*.5,
                       (box.max.x.toDouble()-box.min.x)*.5,(box.max.y.toDouble()-box.min.y)*.5,(box.max.z.toDouble()-box.min.z)*.5))continue
            val geometry=buffers.geometries[packet.geometry]
            val bounds=geometry.bounds
            val cx=(bounds.min.x.toDouble()+bounds.max.x)*.5;val cy=(bounds.min.y.toDouble()+bounds.max.y)*.5;val cz=(bounds.min.z.toDouble()+bounds.max.z)*.5
            val dx=(bounds.max.x.toDouble()-bounds.min.x)*.5;val dy=(bounds.max.y.toDouble()-bounds.min.y)*.5;val dz=(bounds.max.z.toDouble()-bounds.min.z)*.5
            val vertices=buffers.section(geometry.vertex);val indices=buffers.section(geometry.index).asIntBuffer()
            val transforms=buffers.section(packet.instances).asFloatBuffer()
            val coordinates=DoubleArray(geometry.vertexCount*5)
            for(instance in 0 until packet.count){
                if(instance%32==0 && Thread.currentThread().isInterrupted)throw CancellationException()
                transforms.position(instance*20);transforms.get(matrix)
                if(packet.count>1 && outside(matrix[0]*cx+matrix[4]*cy+matrix[8]*cz+matrix[12],matrix[1]*cx+matrix[5]*cy+matrix[9]*cz+matrix[13],
                    matrix[2]*cx+matrix[6]*cy+matrix[10]*cz+matrix[14],abs(matrix[0])*dx+abs(matrix[4])*dy+abs(matrix[8])*dz,
                    abs(matrix[1])*dx+abs(matrix[5])*dy+abs(matrix[9])*dz,abs(matrix[2])*dx+abs(matrix[6])*dy+abs(matrix[10])*dz))continue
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
                    val near=min(az,min(bz,cz));val far=max(az,max(bz,cz))
                    if(far<minZ || near>maxDepth)continue
                    if(near>=minZ && (
                        maxOf(coordinates[a+3],coordinates[b+3],coordinates[c+3])<0.0 ||
                        minOf(coordinates[a+3],coordinates[b+3],coordinates[c+3])>=nx ||
                        maxOf(coordinates[a+4],coordinates[b+4],coordinates[c+4])<0.0 ||
                        minOf(coordinates[a+4],coordinates[b+4],coordinates[c+4])>=ny))continue
                    if(steepFaces!=null){
                        val abx=coordinates[b]-coordinates[a];val aby=coordinates[b+1]-coordinates[a+1];val abz=bz-az
                        val acx=coordinates[c]-coordinates[a];val acy=coordinates[c+1]-coordinates[a+1];val acz=cz-az
                        val sx=aby*acz-abz*acy;val sy=abz*acx-abx*acz;val sz=abx*acy-aby*acx
                        val vertical=sx*right.y+sy*up.y+sz*forward.y
                        steepTriangle=vertical*vertical<.23*(sx*sx+sy*sy+sz*sz)
                    }
                    if(near>=minZ)raster(coordinates[a+3],coordinates[a+4],az,coordinates[b+3],coordinates[b+4],bz,coordinates[c+3],coordinates[c+4],cz)
                    else {
                        fun point(n:Int)=BlockPoint(coordinates[n],coordinates[n+1],coordinates[n+2])
                        clipAndDraw(point(a),point(b),point(c))
                    }
                }
            }
        }
    }
}
