package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.*

/** Lift only the eye, not the requested orbit or the focus point. A nearby wall
 * can otherwise surround the eye after a turn, even in a previously clear shot.
 * Use the same installed bounds as the roof projection; no raycast per MOVE. */
internal object WorldCloseClearance {
    fun pitch(
        subject: NativeOrbitTarget, roofs: List<NativeOrbitTarget>, aim: BlockPoint,
        range: Double, bearing: Double, requested: Double
    ): Double {
        if (roofs.isEmpty()) return requested
        val c = cos(bearing)
        val s = sin(bearing)
        val scale = max(subject.width, subject.depth)
        // On the flight in, the target can still be a long way from this house.
        val offset = hypot(aim.x - subject.position.x, aim.z - subject.position.z)
        val arrival = ease((scale - offset) / (.75 * scale))
        if (arrival == 0.0) return requested
        val corridor = (scale * .19).coerceIn(1.0, 3.0)
        val margin = (subject.height * .46).coerceIn(1.0, 4.0)
        var raised = requested
        for (roof in roofs) {
            if (roof.id == subject.id) continue
            val rise = roof.position.y + roof.height + margin - aim.y
            if (rise <= 0.0) continue
            val dx = roof.position.x - aim.x
            val dz = roof.position.z - aim.z
            val ahead = dx * c + dz * s
            if (ahead <= 0.0) continue
            val edge = abs(dz * c - dx * s) - (abs(s) * roof.width + abs(c) * roof.depth) * .5
            // Enter the lift before any wall can cross the central sightline.
            // At the closest corner this gives an upper bound, even when the
            // user zooms into the footprint. Ease off at both lateral edges.
            val wing = max(3.0, hypot(dx, dz) * .42)
            if (edge >= corridor + wing) continue
            val near = hypot(max(0.0, abs(dx) - roof.width * .5), max(0.0, abs(dz) - roof.depth * .5))
            if (near >= range + wing) continue
            val coverage = ease((corridor + wing - edge) / wing) *
                ease((range + wing - near) / wing) * ease(ahead / wing)
            val clear = atan2(rise, max(.5, near)).coerceAtMost(Math.toRadians(64.0))
            raised = max(raised, requested + (clear - requested) * coverage * arrival)
        }
        return raised
    }

    private fun ease(v: Double): Double {
        val t = v.coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }
}
