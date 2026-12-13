package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import com.blockcolc.world.generation.CuboidGeometry
import java.nio.FloatBuffer
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class WorldCloseClearanceTest {
    private val shop = NativeOrbitTarget("shop", BlockPoint(0.0, 1.0, 0.0), 11.0, 9.0, 7.0)
    private val camera = NativeSceneCamera(
        BlockPoint(0.0, 2.0, 0.0), BlockPoint(16.0, 12.0, 18.0), 40.0, 40.0,
        SourceCamera(34.0, listOf(listOf(-25.0, -3.0, -25.0), listOf(25.0, 15.0, 25.0)),
            360.0, .82, .91, 1.5, 360.0), .5)

    private fun address(shot: WorldInterfaceShot, homes: List<NativeOrbitTarget>): WorldInterfaceFraming {
        val scene = WorldInterfaceScene(WorldInterfaceSite.CLOCK, "", emptyList(), shot, buildingId = shop.id)
        val anchor = WorldDistrictTour.anchor(scene.site, camera, shop, homes, null, shot, PI / 2)
        return WorldInterfaceArchitecture.layout(scene, anchor).framing
    }

    private fun orbit(shot: WorldInterfaceShot, homes: List<NativeOrbitTarget>) =
        NativeWorldNavigation(camera, homes, 1080.0 / 2340) { homes }.apply {
            interfaceFraming(address(shot, homes))
            direct(ImmersiveCameraCue(ImmersiveShot.TIMER, shop.id), true)
            direct(ImmersiveCameraCue(ImmersiveShot.TIMER, shop.id), false)
        }

    private fun swipe(orbit: NativeWorldNavigation, reverse: Boolean = false) {
        val x = if (reverse) 895f else 243f
        val path = WorldOrbitTouch(x, 1096f, 0L, 2.75, 22, 1080)
        orbit.gesture(true)
        var pitch = orbit.frame.pitch
        for (sample in 1..165) {
            path.move(x + (if (reverse) -652f else 652f) * sample / 165, 1096f, sample * 10L, orbit::drag)
            val next = orbit.frame.pitch
            assertTrue("lift jumped at sample $sample", abs(next - pitch) < Math.toRadians(5.0))
            pitch = next
        }
        orbit.gesture(false)
        orbit.coast(path.velocityX, path.velocityY, 1_650_000_000)
        orbit.advanceCoast(3_050_000_000)
    }

    private fun obscured(orbit: NativeWorldNavigation, tower: NativeOrbitTarget): Double {
        val view = orbit.projection(1080, 2340)
        fun silhouette(h: NativeOrbitTarget): WorldMeshDepth {
            val p = h.position
            val matrix = floatArrayOf(h.width.toFloat(), 0f, 0f, 0f, 0f, h.height.toFloat(), 0f, 0f,
                0f, 0f, h.depth.toFloat(), 0f, p.x.toFloat(), (p.y + h.height * .5).toFloat(), p.z.toFloat(), 1f)
            val mesh = NativePacketBuilder("building:${h.id}").also {
                it.add(CuboidGeometry.create(), NativeRenderMaterial(), FloatBuffer.wrap(matrix))
            }.build()
            return WorldMeshDepth(view, 128).apply { add(mesh) }
        }
        return checkNotNull(silhouette(shop).coveredFraction(silhouette(tower)))
    }

    @Test fun installedWallClearsInBothDirectionsAndAfterReturningFromNoon() {
        for (shot in listOf(WorldInterfaceShot.QUICK, WorldInterfaceShot.ARMED, WorldInterfaceShot.FOCUS)) {
            val bare = orbit(shot, listOf(shop))
            val start = bare.frame
            swipe(bare)
            val f = bare.frame
            val tower = NativeOrbitTarget("tower", BlockPoint(
                f.target.x + cos(f.azimuth) * f.distance * .72, 1.0,
                f.target.z + sin(f.azimuth) * f.distance * .72), 12.0, 12.0, 18.0)
            val homes = listOf(shop, tower)
            val orbit = orbit(shot, homes)
            assertEquals(start, orbit.frame)
            assertTrue("fixture must hide the workshop", obscured(bare, tower) > .9)
            swipe(orbit)
            val elevated = orbit.frame
            assertEquals(f.azimuth, elevated.azimuth, 1e-8)
            assertEquals(f.distance, elevated.distance, 1e-8)
            assertTrue("the lift must clear the wall", obscured(orbit, tower) < .1)
            orbit.interfaceFraming(address(WorldInterfaceShot.OVERVIEW, homes))
            assertEquals(elevated.eye, orbit.frame.eye)
            orbit.advanceOpening(1)
            orbit.advanceOpening(2_000_000_001)
            orbit.interfaceFraming(address(shot, homes))
            orbit.advanceOpening(2_000_000_002)
            orbit.advanceOpening(4_000_000_002)
            assertEquals(f.azimuth, orbit.frame.azimuth, 1e-8)
            assertTrue("noon return", obscured(orbit, tower) < .1)
            swipe(orbit)
            assertEquals(start.pitch, orbit.frame.pitch, 1e-8)
            swipe(orbit, reverse = true)
            assertTrue("opposite approach", obscured(orbit, tower) < .1)
        }
    }

    @Test fun emptySpaceBehindTheCameraAndLowFoundationsNeverRaiseTheEye() {
        val aim = BlockPoint(0.0, 5.0, 0.0)
        val behind = shop.copy(id = "west", position = BlockPoint(-16.0, 2.0, 0.0), height = 60.0)
        val far = behind.copy(id = "far", position = BlockPoint(60.0, 2.0, 0.0))
        val low = behind.copy(id = "foundation", position = BlockPoint(18.0, 0.0, 0.0), height = 1.0)
        val requested = Math.toRadians(1.35)
        assertEquals(requested, WorldCloseClearance.pitch(shop, listOf(shop, behind, far, low),
            aim, 24.0, 0.0, requested), 1e-10)
    }
}
