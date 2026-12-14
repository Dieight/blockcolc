package com.blockcolc.preview.world

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import com.blockcolc.presentation.WorldAssetKind
import com.blockcolc.presentation.WorldBlueprintReference
import com.blockcolc.world.generation.OriginalMaterialStyles
import kotlin.math.*

/** Film frames and cards have no access to a live Filament surface. They share
 * the owner's plot, build order and palette and never seek the live renderer. */
internal enum class AlbumSky { CLEAR, SUNSET, NIGHT, RAIN, SNOW }

internal data class AlbumView(
    val day:Long, val previous:Long=day, val phase:Float=1f, val angle:Int=0,
    val sky:AlbumSky=AlbumSky.CLEAR, val highlightFrom:Long?=null, val selected:Long?=null,
    val zoom:Float=1f, val panX:Float=0f, val panY:Float=0f,
)

internal data class AlbumFrame(val pixels:Bitmap, val targets:IntArray) {
    fun pick(x:Float,y:Float):Int? {
        val w=pixels.width; val h=pixels.height
        if(x !in 0f..1f || y !in 0f..1f) return null
        val px=(x*w).toInt().coerceAtMost(w-1); val py=(y*h).toInt().coerceAtMost(h-1)
        return targets[py*w+px].takeIf { it>=0 }
    }
}

/** One producer (worker) and one UI-owned bitmap. publish() runs on the UI
 * thread between renders, so a tap always sees the pixels' matching hit map.
 * Android can retain a displayed bitmap in a RenderNode: never recycle it here. */
internal class AlbumPreview(val side:Int):AutoCloseable {
    val scratch=SettlementAlbum.Scratch(side,side)
    private val display=AlbumFrame(Bitmap.createBitmap(side,side,Bitmap.Config.ARGB_8888),IntArray(side*side))
    private val canvas=Canvas(display.pixels)

    fun publish():AlbumFrame {
        canvas.drawBitmap(scratch.bitmap,0f,0f,null)
        scratch.targets.copyInto(display.targets)
        return display
    }
    override fun close() { scratch.bitmap.recycle() }
}

internal class SettlementAlbum private constructor(
    val board:SettlementBoard, private val models:List<Model>,
) {
    private data class Block(val x:Float,val y:Float,val z:Float,val color:Int,val order:Int)
    private data class Model(val blocks:List<Block>,val unit:Float)
    val book get()=board.book

    /** Hold the last image briefly. Interpolate actual build order within each
     * change. Blank years do not get hundreds of identical frames in the film. */
    fun playback(fraction:Float, base:AlbumView):AlbumView {
        val keys=book.milestones
        if(keys.size<2)return base.copy(day=book.today,previous=book.today,phase=1f)
        val position=(fraction*1.09f).coerceIn(0f,1f)*keys.lastIndex
        val index=ceil(position).toInt().coerceIn(1,keys.lastIndex)
        return base.copy(day=keys[index],previous=keys[index-1],phase=(position-index+1).coerceIn(0f,1f),
            highlightFrom=null,selected=null)
    }

    /** Each worker owns its scratch arrays and bitmap, never the displayed preview. */
    class Scratch(w:Int,h:Int) {
        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val colors=IntArray(w*h)
        val targets=IntArray(w*h)
        val depth=IntArray(w*h)
    }

    fun frame(view:AlbumView,width:Int=640,height:Int=width,caption:String?=null,scratch:Scratch=Scratch(width,height)):AlbumFrame {
        return FramePainter(view,width,height,scratch).paint(caption)
    }

    private val roads=board.roads.toHashSet()

    private inner class FramePainter(val view:AlbumView,val w:Int,val h:Int,scratch:Scratch) {
        val bitmap=scratch.bitmap
        val canvas=Canvas(bitmap)
        val paint=Paint()
        val colors=scratch.colors
        val targets=scratch.targets.apply { fill(-1) }
        val depth=scratch.depth.apply { fill(Int.MIN_VALUE) }
        val night=view.sky==AlbumSky.NIGHT
        val snow=view.sky==AlbumSky.SNOW
        val angle=view.angle.mod(4)
        val cos=intArrayOf(1,0,-1,0)[angle]
        val sin=intArrayOf(0,1,0,-1)[angle]
        fun u(x:Float,z:Float)=(x-z)*cos+(x+z)*sin
        fun v(x:Float,z:Float)=(x+z)*cos-(x-z)*sin

        // Everything in the scene, including the waterline, shares this camera.
        // Only the printed caption and precipitation use screen coordinates.
        private val seaLine=.219f
        private val terraceY=.575f
        private val terraceWidth=.461f
        private val terraceDepth=.275f
        private fun screenX(x:Float)=w*(.5f+view.panX+(x-.5f)*view.zoom)
        private fun screenY(y:Float)=h*(.5f+view.panY+(y-.5f)*view.zoom)
        private val landX=screenX(.5f)
        private val landY=screenY(terraceY)
        private val bounds=run {
            var left=-8f;var right=8f;var far=-8f;var near=8f;var roof=-8f
            for(p in board.plots) {
                val x=u(p.x.toFloat(),p.z.toFloat());val z=v(p.x.toFloat(),p.z.toFloat())
                val r=(p.width+p.depth).toFloat()/2f+2
                left=min(left,x-r);right=max(right,x+r)
                far=min(far,(z-r)*.5f)
                roof=min(roof,(z-r)*.5f-(p.asset?.height?:7)*1.15f)
                near=max(near,z*.5f+r*.5f)
            }
            for(road in board.roads){
                val x=u(road.x.toFloat(),road.z.toFloat()); val y=v(road.x.toFloat(),road.z.toFloat())/2
                left=min(left,x-1);right=max(right,x+1);far=min(far,y-1);near=max(near,y+1)
            }
            floatArrayOf(left,right,far,near,min(roof,far))
        }
        // Fit the footprint to the dry ground. Allow tall roofs to rise above
        // its far edge without pushing the near foundations into the sea.
        val scale=minOf(w*terraceWidth*1.60f/(bounds[1]-bounds[0]),
            h*terraceDepth*1.43f/(bounds[3]-bounds[2]),
            h*(terraceY+.19f-.08f)/(bounds[3]-bounds[4]))*view.zoom
        val cx=landX-(bounds[0]+bounds[1])*.5f*scale
        val cy=max(screenY(terraceY-.009f)-(bounds[2]+bounds[3])*.5f*scale,screenY(.08f)-bounds[4]*scale)
        val brightness=when(view.sky){AlbumSky.NIGHT->.65f;AlbumSky.RAIN->.83f;else->1f}
        val ocean=book.environment=="ocean-island" || book.environment=="mosaic-coast"
        fun tint(color:Int,k:Float):Int {
            val r=((color shr 16 and 255)*k).toInt().coerceIn(0,255)
            val g=((color shr 8 and 255)*k).toInt().coerceIn(0,255)
            val b=((color and 255)*k).toInt().coerceIn(0,255)
            return (r shl 16) or (g shl 8) or b or (255 shl 24)
        }
        // A broad, irregular terrace clips neither corner plots nor long rows.
        // Keep a single silhouette and seed throughout the replay and when panning.
        private fun coast(a:Double):Float {
            val rough=.022*cos(a*6)+.013*sin(a*11)-.012*cos(a*17)
            val x=cos(a);val y=sin(a)
            val squareness=(x*x*x*x+y*y*y*y).pow(-.25)
            return (squareness+rough).toFloat()
        }
        fun scenery() {
            val (sky,horizon)=when(view.sky){
                AlbumSky.CLEAR->0xff87c8cf to 0xfff6f0c9
                AlbumSky.SUNSET->0xff93688e to 0xffffcb83
                AlbumSky.NIGHT->0xff111f43 to 0xff4e648c
                AlbumSky.RAIN->0xff516779 to 0xffbbd1ce
                AlbumSky.SNOW->0xff87a4bd to 0xffebf5fa
            }
            val island=book.environment=="classic-island"
            val horizonY=if(island).63f else seaLine
            paint.shader=LinearGradient(0f,screenY(0f),0f,screenY(horizonY),sky.toInt(),horizon.toInt(),Shader.TileMode.CLAMP)
            canvas.drawPaint(paint);paint.shader=null
            val rng=java.util.Random(1673)
            fun rect(x:Float,y:Float,r:Float,d:Float,c:Int) {
                paint.color=c
                canvas.drawRect(screenX(x),screenY(y),screenX(x+r),screenY(y+d),paint)
            }
            if(night) {
                repeat(if(island)172 else 94) {
                    rect(rng.nextFloat(),rng.nextFloat()*horizonY,.0026f,.0026f,0xaaffffff.toInt())
                }
            }
            val sunset=view.sky==AlbumSky.SUNSET
            if(!snow && view.sky!=AlbumSky.RAIN) {
                paint.color=if(night)0xfffff8c9.toInt() else 0xffffefd0.toInt()
                val sunY=when { island->.15f; sunset->.137f; else->.079f }
                canvas.drawCircle(screenX(.78f),screenY(sunY),.041f*w*view.zoom,paint)
                repeat(if(night)2 else 6) { i->
                    val x=(i+rng.nextFloat()*.7f)/6f
                    val y=.033f+rng.nextFloat()*if(island).20f else .069f
                    val length=.051f+.075f*rng.nextFloat()
                    rect(x,y,length,.009f,0x68ffffff)
                    rect(x+length*.33f,y-.011f,length*.39f,.011f,0x68ffffff)
                }
            }
            if(!island) {
                val mountainColors=when {
                    snow -> intArrayOf(0xc3d7e4,0x9dbac8,0x7e9eab)
                    sunset -> intArrayOf(0xc69390,0x946d7e,0x615a70)
                    else -> intArrayOf(0x91b5b2,0x6d9c9e,0x4a787c)
                }
                // The mountains end at the waterline. Leave an unbroken strip
                // of water behind the furthest possible part of the beach.
                val outline=Path()
                for(layer in 0..2) {
                    paint.color=tint(mountainColors[layer],brightness)
                    outline.rewind()
                    outline.moveTo(screenX(0f),screenY(seaLine))
                    for(i in 0 until 144) {
                        val x=i/144f
                        val ridge=.031*sin(19*x+layer*2.0)+.032*sin(11*x+layer*3.0)
                        val y=(.124+.035*layer+ridge*(1-.20*layer)+rng.nextDouble()*.009)
                            .toFloat().coerceIn(.063f,seaLine-.006f)
                        outline.lineTo(screenX(x),screenY(y))
                        outline.lineTo(screenX((i+1)/144f),screenY(y))
                    }
                    outline.lineTo(screenX(1f),screenY(seaLine))
                    outline.close()
                    canvas.drawPath(outline,paint)
                }
                val (distant,near)=when {
                    !ocean -> (if(snow)0xcbdde5 else 0x8cb191) to (if(snow)0x9fbcc7 else 0x3d715c)
                    night -> 0x477a91 to 0x0d3656
                    sunset -> 0xf0aa81 to 0x38778d
                    else -> 0x8bced1 to 0x29798e
                }
                val water=if(sunset && ocean) {
                    intArrayOf(distant,0x8ca5ac,0x538d9f,near)
                } else intArrayOf(distant,near)
                paint.shader=LinearGradient(0f,screenY(seaLine),0f,screenY(1f),
                    water.map { tint(it,brightness) }.toIntArray(),
                    if(water.size==4) floatArrayOf(0f,.075f,.25f,1f) else null,Shader.TileMode.CLAMP)
                paint.color=android.graphics.Color.WHITE
                canvas.drawRect(0f,screenY(seaLine),w.toFloat(),h.toFloat(),paint)
                paint.shader=null
                if(ocean) {
                    repeat(460) {
                        val t=rng.nextFloat()
                        val y=seaLine+.001f+(1f-seaLine)*t*t
                        rect(rng.nextFloat(),y,.004f+(.010f+.026f*t)*rng.nextFloat(),.001f+.002f*t,0x3ffafbe6)
                    }
                    if(sunset || night) repeat(38) {
                        val t=rng.nextFloat()
                        val x=.78f+(rng.nextFloat()-.5f)*(.045f+.090f*t)
                        val length=.005f+.032f*rng.nextFloat()
                        rect(x-length*.5f,seaLine+.002f+t*.105f,length,.0018f,
                            if(night)0x7fbeddea else 0x99ffe8b3.toInt())
                    }
                }
            }
            val path=Path()
            fun land(level:Float,color:Int,radius:Float=1f) {
                path.reset()
                repeat(97) { i->
                    val a=(i%96)*PI/48
                    val r=coast(a)*radius
                    val px=screenX(.5f+terraceWidth*cos(a).toFloat()*r)
                    val py=screenY(terraceY+terraceDepth*sin(a).toFloat()*r+level)
                    if(i==0)path.moveTo(px,py)else path.lineTo(px,py)
                }
                path.close()
                paint.color=tint(color,brightness)
                canvas.drawPath(path,paint)
            }
            if(island) {
                land(.083f,0x62473e,.82f)
                land(.052f,0x89543f,.98f)
                land(.021f,0xb78356)
            } else if(ocean) {
                land(.032f,0x65b9b6,1.023f)
                land(.018f,0xd3ab6d)
                land(.004f,0xffdf9e)
            } else {
                land(.026f,0x635743)
                land(.01f,0x776a4b)
            }
            val top=when {
                snow -> 0xdcebf1
                island -> 0x9ac66c
                ocean -> 0x93bb70
                else -> 0x84ad69
            }
            land(-.002f,if(snow)0xb6cddf else 0x639055,if(ocean).96f else 1f)
            land(-.009f,top,if(ocean).957f else 1f)
            bitmap.getPixels(colors,0,w,0,0,w,h)
        }

        // Position little clusters in the same coordinates/depth buffer as the
        // plots, not as a foreground sticker covering the tap target.
        fun gardens() {
            val rng=java.util.Random(317L+book.environment.hashCode())
            val island=book.environment=="classic-island"
            val edge=if(ocean).87f else .90f
            val unit=(w*.0085f*view.zoom/scale).coerceIn(.5f,5f)
            val shoots=if(ocean)30 else 39
            val shrubs=if(ocean) intArrayOf(0x367651,0x689d49,0x82ae49) else intArrayOf(0x256758,0x528859,0x6f9f58)
            for (i in 0 until shoots) {
                val a=2*PI*(i/3*3+(i%3)*.53+rng.nextFloat()*.4)/shoots
                val r=coast(a)*(edge-rng.nextFloat()*.17f)*view.zoom
                val dx=(landX+w*terraceWidth*cos(a).toFloat()*r-cx)/scale
                val dy=(landY+h*terraceDepth*sin(a).toFloat()*r-cy)*2f/scale
                val along=dx*cos-dy*sin
                val across=dy*cos+dx*sin
                val x=(along+across)*.5f
                val z=(across-along)*.5f
                val tall=rng.nextFloat()<(if(sin(a)>0).21f else .78f)
                val leaf=if(snow)0xdcebf1 else if(island && i%5==0)0xe098ab else shrubs[i%3]
                if(board.plots.any { abs(it.x-x)<it.width*.5+unit*3 && abs(it.z-z)<it.depth*.5+unit*3 })continue
                if(com.blockcolc.world.generation.RoadCell(x.roundToInt(),z.roundToInt()) in roads)continue
                block(x,z,.3f*unit,unit*1.8f,if(snow)0xc3d5e8 else 0x659851,-1)
                if(tall) {
                    block(x,z,1.45f*unit,unit,0x886145,-1)
                    block(x,z,2.45f*unit,unit,0x987052,-1)
                    block(x,z,3.6f*unit,unit*2.1f,tint(leaf,.84f),-1)
                    block(x,z,5.1f*unit,unit*1.55f,leaf,-1)
                    if(!ocean)block(x,z,6.1f*unit,unit*.98f,tint(leaf,1.08f),-1)
                } else {
                    block(x,z,unit*1.4f,unit*1.25f,leaf,-1)
                    if(!snow && i%3==0)block(x,z,unit*1.96f,unit*.42f,if(i%2==0)0xfcdd87 else 0xe78d8c,-1)
                }
            }
        }

        /** Isometric voxel stamp, including top and two independently shaded faces.
         * Integer depth also preserves picking through tall foreground silhouettes. */
        fun block(x:Float,z:Float,y:Float,size:Float,color:Int,target:Int,priority:Int=0) {
            val sx=cx+u(x,z)*scale
            val away=v(x,z)
            val sy=cy+(away*.5f-y*1.15f)*scale
            val r=(size*scale).coerceAtLeast(.57f)
            if(sx+r<0||sx-r>=w||sy+2*r<0||sy-r>h)return
            val key=((away+y)*512).roundToInt()+priority
            val accent=if(night && color==0xffcd56)1.36f else brightness
            val top=tint(color,1.09f*accent);val left=tint(color,.88f*accent);val right=tint(color,.68f*accent)
            val x0=max(0,(sx-r).roundToInt()); val x1=min(w-1,(sx+r).roundToInt())
            for(px in x0..x1) {
                val dy=abs(px-sx)*.5f
                val start=max(0,(sy-r*.5f+dy).roundToInt())
                val middle=(sy+r*.5f-dy).roundToInt()
                val end=min(h-1,(sy+r*1.65f-dy).roundToInt())
                val side=if(px<sx)left else right
                var offset=start*w+px
                for(py in start..end) {
                    if(key>=depth[offset]){
                        depth[offset]=key
                        colors[offset]=if(py<=middle)top else side
                        targets[offset]=target
                    }
                    offset+=w
                }
            }
        }
        fun drawPlot(index:Int,p:BoardPlot) {
            val plot=p.plot
            if(view.day<plot.born || (view.phase==0f&&view.previous<plot.born))return
            val a=plot.progress(view.previous)
            val progress=a+((plot.progress(view.day)-a)*view.phase).roundToInt()
            val hot=view.highlightFrom?.let { plot.progress(it-1) }
            val pad=if(view.selected==plot.index || (hot!=null && plot.born>=(view.highlightFrom ?: Long.MAX_VALUE)))0xffcd56 else if(snow)0xf1f6fb else 0xd3c38e
            val w2=(p.width/2).toInt();val d2=(p.depth/2).toInt()
            for(x in -w2..w2)for(z in -d2..d2){
                val edge=abs(x)==w2||abs(z)==d2
                block(p.x+x.toFloat(),p.z+z.toFloat(),0f,1f,if(edge)pad else if(snow)0xd1e2e9 else 0xa89d77,index)
            }
            val model=models[index]
            for(b in model.blocks){
                if(b.order>progress || progress==0)continue
                val color=when{
                    hot!=null && b.order>hot -> 0xffcd56
                    snow && b.y >= (p.asset?.height?:0)*.72f && b.order%5!=1 -> 0xe6f4fc
                    else -> b.color
                }
                block(p.x+b.x,p.z+b.z,b.y,model.unit,color,index)
            }
        }
        fun paint(caption:String?):AlbumFrame {
            scenery()
            gardens()
            if(board.plots.any { it.plot.born<=view.day }){
                val visibleDay=if(view.phase<=0f)view.previous else view.day
                for(cell in board.roads) {
                    if((board.roadDates[cell]?:book.beginning+1)>visibleDay) continue
                    block(cell.x.toFloat(),cell.z.toFloat(),-.25f,1f,if(snow)0xb1a899 else 0xf1d494,-1)
                }
            }
            board.plots.forEachIndexed(::drawPlot)
            bitmap.setPixels(colors,0,w,0,0,w,h)
            if(snow||view.sky==AlbumSky.RAIN) {
                val rng=java.util.Random(3818)
                paint.color=if(snow)0xceffffff.toInt() else 0x66b8e4ff
                repeat(380){
                    val x=rng.nextFloat()*w; val y=rng.nextFloat()*h;val d=w*(if(snow).004f else .002f)
                    canvas.drawRect(x,y,x+d,y+d*if(snow)1 else 7,paint)
                }
            }
            if(caption!=null) {
                val lightInk=night || ocean || (book.environment!="classic-island" && !snow)
                paint.isAntiAlias=true
                paint.color=if(lightInk)0xfff7fff8.toInt() else 0xff112c2a.toInt()
                paint.textSize=w*.036f;paint.typeface=android.graphics.Typeface.MONOSPACE
                paint.textAlign=Paint.Align.CENTER
                if(lightInk)paint.setShadowLayer(w*.003f,0f,w*.0015f,0x9900273a.toInt())
                canvas.drawText(caption,w*.5f,h*.94f,paint)
                paint.textSize=w*.021f
                canvas.drawText("blockcolc",w*.5f,h*.977f,paint)
            }
            return AlbumFrame(bitmap,targets)
        }
    }

    companion object {
        fun prepare(board:SettlementBoard,cancelled:()->Boolean):SettlementAlbum {
            val sources=NativeBlueprintSources(maximumEstimatedBytes=3L*1024*1024)
            val styles=OriginalMaterialStyles()
            val palette=hashMapOf<Pair<String?,String>,Int>()
            val budget=maxOf(1,180000/maxOf(1,board.plots.size))
            val models=board.plots.map { p->
                if(cancelled())throw java.util.concurrent.CancellationException()
                val embedded=p.asset?.previewCanonical()
                val kind=if(embedded!=null)WorldAssetKind.EMBEDDED else WorldAssetKind.BUILTIN
                val bp=sources.resolve(WorldBlueprintReference(p.plot.blueprintId,kind,embedded),false,cancelled)
                val bounds=bp.bounds
                val width=(bounds.maxX-bounds.minX+1).toInt()
                val height=(bounds.maxY-bounds.minY+1).toInt()
                val depth=(bounds.maxZ-bounds.minZ+1).toInt()
                var step=1
                while(step<256 && bp.voxels.size>budget &&
                    ceil(width/step.toDouble())*ceil(height/step.toDouble())*ceil(depth/step.toDouble())>budget)step++
                val used=if(step>1)HashSet<Int>()else null
                val c=intArrayOf(1,0,-1,0)[p.turns]
                val s=intArrayOf(0,1,0,-1)[p.turns]
                val blocks=ArrayList<Block>(minOf(budget,bp.voxels.size))
                for((i,v) in bp.voxels.withIndex()) {
                    if(i%1024==0 && cancelled())throw java.util.concurrent.CancellationException()
                    val ix=(v.x-bounds.minX).toInt()/step
                    val iy=(v.y-bounds.minY).toInt()/step
                    val iz=(v.z-bounds.minZ).toInt()/step
                    if(used?.add((iy*depth+iz)*width+ix)==false)continue
                    val x=ix*step+(step-width)*.5f
                    val z=iz*step+(step-depth)*.5f
                    val color=if(v.emissiveKind!=null || (v.emissiveLevel ?: 0)>0)0xffcd56
                        else palette.getOrPut(v.sourceBlockId to v.materialId){styles.voxel(v).color}
                    blocks.add(Block(x*c+z*s,1f+iy*step,z*c-x*s,color,v.buildOrder))
                }
                Model(blocks,step.toFloat())
            }
            return SettlementAlbum(board,models)
        }
    }
}
