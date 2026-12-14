package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import java.util.Collections
import kotlin.math.*

/** Display identity only. Selecting a pivot does not select an active task. */
data class NativeOrbitTarget(val id:String,val position:BlockPoint,val width:Double,val depth:Double,val height:Double,val facadeBearing:Double?=null) {
    init {require(id.isNotBlank()&&id.length<=1024);require(listOf(width,depth,height).all{it.isFinite()&&it>0})}
    internal val radius get()=maxOf(8.0,width*.78,depth*.78)
    internal val center get()=BlockPoint(position.x,max(1.5,(position.y+max(5.0,height)/2)*.68),position.z)
    internal val framingRadius get()=sqrt(8*radius*radius+(max(5.0,height)+2).pow(2))/2
}

data class NativeOrbitFrame(val target:BlockPoint,val eye:BlockPoint,val distance:Double,val fitted:Double,val minimum:Double,val maximum:Double,
    val pitch:Double,val azimuth:Double,val fov:Double,val selected:String?)

/** Render-thread camera state. The source renderer's focused and settlement
 * fits are separate; closing a memory surface never calls either reset. */
class NativeWorldNavigation(camera:NativeSceneCamera,targets:List<NativeOrbitTarget>,aspect:Double,
                            private val installedRoofs: (() -> List<NativeOrbitTarget>)? = null) {
    private var camera=camera
    private var targets=owned(targets)
    private var aspect=aspect.also{require(it.isFinite()&&it>0)}
    private var selected:String?=null
    private var target=camera.target
    private var fitted=camera.fittedDistance
    private var minimum=1.0;private var maximum=1.0
    // The visible distance can be clamped by a temporary projection (e.g.
    // immersive glass). Only a camera action changes the intended distance.
    private var intendedDistance=1.0
    private var distance=1.0
    private fun moveToDistance(value:Double){intendedDistance=value;distance=value}
    private var outdoorFov=camera.fov
    private var pitch=camera.defaultPitch
    private var azimuth=camera.defaultAzimuth
    private var interior:NativeInteriorPose?=null
    private var roomManualEye:BlockPoint?=null
    private var roomCrossing:RoomCrossing?=null
    private data class RoomCrossing(val start:NativeOrbitFrame,val window:BlockPoint,val entering:Boolean,
        var previous:Long?=null,var elapsed:Long=0){
        val fraction get()=(elapsed/ROOM_CROSSING_NS.toDouble()).coerceIn(0.0,1.0)
    }
    private var interiorAzimuth=PI/2
    private var interiorPitch=0.0
    private var interiorFov=55.0
    private var cue: ImmersiveCameraCue? = null
    private var district: WorldInterfaceFraming? = null
    private var restoringShot: ImmersiveShot? = null
    private var userBearing:Double?=null
    private var roomBearing:Double?=null
    val outdoorUserBearing:Double? get()=userBearing

    private data class ExhibitOrigin(
        val frame: NativeOrbitFrame, val manual: Boolean, val bearing: Double?, val aspect: Double,
        val site: WorldInterfaceSite, val shot: WorldInterfaceShot
    )
    private var exhibitOrigin: ExhibitOrigin? = null
    fun interfaceFraming(value: WorldInterfaceFraming?) {
        if (district == value) return
        if (touching && value != null) reframeOnTap = true
        heldFlight = null
        val old = district
        restoringShot = null
        val entering=value?.shot==WorldInterfaceShot.GALLERY && old?.shot!=WorldInterfaceShot.GALLERY
        val leaving=old?.shot==WorldInterfaceShot.GALLERY && value?.shot!=WorldInterfaceShot.GALLERY
        // Remember the exact user-selected view, not just the default noon bearing.
        if (entering && old != null && (old.site == WorldInterfaceSite.STATISTICS || old.shot == WorldInterfaceShot.OVERVIEW)) {
            exhibitOrigin = ExhibitOrigin(frame, manualComposition, userBearing, aspect, old.site, old.shot)
        }
        val returnTo = exhibitOrigin?.takeIf { leaving && value?.site == it.site && value.shot == it.shot && abs(aspect-it.aspect)<.0001 }
        if (leaving || value == null) exhibitOrigin = null
        if(old?.shot!=value?.shot || old?.site!=value?.site)coastAt=0L
        // A flight out of a protected close-up starts at the eye the user saw.
        // Keep the nominal pitch for shots that share the same subject and rail.
        if (nearShot && !indoors && value != null &&
            (value.shot !in setOf(WorldInterfaceShot.QUICK, WorldInterfaceShot.ARMED, WorldInterfaceShot.FOCUS) ||
                value.anchor.subject?.id != old?.anchor?.subject?.id)) pitch = settledFrame().pitch
        district = value
        if (value == null){userBearing=null;roomBearing=null;outdoorFov=camera.fov}
        if(value!=null && (old?.site!=value.site || old.shot!=value.shot ||
                value.shot==WorldInterfaceShot.GALLERY && old.anchor.subject?.id!=value.anchor.subject?.id))manualComposition=false
        if (old!=null && value!=null && manualComposition && !touching && old.anchor!=value.anchor && !indoors) {
            target=BlockPoint(target.x+value.pivot.x-old.pivot.x,target.y+value.pivot.y-old.pivot.y,target.z+value.pivot.z-old.pivot.z)
        }
        if(!touching && returnTo!=null){
            // The new cue can arrive just after its surface, or just before it if the
            // camera is still being measured. Neither order should reset a manual pose.
            restoringShot = if (returnTo.shot == WorldInterfaceShot.OVERVIEW) ImmersiveShot.TIMER else ImmersiveShot.PANORAMA
            val home=returnTo.frame
            userBearing=returnTo.bearing;manualComposition=returnTo.manual
            selected=home.selected;fitted=home.fitted;minimum=home.minimum;maximum=home.maximum
            val flight=CameraTransition(target,home.target,distance,home.distance,pitch,home.pitch,azimuth,nearestBearing(azimuth,home.azimuth),
                620_000_000L,arcLift=(distance*.035).coerceIn(.8,3.4),cinematic=true,gallery=true)
            startFlight(flight)
            if(reduceCameraMotion || camera.preview){flight.elapsed=flight.durationNs;applyOpening(flight)}
        }else if (!manualComposition && !touching) cue?.let { composeShot(it, false) }
    }
    private var reduceCameraMotion = false
    private var manualComposition = false
    private var touching = false
    private var dragSpan = 0.0
    private var coastGain = 0.0
    private var coastX=0.0;private var coastY=0.0;private var coastAt=0L
    val coasting get()=coastAt!=0L
    fun coast(dxPerSecond:Double,dyPerSecond:Double,now:Long){
        if(district==null || reduceCameraMotion || touching || !dxPerSecond.isFinite() || !dyPerSecond.isFinite())return
        coastX=dxPerSecond.coerceIn(-390.0,390.0);coastY=dyPerSecond.coerceIn(-230.0,230.0)
        // Inertia starts with the sensitivity at lift-off, not one derived from frame size.
        coastGain = if (nearShot) {
            val fine = fineYaw()
            fine + (SWEEP_GAIN - fine) * ((abs(dragSpan) - FINE_SPAN) / RAMP_SPAN).coerceIn(0.0, 1.0)
        } else orbitGain
        coastAt=if(hypot(coastX,coastY)>20.0)now else 0L
    }
    fun advanceCoast(now:Long):Boolean{
        if (!coasting || now <= coastAt) return false
        val seconds = (now - coastAt) / 1e9
        val tail = if (nearShot) .085 else .14
        // Integrate only up to the exact stop speed, including the last partial frame.
        val stop = 4.0 / hypot(coastX, coastY)
        val decay = max(stop, exp(-seconds / tail))
        val travel = tail * (1.0 - decay)
        rotate(coastX * travel, coastY * travel, coastX * travel * coastGain)
        coastX *= decay
        coastY *= decay
        coastAt = if (decay <= stop) 0L else now
        return true
    }
    private var manualBeforeContact = false
    private data class ClassicPose(val selected: String?, val zoom: Double, val pitch: Double, val bearing: Double,
                                   val roomPitch: Double, val roomBearing: Double, val roomFov: Double)
    private var classicPose: ClassicPose? = null
    private data class CameraTransition(
        val from:BlockPoint,val to:BlockPoint,
        val fromDistance:Double,val toDistance:Double,
        val fromPitch:Double,val toPitch:Double,
        val fromAzimuth:Double,val toAzimuth:Double,
        val durationNs:Long,val arcLift:Double=0.0,val isOpening:Boolean=false,val awaitingPresentation:Boolean=false,
        var previous:Long?=null,var elapsed:Long=0,
        val cinematic:Boolean=false,val room:Boolean=false,val gallery:Boolean=false,
        val fromFov:Double?=null,val toFov:Double?=null,
        var incoming: FlightSpeed? = null,
    )
    private data class FlightSpeed(val aim: BlockPoint, val logRange: Double, val pitch: Double,
                                   val bearing: Double, val fov: Double)
    private data class FlightPose(val aim: BlockPoint, val range: Double, val pitch: Double,
                                  val bearing: Double, val fov: Double?)

    // A rapid return may reverse a gallery flight before it reaches a roof. Start
    // at the displayed pose, including its velocity, rather than at either stop.
    // Retain only five derivatives; repeated interruptions cannot form a chain.
    private fun startFlight(next: CameraTransition) {
        val prior = opening
        if (prior != null && prior.cinematic && next.cinematic && !prior.room && !next.room &&
            !reduceCameraMotion && !camera.preview && district != null) {
            val dt = min(1_000_000L, prior.elapsed)
            if (dt == 0L) next.incoming = prior.incoming else {
                val a = prior.pose(prior.elapsed - dt)
                val b = prior.pose(prior.elapsed)
                val k = 1e9 / dt
                next.incoming = FlightSpeed(
                    BlockPoint((b.aim.x-a.aim.x)*k,(b.aim.y-a.aim.y)*k,(b.aim.z-a.aim.z)*k),
                    ln(b.range/a.range)*k, (b.pitch-a.pitch)*k, (b.bearing-a.bearing)*k,
                    if (a.fov != null && b.fov != null) (b.fov-a.fov)*k else 0.0)
            }
        }
        opening = next
    }

    private fun CameraTransition.pose(at: Long): FlightPose {
        val p = (at / durationNs.toDouble()).coerceIn(0.0,1.0)
        val ease = if (isOpening || cinematic) p*p*(3-2*p) else 1.0-(1.0-p).pow(3)
        // Easing the arc as well as the target removes the vertical kick at both ends.
        val lift = if (arcLift > 0.0 && p < 1.0) sin(PI * if (cinematic) ease else p) * arcLift else 0.0
        val dx = to.x-from.x
        val dz = to.z-from.z
        val bend = if (gallery) lift*.55/max(.001,hypot(dx,dz)) else 0.0
        val speed = incoming
        val t = at / 1e9
        // Hermite tangent, derivative 1 at handoff, 0 after 160ms. A physical
        // touch still cancels the shot immediately via gesture(true).
        val tail = t * (1.0 - t / .16).coerceAtLeast(0.0).pow(2)
        val aim = if (p>=1.0) to else BlockPoint(
            from.x+dx*ease-dz*bend+(speed?.aim?.x ?: 0.0)*tail,
            from.y+(to.y-from.y)*ease+lift+(speed?.aim?.y ?: 0.0)*tail,
            from.z+dz*ease+dx*bend+(speed?.aim?.z ?: 0.0)*tail)
        val range = when {
            p <= 0.0 -> fromDistance
            p >= 1.0 -> toDistance
            else -> exp(ln(fromDistance)+(ln(toDistance)-ln(fromDistance))*ease+(speed?.logRange ?: 0.0)*tail)
        }
        return FlightPose(aim,range,
            fromPitch+(toPitch-fromPitch)*ease+(speed?.pitch ?: 0.0)*tail,
            fromAzimuth+(toAzimuth-fromAzimuth)*ease+(speed?.bearing ?: 0.0)*tail,
            if (fromFov != null && toFov != null) fromFov+(toFov-fromFov)*ease+(speed?.fov ?: 0.0)*tail else null)
    }
    private var opening:CameraTransition?=null
    // Touch down freezes a flight immediately. Only a real orbit takes it over.
    private var heldFlight: CameraTransition? = null
    private var reframeOnTap = false
    val holdingFlight: Boolean get() = heldFlight != null
    val openingActive:Boolean get()=opening?.isOpening==true
    val openingPrepared:Boolean get()=opening?.awaitingPresentation==true
    val transitionActive:Boolean get()=(opening!=null && !openingPrepared) || roomCrossing!=null
    val crossingRoom:Boolean get()=roomCrossing!=null
    val transitionFraction:Double get()=min(roomCrossing?.fraction?:1.0,(opening ?: heldFlight)?.let{it.elapsed.toDouble()/it.durationNs}?:1.0)
    val indoors:Boolean get()=interior!=null
    val orthographic:Boolean get()=camera.paper&&!indoors&&district==null
    val orthographicEyeOffset:Double get()=if(orthographic)paperEyeOffset(target,distance)else 0.0
    // Indoor look direction is a unit vector, not the distance to the town.
    // Feeding that unit length to atmospheric fog hid every outdoor building.
    val atmosphericDistance:Double get()=interior?.sceneDistance?:distance
    fun interior(pose:NativeInteriorPose?){
        if(pose==interior)return
        heldFlight = null
        val old=interior
        val entering=old==null&&pose!=null
        if(district!=null && cue!=null && !touching && !reduceCameraMotion && !camera.preview && (old==null)!=(pose==null)){
            val room=checkNotNull(pose?:old)
            val window=BlockPoint(room.eye.x,room.eye.y+.45,room.eye.z-4.5-NativeInteriorBlocks.VIEW_Z)
            roomCrossing=RoomCrossing(frame,window,entering)
        }
        roomManualEye=null
        if(entering)roomBearing=null
        interior=pose
        if(entering){interiorAzimuth=PI/2;interiorPitch=pose!!.pitch;interiorFov=pose.fov}
        cue?.let {
            opening = null
            if (!touching) {
                manualComposition = false
                composeShot(it, false)
            }
        }
    }
    init {fit(true,opening=true)}
    val frame:NativeOrbitFrame get(){
        val arrival=settledFrame()
        val crossing=roomCrossing ?: return arrival
        val p=crossing.fraction
        if(p<=0.0)return crossing.start
        val progress=p*p*(3-2*p)
        val a=crossing.start
        val gate=crossing.window
        val first=sqrt(dot(sub(a.eye,gate),sub(a.eye,gate)))
        val last=sqrt(dot(sub(arrival.eye,gate),sub(arrival.eye,gate)))
        val cut=(first/(first+last).coerceAtLeast(1e-6)).coerceIn(.2,.8)
        val heading=if(crossing.entering)1.0 else -1.0
        fun mix(from:BlockPoint,to:BlockPoint,t:Double)=BlockPoint(from.x+(to.x-from.x)*t,from.y+(to.y-from.y)*t,from.z+(to.z-from.z)*t)
        fun bend(from:BlockPoint,leading:BlockPoint,trailing:BlockPoint,to:BlockPoint,t:Double):BlockPoint {
            val middle=mix(leading,trailing,t)
            return mix(mix(mix(from,leading,t),middle,t),mix(middle,mix(trailing,to,t),t),t)
        }
        // Pass through the glass opening along its normal instead of clipping through a side wall.
        val eye=if(progress<=cut) {
            val before=gate.copy(z=gate.z-heading*min(6.0,first/3))
            bend(a.eye,mix(a.eye,gate,1.0/3),before,gate,progress/cut)
        } else {
            val after=gate.copy(z=gate.z+heading*min(6.0,last/3))
            bend(gate,after,mix(gate,arrival.eye,2.0/3),arrival.eye,(progress-cut)/(1-cut))
        }
        val bearing=a.azimuth+(nearestBearing(a.azimuth,arrival.azimuth)-a.azimuth)*progress
        val inclination=a.pitch+(arrival.pitch-a.pitch)*progress
        val range=exp(ln(a.distance)+(ln(arrival.distance)-ln(a.distance))*progress)
        val horizontal=range*cos(inclination)
        val aim=BlockPoint(eye.x-horizontal*cos(bearing),eye.y-range*sin(inclination),eye.z-horizontal*sin(bearing))
        return arrival.copy(eye=eye,target=aim,distance=range,pitch=inclination,azimuth=bearing,fov=a.fov+(arrival.fov-a.fov)*progress)
    }
    private fun settledFrame():NativeOrbitFrame {
        interior?.let{room->val p=interiorPitch;val a=interiorAzimuth;val e=roomManualEye?:district?.anchor?.roomEye?:room.eye
            val look=BlockPoint(e.x-cos(p)*cos(a),e.y-sin(p),e.z-cos(p)*sin(a))
            return NativeOrbitFrame(look,e,1.0,1.0,1.0,1.0,p,a,interiorFov,null)}
        val subject = district?.anchor?.subject
        val visible = if (nearShot && subject != null && installedRoofs != null)
            WorldCloseClearance.pitch(subject, installedRoofs(), target, distance, azimuth, pitch)
        else pitch
        val horizontal=distance*cos(visible)
        return NativeOrbitFrame(target,BlockPoint(target.x+horizontal*cos(azimuth),target.y+distance*sin(visible),target.z+horizontal*sin(azimuth)),
            distance,fitted,minimum,maximum,visible,azimuth,outdoorFov,selected)}
    val targetIds:List<String> get()=Collections.unmodifiableList(targets.map{it.id})
    fun adopt(camera:NativeSceneCamera,targets:List<NativeOrbitTarget>,resetSpatial:Boolean){
        val cueTarget = cue?.buildingId
        val targetChanged = cueTarget != null && this.targets.find { it.id == cueTarget } != targets.find { it.id == cueTarget }
        val orientationChanged=abs(this.camera.defaultPitch-camera.defaultPitch)>1e-6||abs(this.camera.defaultAzimuth-camera.defaultAzimuth)>1e-6
        this.camera=camera;this.targets=owned(targets)
        if(district==null)outdoorFov=camera.fov
        cue?.let {
            if (resetSpatial || targetChanged) {
                if (!touching && (!manualComposition || selected != null && targets.none { it.id == selected })) {
                    manualComposition = false
                    composeShot(it, false)
                }
                return
            }
        }
        if(district==null) pitch=pitch.coerceIn(camera.minPitch,64*PI/180)
        if(selected!=null&&targets.none{it.id==selected}){opening=null;selected=null;if(orientationChanged){pitch=camera.defaultPitch;azimuth=camera.defaultAzimuth};fit(true)}
        else if(resetSpatial){opening=null;pitch=camera.defaultPitch;azimuth=camera.defaultAzimuth;fit(true)}
        else if(orientationChanged&&camera.preview&&district==null){opening=null;pitch=camera.defaultPitch;azimuth=camera.defaultAzimuth;fit(true)}
    }
    fun resize(aspect:Double){
        require(aspect.isFinite()&&aspect>0);if(this.aspect==aspect)return
        this.aspect=aspect
        cue?.let {
            if (!manualComposition && !touching) composeShot(it, false)
            else {
                // Keep the user's pivot and relative zoom when rotating the device.
                val center = target
                val zoom = distance / fitted
                fit(false)
                moveToDistance((fitted * zoom).coerceIn(minimum, maximum))
                target = center
            }
            return
        }
        val running=opening
        if(running!=null&&running.isOpening&&interior==null){
            // Window insets can change while the opening is already visible.
            // Refit both endpoints, retaining the visible animation time.
            prepareOpening(selected,awaitPresentation=running.awaitingPresentation)
            opening?.let{it.previous=running.previous;it.elapsed=running.elapsed;applyOpening(it)}
        }else fit(false)
    }
    fun focus(id:String?):Boolean {
        if(interior!=null)return false
        if(id!=null&&targets.none{it.id==id})return false
        if(id==selected)return true
        opening=null;selected=id;fit(true);return true
    }
    /** Smooth aerial fly-over between buildings in Settlement mode. */
    fun flyTo(id:String?,reduceMotion:Boolean=false):Boolean {
        if(interior!=null)return false
        if(id!=null&&targets.none{it.id==id})return false
        if(id==selected&&opening==null)return true
        val fromTarget=target;val fromDist=distance;val fromPitch=pitch;val fromAzimuth=azimuth
        selected=id;fit(true)
        val toTarget=target;val toDist=distance;val toPitch=pitch;val toAzimuth=azimuth
        val travel=hypot(toTarget.x-fromTarget.x,toTarget.z-fromTarget.z)
        if(reduceMotion||camera.preview||(travel<0.2&&abs(toDist-fromDist)<0.2)){
            opening=null;return true
        }
        val lift=(travel*0.18).coerceIn(1.2,7.5)
        opening=CameraTransition(fromTarget,toTarget,fromDist,toDist,fromPitch,toPitch,fromAzimuth,toAzimuth,720_000_000L,arcLift=lift,isOpening=false)
        target=fromTarget;moveToDistance(fromDist)
        return true
    }
    /** Subtle museum-turntable arrival glide when switching models in Single-Building mode. */
    fun playSingleArrival(reduceMotion:Boolean=false){
        if(reduceMotion||interior!=null)return
        val toTarget=target;val toDist=distance;val toPitch=pitch;val toAzimuth=azimuth
        val fromTarget=BlockPoint(toTarget.x,toTarget.y-0.55,toTarget.z)
        val fromDist=(toDist*1.12).coerceIn(minimum,maximum)
        val fromPitch=(toPitch+0.07).coerceIn(if(district!=null)PI/180 else camera.minPitch,64*PI/180)
        val fromAzimuth=toAzimuth-0.24
        opening=CameraTransition(fromTarget,toTarget,fromDist,toDist,fromPitch,toPitch,fromAzimuth,toAzimuth,460_000_000L,arcLift=0.0,isOpening=false)
        target=fromTarget;moveToDistance(fromDist);pitch=fromPitch;azimuth=fromAzimuth
    }
    /** Prepare behind the world loader; the first visible frame starts the clock. */
    fun prepareOpening(id:String?,reduceMotion:Boolean=false,awaitPresentation:Boolean=false){
        if(camera.preview||interior!=null)return
        selected=null;fit(true);val from=target;val fromDistance=maximum
        selected=id?.takeIf{value->targets.any{it.id==value}};fit(true)
        val destination=target;val toDistance=if(selected==null)(fitted*.45).coerceIn(minimum,maximum)else distance
        if(reduceMotion){opening=null;moveToDistance(toDistance);return}
        opening=CameraTransition(from,destination,fromDistance,toDistance,pitch,pitch,azimuth,azimuth,1_500_000_000L,arcLift=0.0,isOpening=true,awaitingPresentation=awaitPresentation);target=from;moveToDistance(fromDistance)
    }
    fun advanceOpening(timestamp:Long):Boolean {
        require(timestamp>=0)
        val passage=roomCrossing
        if(passage!=null){
            passage.previous?.let{passage.elapsed+=(timestamp-it).coerceIn(0,ROOM_CROSSING_NS)}
            passage.previous=timestamp
            if(passage.fraction>=1.0)roomCrossing=null
        }
        val value=opening?:return passage!=null
        // Surface allocation, shader compilation and a slow first GPU fence
        // can take longer than the entire arrival. Never spend that time twice.
        if(value.awaitingPresentation)return passage!=null
        value.previous?.let{value.elapsed=(value.elapsed+(timestamp-it).coerceIn(0,value.durationNs)).coerceAtMost(value.durationNs)}
        value.previous=timestamp;applyOpening(value)
        return true
    }
    fun lookAtFurniture(point:BlockPoint,stationary:Boolean){
        val eye=roomManualEye?:district?.anchor?.roomEye?:interior?.eye?:return
        if(touching)return
        val x=eye.x-point.x;val y=eye.y-point.y;val z=eye.z-point.z
        val bearing=nearestBearing(interiorAzimuth,atan2(z,x))
        val seatPitch=atan2(y,hypot(x,z)).coerceIn(-65*PI/180,68*PI/180)
        val arc=CameraTransition(target,target,interiorFov,49.0,interiorPitch,seatPitch,interiorAzimuth,bearing,460_000_000L,cinematic=true,room=true)
        manualComposition=true;opening=arc
        if(stationary){arc.elapsed=arc.durationNs;applyOpening(arc)}
    }
    fun pauseOpening(){opening?.previous=null;roomCrossing?.previous=null}
    /** The render owner submits only presentation changes. A world touch
     * takes ownership immediately, even before it crosses touch slop. */
    fun gesture(active: Boolean) {
        if(active)coastAt=0L
        if (active && !touching) {
            manualBeforeContact = manualComposition
            reframeOnTap = false
            dragSpan = 0.0
            heldFlight = opening?.takeIf { district != null && cue != null && it.cinematic && !it.room && roomCrossing == null }
        }
        if (!active) heldFlight = null
        touching = active
        if (active && cue != null) {
            if(roomCrossing!=null){
                val visible=frame
                roomCrossing=null
                if(indoors){
                    roomManualEye=visible.eye;interiorPitch=visible.pitch;interiorAzimuth=visible.azimuth;interiorFov=visible.fov
                }else{
                    target=visible.target;moveToDistance(visible.distance);pitch=visible.pitch;azimuth=visible.azimuth
                }
            }
            opening = null
            // The camera may be halfway from town scale to building scale.
            // The first pinch must continue from that displayed distance.
            minimum = min(minimum, distance)
            maximum = max(maximum, distance)
            manualComposition = true
        }
    }

    fun releaseTap(){
        if (!touching) return
        touching = false
        if (reframeOnTap && district != null) {
            // A different destination may have arrived while waiting for UP.
            manualComposition = false
            cue?.let { composeShot(it, false) }
            return
        }
        manualComposition = manualBeforeContact
        heldFlight?.let {
            it.previous = null
            opening = it
            heldFlight = null
        }
    }
    fun direct(next: ImmersiveCameraCue?, reduceMotion: Boolean) {
        val previous = cue
        val returning = next != null && next.shot == restoringShot && next.celebrationKey == null
        restoringShot = null
        if (next == previous && (next == null || reduceCameraMotion == reduceMotion)) return
        heldFlight = null
        if(reduceMotion || next!=previous)coastAt=0L
        reduceCameraMotion = reduceMotion
        if(reduceMotion || next==null)roomCrossing=null
        if(next==null)roomManualEye=null
        cue = next
        if (returning) {
            if (reduceMotion) opening?.let { it.elapsed = it.durationNs; applyOpening(it) }
            return
        }
        if (next == null) {
            opening = null
            classicPose?.let {
                selected = it.selected?.takeIf { id -> targets.any { target -> target.id == id } }
                fit(true)
                moveToDistance((it.zoom * fitted).coerceIn(minimum, maximum))
                pitch = it.pitch
                azimuth = it.bearing
                interiorPitch = it.roomPitch
                interiorAzimuth = it.roomBearing
                interiorFov = it.roomFov
            }
            classicPose = null
            manualComposition = false
            return
        }
        if (previous == null) {
            classicPose = ClassicPose(selected, distance / fitted, pitch, azimuth, interiorPitch, interiorAzimuth, interiorFov)
        }
        if (touching) {
            reframeOnTap = district != null
            manualComposition = true
            return
        }
        if (manualComposition && previous?.shot == next.shot && previous.buildingId == next.buildingId) return
        manualComposition = false
        composeShot(next, next.celebrationKey != null && next.celebrationKey != previous?.celebrationKey)
    }

    private fun composeShot(next: ImmersiveCameraCue, celebrate: Boolean) {
        val shot = next.shot
        val detail = next.detailOpen
        val duration = when (district?.shot) {
            WorldInterfaceShot.OVERVIEW -> 1_200_000_000L
            WorldInterfaceShot.GALLERY -> 720_000_000L
            WorldInterfaceShot.ARMED -> 350_000_000L
            WorldInterfaceShot.FOCUS -> 620_000_000L
            else -> 580_000_000L
        }.let { if (celebrate) 480_000_000L else if (detail) 360_000_000L else it }
        val room = interior
        val transition = if (room != null) {
            val desk=district?.takeIf{it.anchor.indoors}
            val bearing=desk?.let{roomBearing?:it.anchor.bearing}?: (PI/2 + if(detail).056 else -.035)
            val seatedPitch=room.pitch + if(shot==ImmersiveShot.FOCUS).045 else .018
            val deskPitch=if(desk!=null).105 else seatedPitch
            val deskFov=if(desk!=null) (if(aspect<.8)84.0 else 62.0) else (room.fov-if(detail)2.0 else .5).coerceIn(38.0,72.0)
            CameraTransition(target, target, interiorFov, deskFov,
                interiorPitch, deskPitch, interiorAzimuth, nearestBearing(interiorAzimuth, bearing),
                duration, arcLift = if (celebrate) .022 else 0.0, cinematic = true, room = true)
        } else {
            val fromTarget = target
            val fromDistance = distance
            selected = next.buildingId?.takeIf { shot != ImmersiveShot.TASKS && shot != ImmersiveShot.PANORAMA && targets.any { t -> t.id == it } }
            fit(true)
            val ratio = if (selected == null) shot.townDistance else shot.buildingDistance
            val toPitch = Math.toRadians(shot.pitchDegrees + if (detail) 1.4 else 0.0)
            val bearing = Math.toRadians(shot.bearingDegrees + if (detail) 2.0 else 0.0)
            val district = this.district
            val districtBearing = district?.let{if(it.shot==WorldInterfaceShot.OVERVIEW || it.shot==WorldInterfaceShot.GALLERY)it.anchor.bearing else userBearing?:it.anchor.bearing} ?: bearing
            val districtPitch = district?.let{Math.toRadians(when(it.shot){
                WorldInterfaceShot.OVERVIEW->10.8
                WorldInterfaceShot.GALLERY->it.galleryPitchDegrees
                WorldInterfaceShot.QUICK,WorldInterfaceShot.ARMED,WorldInterfaceShot.FOCUS->1.35
                WorldInterfaceShot.REST,WorldInterfaceShot.REPORT->17.0
                WorldInterfaceShot.STANDARD->14.0
            })} ?: toPitch
            val close = district?.shot in setOf(WorldInterfaceShot.QUICK, WorldInterfaceShot.ARMED, WorldInterfaceShot.FOCUS)
            val subject = district?.anchor?.subject
            // A closer entrance pupil clears intervening terrain without losing either eave.
            // Portrait benefits most from the wider lens; wide screens need only a small change.
            val shotFov=if(close && subject!=null){
                val portrait=((1.65-aspect)/.85).coerceIn(0.0,1.0)
                max(camera.fov,min(58.0,camera.fov*(1.10+.25*portrait)))
            } else camera.fov
            val gallery = district?.shot == WorldInterfaceShot.GALLERY
            val to = if (gallery && subject != null) {
                subject.position.copy(y = subject.position.y + subject.height * .5)
            } else if (close && district != null && subject != null) {
                // Use the part actually constructed as the centre of the shot. The camera keeps
                // its direction while it approaches, including a bearing chosen by touch.
                val pivot = subject.position
                val side = district.anchor.scale * .76
                BlockPoint(pivot.x - sin(districtBearing) * side, pivot.y + subject.height * .515,
                    pivot.z + cos(districtBearing) * side)
            } else district?.pivot ?: target
            val toDistance = if (district == null) (fitted * (ratio + if (detail) .024 else 0.0)).coerceIn(minimum,maximum)
                else if(district.shot==WorldInterfaceShot.OVERVIEW){
                    val halfAngle=atan(tan(camera.fov*PI/360)*min(1.0,aspect))
                    max(district.width/(2*tan(halfAngle)),district.height/(2*tan(camera.fov*PI/360)))*1.18+district.nearDepth
                } else if (gallery && subject != null) {
                    // Fit all eight corners in the live projection. In particular a tower cannot
                    // consume the name's ground or the rail's sky just because its plot is small.
                    val slope = tan(shotFov * PI / 360)
                    val ca = cos(districtBearing); val sa = sin(districtBearing)
                    val cp = cos(districtPitch); val sp = sin(districtPitch)
                    val horizontal = if (aspect >= 1.0) .59 else .84
                    val vertical = if (aspect >= 1.0) .57 else .61
                    var fit = 0.0
                    for (corner in 0 until 8) {
                        val x = subject.width * (if (corner and 1 == 0) -.5 else .5)
                        val z = subject.depth * (if (corner and 2 == 0) -.5 else .5)
                        val y = subject.height * (if (corner and 4 == 0) -.5 else .5)
                        val radial = x * ca + z * sa
                        val depth = if (orthographic) 0.0 else radial * cp + y * sp
                        val span = abs(x * sa - z * ca) / (slope * aspect * horizontal)
                        val rise = abs(y * cp - radial * sp) / (slope * vertical)
                        fit = max(fit, max(span, rise) + depth)
                    }
                    fit.coerceAtLeast(2.0) * district.galleryFit
                }else if(close && subject != null){
                    val slope=tan(shotFov*PI/360)
                    val side=abs(sin(districtBearing))*subject.width+abs(cos(districtBearing))*subject.depth
                    val front=(abs(cos(districtBearing))*subject.width+abs(sin(districtBearing))*subject.depth)*.5
                    val envelope=max(side/(2*aspect*slope),subject.height/(2*slope))
                    val baseline=envelope*(if(aspect<1.0)1.22 else 1.39)+(if(orthographic)0.0 else front*.55)
                    // The focus endpoint must retain both physical eaves, including perspective
                    // and the lateral space left for the clock. All three stops then share a rail.
                    var focusFloor=0.0
                    val ca=cos(districtBearing);val sa=sin(districtBearing)
                    val cp=cos(districtPitch);val sp=sin(districtPitch)
                    for(ix in listOf(-.5,.5))for(iz in listOf(-.5,.5))for(iy in listOf(0.0,1.0)){
                        val x=subject.position.x+ix*subject.width-to.x
                        val z=subject.position.z+iz*subject.depth-to.z
                        val y=subject.position.y+iy*subject.height-to.y
                        val radial=x*ca+z*sa
                        val near=if(orthographic)0.0 else radial*cp+y*sp
                        val horizontal=abs(x*sa-z*ca)/(slope*aspect*.94)
                        val vertical=abs(y*cp-radial*sp)/(slope*.91)
                        focusFloor=max(focusFloor,max(horizontal,vertical)+near)
                    }
                    val quick=max(baseline,focusFloor/.843)
                    quick*when(district.shot){WorldInterfaceShot.ARMED->.948;WorldInterfaceShot.FOCUS->.843;else->1.0}
                }else{
                    val slope=tan(camera.fov*PI/360)
                    max(district.width/(2*aspect*slope),district.height/(2*slope))*1.03 +
                        if(orthographic)0.0 else district.nearDepth*.45
                }
            if (district != null) {
                fitted = toDistance; minimum = toDistance * .27; maximum = max(toDistance * 4.0,fromDistance)
            }
            // Turn the lens up from the raised overlook while keeping the eye above the town.
            // The closest building foot limits the shift on compact or steep settlements.
            val aim=if(district?.shot==WorldInterfaceShot.OVERVIEW){
                val cp=cos(districtPitch);val sp=sin(districtPitch)
                val slope=tan(shotFov*PI/360)*.92
                var lift=toDistance*(sin(Math.toRadians(16.4))-sp)
                for(home in targets)if(!home.id.startsWith("reward:")){
                    val base=(home.position.x-to.x)*cos(districtBearing)+(home.position.z-to.z)*sin(districtBearing)
                    val radial=base+.5*(abs(cos(districtBearing))*home.width+abs(sin(districtBearing))*home.depth)
                    val dy=home.position.y-to.y
                    val depth=if(orthographic)toDistance else toDistance-radial*cp-dy*sp
                    val room=dy*cp-radial*sp+slope*depth
                    lift=min(lift,room/(if(orthographic)cp else cp-slope*sp))
                }
                to.copy(y=to.y+lift.coerceAtLeast(0.0))
            } else if (gallery && subject != null && aspect >= 1.0) {
                // Reserve a left margin beside the building on short, wide windows.
                val right = toDistance*tan(shotFov*PI/360)*aspect*.225
                to.copy(x=to.x-sin(districtBearing)*right,z=to.z+cos(districtBearing)*right)
            } else to
            val travel=hypot(to.x-fromTarget.x,to.z-fromTarget.z)
            val arc=if(gallery)(travel*.14).coerceIn(0.0,5.8)
                else if(district?.shot==WorldInterfaceShot.OVERVIEW)(toDistance*.025).coerceIn(.5,3.5)
                else if(celebrate)(toDistance*.028).coerceIn(.35,2.0) else 0.0
            target = fromTarget
            moveToDistance(fromDistance)
            CameraTransition(fromTarget, aim, fromDistance, toDistance, pitch, districtPitch, azimuth,
                nearestBearing(azimuth, districtBearing), duration, arcLift = arc, cinematic = true,gallery=gallery,fromFov=outdoorFov,toFov=shotFov)
        }
        startFlight(transition)
        val settled = transition.from == transition.to && abs(transition.fromDistance - transition.toDistance) < 1e-7 &&
            abs(transition.fromPitch - transition.toPitch) < 1e-7 && abs(transition.fromAzimuth - transition.toAzimuth) < 1e-7
        if (reduceCameraMotion || camera.preview || settled && !celebrate) {
            transition.elapsed = duration
            applyOpening(transition)
        }
    }

    /** Users may have orbited several full turns before going to another page. */
    private fun nearestBearing(from: Double, to: Double) = from + atan2(sin(to - from), cos(to - from))

    private fun applyOpening(value:CameraTransition){
        val p=(value.elapsed/value.durationNs.toDouble()).coerceIn(0.0,1.0)
        val eased=if(value.isOpening || value.cinematic)p*p*(3-2*p) else 1.0-(1.0-p).pow(3)
        if (value.room) {
            val arrival = sin(PI*p) * value.arcLift
            interiorPitch = value.fromPitch + (value.toPitch - value.fromPitch) * eased - arrival*.55
            interiorAzimuth = value.fromAzimuth + (value.toAzimuth - value.fromAzimuth) * eased + arrival
            interiorFov = value.fromDistance + (value.toDistance - value.fromDistance) * eased
            if (p >= 1.0) opening = null
            return
        }
        val pose = value.pose(value.elapsed)
        pose.fov?.let { outdoorFov = it }
        target = pose.aim
        moveToDistance(pose.range)
        pitch = pose.pitch
        azimuth = pose.bearing
        if(p>=1.0)opening=null
    }
    fun resetView(){
        heldFlight = null
        opening=null
        cue?.let {
            manualComposition=false;if(indoors)roomBearing=null else userBearing=null;roomManualEye=null
            composeShot(it.copy(buildingId=selected), false)
            return
        }
        interior?.let{interiorAzimuth=PI/2;interiorPitch=it.pitch;interiorFov=it.fov;return};pitch=camera.defaultPitch;azimuth=camera.defaultAzimuth;fit(true)
    }
    fun resetMap(){selected=null;resetView()}
    private val nearShot: Boolean get() = when (district?.shot) {
        WorldInterfaceShot.QUICK, WorldInterfaceShot.ARMED, WorldInterfaceShot.FOCUS -> true
        else -> false
    }

    private val orbitGain get() = if (district == null) .011 else .0132

    private fun fineYaw(): Double {
        val horizontalFov = 2 * atan(tan(camera.fov * PI / 360) * aspect)
        val closeLensScale = (camera.fov / outdoorFov).coerceAtMost(1.0)
        return (horizontalFov * .0064).coerceIn(.00165, .0044) * closeLensScale
    }

    // Integral of the fine-to-sweep gain over signed distance from contact.
    // Coalescing MotionEvents or retracing a sweep must not change the bearing.
    private fun nearYaw(span: Double, fine: Double): Double {
        val beyond = (abs(span) - FINE_SPAN).coerceAtLeast(0.0)
        val ramp = min(beyond, RAMP_SPAN)
        val area = ramp * ramp / (2 * RAMP_SPAN) + (beyond - ramp)
        return fine * span + sign(span) * (SWEEP_GAIN - fine) * area
    }

    fun drag(dx: Double, dy: Double) {
        require(dx.isFinite() && dy.isFinite())
        val yaw = if (nearShot) {
            val before = if (touching) dragSpan else 0.0
            dragSpan = before + dx
            val fine = fineYaw()
            nearYaw(dragSpan, fine) - nearYaw(before, fine)
        } else dx * orbitGain
        rotate(dx, dy, yaw)
    }

    private fun rotate(dx: Double, dy: Double, yaw: Double) {
        heldFlight = null
        opening = null
        if (interior != null) {
            interiorAzimuth += dx * if (district == null) .006 else .0075
            if (district != null) roomBearing = interiorAzimuth
            interiorPitch = (interiorPitch + dy * .0045).coerceIn(-65 * PI / 180, 68 * PI / 180)
            return
        }
        azimuth += yaw
        if (district != null) userBearing = azimuth
        pitch = (pitch + dy * if (nearShot) .0027 else .0045)
            .coerceIn(if (district != null) PI / 180 else camera.minPitch, 64 * PI / 180)
    }
    fun pinch(previous:Double,current:Double,centerDelta:Double=0.0){
        require(listOf(previous,current,centerDelta).all{it.isFinite()}&&previous>0&&current>0)
        heldFlight = null
        opening=null
        if(interior!=null){interiorFov=(interiorFov*previous/current).coerceIn(38.0,72.0);return}
        moveToDistance((distance*previous/current).coerceIn(minimum,maximum));pitch=(pitch+centerDelta*.0025).coerceIn(if(district!=null)PI/180 else camera.minPitch,64*PI/180)
    }
    private fun fit(reset:Boolean,opening:Boolean=false){
        val focus=targets.firstOrNull{it.id==selected}
        val radius=focus?.framingRadius?:camera.volume.framingRadius
        val vertical=camera.fov*PI/180;val horizontal=2*atan(tan(vertical/2)*max(.1,aspect))
        fitted=radius/sin(max(.1,min(vertical,horizontal))/2)*1.04
        target=focus?.center?:camera.target
        minimum=if(focus!=null)fitted*.9 else if(camera.preview)fitted*.65 else min(fitted*.9,max(12.0,fitted*.1))
        maximum=fitted*if(focus==null&&!camera.preview).9 else 1.35
        if(reset)moveToDistance((fitted*if(opening&&!camera.preview).45 else 1.0).coerceIn(minimum,maximum))
        else distance=intendedDistance.coerceIn(minimum,maximum)
    }
    private fun paperEyeOffset(target:BlockPoint,distance:Double):Double {
        // Moving an orthographic eye along its viewing direction leaves the
        // composition unchanged. Keep every corner of the world in front of
        // it, including nearby terrain revealed by the taller focus window.
        val box=camera.volume.visibility
        val extent=sqrt((0..2).sumOf{axis->
            max(abs(target[axis]-box[0][axis]),abs(target[axis]-box[1][axis])).pow(2)
        })
        return max(0.0,extent+48.0-distance)
    }
    fun projection(width:Int,height:Int)=WorldScreenProjection(frame,width,height,orthographic,orthographicEyeOffset)
    fun ray(x:Double,y:Double,width:Int,height:Int)=projection(width,height).ray(x,y)
    fun screen(point:BlockPoint,width:Int,height:Int)=projection(width,height).screen(point)
    companion object {
        private const val ROOM_CROSSING_NS = 720_000_000L
        // A long sweep traverses the town faster, without multiplying touch slop,
        // the fine aiming band, or the velocity sampled when a finger lifts.
        private const val FINE_SPAN = 9.0
        private const val RAMP_SPAN = 48.0
        private const val SWEEP_GAIN = .0125
        private fun owned(targets:List<NativeOrbitTarget>)=Collections.unmodifiableList(targets.toList()).also{require(it.size<=4095&&it.map{t->t.id}.distinct().size==it.size)}
        internal fun sub(a:BlockPoint,b:BlockPoint)=BlockPoint(a.x-b.x,a.y-b.y,a.z-b.z)
        internal fun dot(a:BlockPoint,b:BlockPoint)=a.x*b.x+a.y*b.y+a.z*b.z
        internal fun cross(a:BlockPoint,b:BlockPoint)=BlockPoint(a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x)
        internal fun unit(a:BlockPoint):BlockPoint {val n=sqrt(dot(a,a));require(n.isFinite()&&n>0);return BlockPoint(a.x/n,a.y/n,a.z/n)}
    }
}
