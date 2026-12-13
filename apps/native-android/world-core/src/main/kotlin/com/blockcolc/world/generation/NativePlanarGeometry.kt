package com.blockcolc.world.generation

import java.nio.DoubleBuffer
import java.nio.IntBuffer
import java.nio.FloatBuffer
import com.blockcolc.world.NativePacketBuffers
import java.util.Collections
import java.util.concurrent.CancellationException
import kotlin.math.sqrt

/** Adopts the generated quad mesh, not a baked scene. UVs retain the original
 * world scale. Compact horizontal planes use their exact +Y normal; other
 * faces keep source Float32 accumulation. Remove unused vertices per group. */
object NativePlanarGeometry {
    /** These buffers are written only by this compiler. Android may map large
     * payloads outside ART, including temporary normal/remap workspaces. Fresh
     * read-only views retain ownership without exposing a mutable cursor. */
    private class Geometry(private val p:FloatBuffer,private val n:FloatBuffer,private val uv:FloatBuffer,private val ix:IntBuffer,
        override val bounds:BlockBox):BlockGeometry {
        override val vertexCount=p.limit()/3
        override val byteSize=(p.limit()+n.limit()+uv.limit()+ix.limit())*4L
        override fun positions()=p.asReadOnlyBuffer()
        override fun normals()=n.asReadOnlyBuffer()
        override fun textureCoordinates()=uv.asReadOnlyBuffer()
        override fun indices()=ix.asReadOnlyBuffer()
    }
    data class TerrainChunk(val material:TerrainMaterial,val side:Boolean,val geometry:BlockGeometry)

    fun groups(input:DoubleBuffer,groups:List<IntBuffer>,unitsPerTile:Double=4.0,cancelled:()->Boolean={false}) =
        prepare(input,groups,unitsPerTile,cancelled,0)

    private fun prepare(input:DoubleBuffer,groups:List<IntBuffer>,unitsPerTile:Double,cancelled:()->Boolean,topCount:Int,
        junctions:TerrainTopJunctions?=null,chunkThreshold:Int=0,
        chunkFilter:((Int)->Boolean)?=null):List<BlockGeometry?> =
        prepareSplit(input,groups,unitsPerTile,cancelled,topCount,junctions,chunkThreshold,chunkFilter).map{it.second}

    private fun prepareSplit(input:DoubleBuffer,groups:List<IntBuffer>,unitsPerTile:Double,cancelled:()->Boolean,topCount:Int,
        junctions:TerrainTopJunctions?=null,chunkThreshold:Int=0,
        chunkFilter:((Int)->Boolean)?=null):List<Pair<Int,BlockGeometry?>> {
        fun checkpoint(){if(cancelled()||Thread.currentThread().isInterrupted)throw CancellationException("Planar geometry superseded")}
        checkpoint();require(input.remaining()%12==0&&input.remaining()<=12_000_000&&unitsPerTile.isFinite()&&unitsPerTile>0)
        val source=input.duplicate();val base=source.position();val count=source.remaining()/3
        fun original(index:Int)=source.get(base+index)
        // Borrow the immutable source doubles for UVs; keep only the narrowed
        // positions needed for source-identical normal accumulation.
        // The V4 island stream writes every horizontal cell before its
        // cliffs. Compaction discards most of these vertices. Only walls
        // require the Float32 normal workspace; narrow other points on use.
        val first=junctions?.firstSide?:0
        val skip=first*3
        val positions=NativePacketBuffers.floats(source.remaining()-skip)
        for(i in 0 until positions.limit()){
            if(i%3072==0)checkpoint()
            positions.put(i,original(skip+i).also{v->require(v.isFinite())}.toFloat().also{v->require(v.isFinite())})
        }
        val normal=NativePacketBuffers.floats(positions.limit())
        // A compact stepped mesh knows each plane already. Don't compute a
        // UV for every original cell corner that compaction will discard.
        val uv=if(topCount==0)NativePacketBuffers.floats(count*2) else null
        for(i in 0 until normal.limit())normal.put(i,0f)
        var q=0
        while(uv!=null&&q<count){if(q%1024==0)checkpoint()
            var flat=0;var smallest=Double.POSITIVE_INFINITY
            for(axis in 0..2){var low=Double.POSITIVE_INFINITY;var high=Double.NEGATIVE_INFINITY
                repeat(4){v->val value=original((q+v)*3+axis);low=minOf(low,value);high=maxOf(high,value)}
                if(high-low<smallest){smallest=high-low;flat=axis}}
            repeat(4){v->val at=(q+v)*3;uv.put((q+v)*2,(original(at+if(flat==0)2 else 0)/unitsPerTile).toFloat())
                uv.put((q+v)*2+1,(original(at+if(flat==1)2 else 1)/unitsPerTile).toFloat())};q+=4
        }
        // A stitched top may refer to a cliff vertex at the very same position.
        // Never share vertical normals or UVs across that hard edge.
        fun horizontal(i:Int)=i<topCount
        for((index,raw) in groups.withIndex()){
            if(horizontal(index))continue
            val indices=raw.duplicate();require(indices.remaining()%3==0)
            while(indices.hasRemaining()){if(indices.position()%3072==0)checkpoint();val a=indices.get();val b=indices.get();val c=indices.get()
                require(a in 0 until count&&b in 0 until count&&c in 0 until count)
                val ai=(a-first)*3;val bi=(b-first)*3;val ci=(c-first)*3
                val bx=positions[bi];val by=positions[bi+1];val bz=positions[bi+2]
                val cbx=positions[ci].toDouble()-bx;val cby=positions[ci+1].toDouble()-by;val cbz=positions[ci+2].toDouble()-bz
                val abx=positions[ai].toDouble()-bx;val aby=positions[ai+1].toDouble()-by;val abz=positions[ai+2].toDouble()-bz
                val nx=cby*abz-cbz*aby;val ny=cbz*abx-cbx*abz;val nz=cbx*aby-cby*abx
                for(slot in 0..2){val at=when(slot){0->ai;1->bi;else->ci}
                    normal.put(at,(normal[at]+nx).toFloat());normal.put(at+1,(normal[at+1]+ny).toFloat());normal.put(at+2,(normal[at+2]+nz).toFloat())}
            }
        }
        for(vertex in 0 until count-first){
            if(vertex%1024==0)checkpoint()
            val at=vertex*3;val nx=normal[at].toDouble();val ny=normal[at+1].toDouble();val nz=normal[at+2].toDouble()
            val length=sqrt(nx*nx+ny*ny+nz*nz)
            if(length>0){normal.put(at,(nx/length).toFloat());normal.put(at+1,(ny/length).toFloat());normal.put(at+2,(nz/length).toFloat())}
        }
        // Stable first-reference order, with eight bytes per source vertex
        // rather than a HashMap node, two boxed Ints and a boxed order list.
        val faces=if(junctions==null)groups else groups.mapIndexed{i,ids->
            if(horizontal(i))ids else junctions.stitchWalls(ids)
        }
        val splitFaces=ArrayList<Triple<Int,Boolean,IntBuffer>>(faces.size)
        for((index,raw)in faces.withIndex()){
            val top=horizontal(index)
            if(chunkThreshold>0&&chunkFilter?.invoke(index)==true&&raw.remaining()>chunkThreshold*3){
                // Lean 2x2 quadrant split only for very large terrain materials
                // (>12k tris): enables frustum culling on massive valleys/coasts
                // without inflating wide-angle draw calls on medium islands.
                val counts=IntArray(4)
                val scan=raw.duplicate()
                fun coordX(v:Int)=original((junctions?.point(v)?:v)*3)
                fun coordZ(v:Int)=original((junctions?.point(v)?:v)*3+2)
                fun bucket(a:Int,b:Int,c:Int):Int {
                    val cx=coordX(a)+coordX(b)+coordX(c)
                    val cz=coordZ(a)+coordZ(b)+coordZ(c)
                    return (if(cz>=0.0)2 else 0)+(if(cx>=0.0)1 else 0)
                }
                var tri=0
                while(scan.hasRemaining()){
                    if(++tri%2048==0)checkpoint()
                    counts[bucket(scan.get(),scan.get(),scan.get())]+=3
                }
                val nonEmpty=counts.count{it>0}
                if(nonEmpty<=1){
                    splitFaces.add(Triple(index,top,raw))
                }else{
                    val buckets=Array(4){b->if(counts[b]>0)NativePacketBuffers.ints(counts[b])else null}
                    val fill=raw.duplicate()
                    tri=0
                    while(fill.hasRemaining()){
                        if(++tri%2048==0)checkpoint()
                        val a=fill.get();val b=fill.get();val c=fill.get()
                        checkNotNull(buckets[bucket(a,b,c)]).put(a).put(b).put(c)
                    }
                    for(buf in buckets)if(buf!=null){buf.flip();splitFaces.add(Triple(index,top,buf))}
                }
            }else{
                splitFaces.add(Triple(index,top,raw))
            }
        }
        val capacity=junctions?.vertexCount?:count
        val remap=NativePacketBuffers.ints(capacity);val order=NativePacketBuffers.ints(capacity)
        for(i in 0 until capacity)remap.put(i,0)
        return Collections.unmodifiableList(splitFaces.map{(groupIndex,top,raw)->
            checkpoint()
            val built=if(!raw.hasRemaining())null else {
                val indices=raw.duplicate();var used=0;val target=NativePacketBuffers.ints(indices.remaining())
                for(i in 0 until target.limit()){if(i%3072==0)checkpoint();val v=indices.get()
                    val old=if(top||junctions==null||remap[v]!=0)v else junctions.shareWall(v,normal)
                    var mapped=remap[old]
                    if(mapped==0){order.put(used,old);mapped=++used;remap.put(old,mapped)};target.put(i,mapped-1)}
                val p=NativePacketBuffers.floats(used*3);val n=NativePacketBuffers.floats(used*3);val tex=NativePacketBuffers.floats(used*2)
                val low=DoubleArray(3){Double.POSITIVE_INFINITY};val high=DoubleArray(3){Double.NEGATIVE_INFINITY}
                // Read the source index once per vertex. Validate and compute
                // bounds while transferring, rather than rereading the new buffers.
                for(i in 0 until used){
                    if(i%1024==0)checkpoint()
                    val old=order[i];val to=i*3
                    val from=(junctions?.point(old)?:old)*3
                    val face=(junctions?.face(old)?:old)*3
                    for(axis in 0..2){
                        val value=if(from<skip)original(from+axis).toFloat() else positions[from+axis-skip]
                        val direction=if(top){if(axis==1)1f else 0f}else normal[face+axis-skip]
                        require(value.isFinite()&&direction.isFinite())
                        p.put(to+axis,value);n.put(to+axis,direction)
                        low[axis]=minOf(low[axis],value.toDouble());high[axis]=maxOf(high[axis],value.toDouble())
                    }
                    val u:Float
                    val v:Float
                    if(uv!=null) {
                        u=uv[old*2];v=uv[old*2+1]
                    } else {
                        // The four source corners of each vertical face are
                        // consecutive. A constant-X cliff projects onto Z/Y.
                        val quad=face/12*12
                        val alongZ=!top&&original(quad)==original(quad+6)
                        u=(original(from+if(alongZ)2 else 0)/unitsPerTile).toFloat()
                        v=(original(from+if(top)2 else 1)/unitsPerTile).toFloat()
                    }
                    require(u.isFinite()&&v.isFinite())
                    tex.put(i*2,u);tex.put(i*2+1,v);remap.put(old,0)
                }
                Geometry(p,n,tex,target,BlockBox(BlockPoint(low[0],low[1],low[2]),BlockPoint(high[0],high[1],high[2])))
            }
            groupIndex to built
        }).also{checkpoint()}
    }
    fun terrain(input:TerrainMesh,cancelled:()->Boolean={false},compactOpaqueTops:Boolean=false,
        compactFlatOcean:Boolean=false):List<BlockGeometry?> {
        val points=input.positions()
        val tops=TerrainMaterial.entries.map(input::topIndices)
        val sides=listOf(input.sideIndices(TerrainMaterial.DIRT),input.sideIndices(TerrainMaterial.STONE))
        if(!compactOpaqueTops||(tops+sides).any{it.remaining()%6!=0})return groups(points,tops+sides,cancelled=cancelled)
        // Only the built-in ocean is one non-overlapping plane. Keep rivers,
        // lakes and resource-pack water in their original transparent order.
        val ocean=compactFlatOcean&&input.oceanMain!=null
        val compact=tops.mapIndexed{i,indices->
            when {
                // Bound merged spans so T-junction stitching never creates
                // long needle-triangle fans along stepped terrain borders.
                i!=TerrainMaterial.WATER.ordinal -> mergeFlatTops(points,indices,cancelled,16.0)
                ocean -> mergeFlatTops(points,indices,cancelled,128.0)
                else -> indices
            }
        }
        val junctions=TerrainTopJunctions(points,tops,compact,sides,cancelled)
        val stitched=junctions.indexedTops.map(junctions::stitch)
        return prepare(points,stitched+sides,4.0,cancelled,stitched.size,junctions)
    }

    /** Same exact stitched topology as terrain(), partitioned after stitching
     * into 2x2 quadrants only for large terrain materials (>chunkThreshold tris)
     * so massive valleys/coasts gain frustum culling without inflating wide-angle
     * draw calls on medium islands or altering transparent river/lake order. */
    fun terrainChunks(input:TerrainMesh,cancelled:()->Boolean={false},compactOpaqueTops:Boolean=false,
        compactFlatOcean:Boolean=false,chunkThreshold:Int=12000):List<TerrainChunk> {
        val points=input.positions()
        val tops=TerrainMaterial.entries.map(input::topIndices)
        val sides=listOf(input.sideIndices(TerrainMaterial.DIRT),input.sideIndices(TerrainMaterial.STONE))
        val topCount=TerrainMaterial.entries.size
        fun toChunk(groupIndex:Int,geometry:BlockGeometry):TerrainChunk {
            val side=groupIndex>=topCount
            val material=if(side)if(groupIndex==topCount)TerrainMaterial.DIRT else TerrainMaterial.STONE else TerrainMaterial.entries[groupIndex]
            return TerrainChunk(material,side,geometry)
        }
        if(!compactOpaqueTops||(tops+sides).any{it.remaining()%6!=0}){
            return prepareSplit(points,tops+sides,4.0,cancelled,0).mapNotNull{(i,g)->g?.let{toChunk(i,it)}}
        }
        val ocean=compactFlatOcean&&input.oceanMain!=null
        val compact=tops.mapIndexed{i,indices->
            when {
                i!=TerrainMaterial.WATER.ordinal -> mergeFlatTops(points,indices,cancelled,16.0)
                ocean -> mergeFlatTops(points,indices,cancelled,128.0)
                else -> indices
            }
        }
        val junctions=TerrainTopJunctions(points,tops,compact,sides,cancelled)
        val stitched=junctions.indexedTops.map(junctions::stitch)
        val waterIndex=TerrainMaterial.WATER.ordinal
        return prepareSplit(points,stitched+sides,4.0,cancelled,stitched.size,junctions,chunkThreshold) { i ->
            i!=waterIndex||ocean
        }.mapNotNull{(i,g)->g?.let{toChunk(i,it)}}
    }

    // Merge only exact shared edges of flat quads in a single material.
    // Keep their exterior vertices for the existing world-space UV mapping.
    private class FlatTop(val y:Double,val minX:Double,var maxX:Double,val minZ:Double,var maxZ:Double,
        val a:Int,var b:Int,var c:Int,var d:Int)

    private fun mergeFlatTops(points:DoubleBuffer,indices:IntBuffer,cancelled:()->Boolean,
        maxSpan:Double=Double.POSITIVE_INFINITY):IntBuffer {
        val count=indices.remaining()/6
        if(count<2||indices.remaining()%6!=0)return indices
        fun checkpoint(){if(cancelled()||Thread.currentThread().isInterrupted)throw CancellationException("Planar geometry superseded")}
        // LOD squares emit one column at a time. Coalesce adjacent
        // runs before allocating and sorting the rectangles. An occupied
        // row bucket is just a hint: both endpoints must match exactly.
        // Collisions or a later island patch fall through to the full sweep.
        val rows=arrayOfNulls<FlatTop>(minOf(4096,Integer.highestOneBit(count)))
        val patches=ArrayList<FlatTop>(minOf(8192,count))
        val read=indices.duplicate()
        for(i in 0 until count){
            if(i%1024==0)checkpoint()
            val a=read.get();val b=read.get();val c=read.get()
            val otherA=read.get();val otherC=read.get();val d=read.get()
            if(a<0||a>points.remaining()/3-4||a%4!=0||b!=a+1||c!=a+2||d!=a+3||otherA!=a||otherC!=c)return indices
            val at=points.position()+a*3
            val x0=points[at];val y=points[at+1];val z0=points[at+2]
            val x1=points[at+6];val z1=points[at+8]
            if(x0>=x1||z0>=z1||points[at+3]!=x0||points[at+9]!=x1||points[at+5]!=z1||points[at+11]!=z0||
                points[at+4]!=y||points[at+7]!=y||points[at+10]!=y)return indices
            val row=z0.toInt() and (rows.size-1)
            val prior=rows[row]
            if(prior!=null&&prior.y==y&&prior.minZ==z0&&prior.maxZ==z1&&prior.maxX==x0&&x1-prior.minX<=maxSpan){
                prior.maxX=x1;prior.c=c;prior.d=d
            }else{
                val patch=FlatTop(y,x0,x1,z0,z1,a,b,c,d)
                rows[row]=patch
                patches.add(patch)
            }
        }
        fun sweep(alongX:Boolean) {
            checkpoint()
            patches.sortWith{a,b->
                val height=a.y.compareTo(b.y)
                if(height!=0)height else if(alongX){
                    var order=a.minZ.compareTo(b.minZ)
                    if(order==0)order=a.maxZ.compareTo(b.maxZ)
                    if(order==0)order=a.minX.compareTo(b.minX)
                    order
                }else{
                    var order=a.minX.compareTo(b.minX)
                    if(order==0)order=a.maxX.compareTo(b.maxX)
                    if(order==0)order=a.minZ.compareTo(b.minZ)
                    order
                }
            }
            var used=0
            for(i in patches.indices){
                if(i%1024==0)checkpoint()
                val next=patches[i]
                val last=if(used==0)null else patches[used-1]
                if(last!=null&&last.y==next.y){
                    if(alongX&&last.minZ==next.minZ&&last.maxZ==next.maxZ&&last.maxX==next.minX&&next.maxX-last.minX<=maxSpan){
                        last.maxX=next.maxX;last.c=next.c;last.d=next.d
                        continue
                    }
                    if(!alongX&&last.minX==next.minX&&last.maxX==next.maxX&&last.maxZ==next.minZ&&next.maxZ-last.minZ<=maxSpan){
                        last.maxZ=next.maxZ;last.b=next.b;last.c=next.c
                        continue
                    }
                }
                patches[used++]=next
            }
            patches.subList(used,patches.size).clear()
        }
        sweep(true)
        sweep(false)
        if(patches.size==count)return indices
        val compact=NativePacketBuffers.ints(patches.size*6)
        for((i,patch)in patches.withIndex()){
            if(i%1024==0)checkpoint()
            compact.put(patch.a).put(patch.b).put(patch.c).put(patch.a).put(patch.c).put(patch.d)
        }
        compact.flip()
        return compact
    }
    fun roads(input:RoadGeometry,cancelled:()->Boolean={false}):BlockGeometry?=groups(input.positions(),listOf(input.indices()),cancelled=cancelled).single()
}
