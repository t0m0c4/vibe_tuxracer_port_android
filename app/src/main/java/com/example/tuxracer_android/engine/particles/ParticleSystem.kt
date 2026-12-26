package com.example.tuxracer_android.engine.particles

import com.example.tuxracer_android.engine.data.LoadedCourse
import com.example.tuxracer_android.engine.math.Vec3d
import com.example.tuxracer_android.engine.math.cross
import com.example.tuxracer_android.engine.physics.PlayerControl
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

class SnowSprayParticle {
    var active = false
    var x = 0f; var y = 0f; var z = 0f
    var vx = 0f; var vy = 0f; var vz = 0f
    var age = 0f
    var death = 0.8f
    var baseSize = 0.08f
    var tile = 0 // 0..3 into 2x2 snowparticles.png atlas
}

class TrackMarkQuad {
    var active = false
    // 4 corners in world space (v1=leftBack, v2=rightBack, v3=leftFront, v4=rightFront)
    var x1 = 0f; var y1 = 0f; var z1 = 0f
    var x2 = 0f; var y2 = 0f; var z2 = 0f
    var x3 = 0f; var y3 = 0f; var z3 = 0f
    var x4 = 0f; var y4 = 0f; var z4 = 0f
    var alpha = 0.55f
}

class FallingSnowflake {
    var x = 0f; var y = 0f; var z = 0f
    var size = 0.08f
    var speedY = 2.5f
    var driftPhase = 0f
}

/**
 * Manages snow spray kicked up by Tux, snow track marks left in snow terrain,
 * and optional falling 3D snowfall around the player. Zero per-frame allocations.
 */
class ParticleSystem {
    val spray = Array(MAX_SPRAY) { SnowSprayParticle() }
    val trackMarks = Array(MAX_TRACK_MARKS) { TrackMarkQuad() }
    val snowflakes = Array(MAX_SNOWFLAKES) { FallingSnowflake() }

    private var sprayCursor = 0
    private var trackCursor = 0
    private var hasLastTrack = false
    private var lastLeftX = 0f; private var lastLeftY = 0f; private var lastLeftZ = 0f
    private var lastRightX = 0f; private var lastRightY = 0f; private var lastRightZ = 0f
    private var lastTrackCenterX = 0.0; private var lastTrackCenterZ = 0.0
    private var snowInitialized = false
    private val rng = Random(1337)

    fun clear() {
        for (p in spray) p.active = false
        for (q in trackMarks) q.active = false
        hasLastTrack = false
        snowInitialized = false
    }

    fun emitSpray(
        pos: Vec3d,
        vel: Vec3d,
        turnFact: Double,
        isBraking: Boolean,
        speed: Double,
        dt: Double
    ) {
        if (speed < 3.0) return
        val intensity = (abs(turnFact) * 1.4 + (if (isBraking) 1.5 else 0.25)) * min(speed / 15.0, 2.0)
        val count = (intensity * dt * 95.0).toInt().coerceIn(0, 12)
        for (i in 0 until count) {
            val p = spray[sprayCursor]
            sprayCursor = (sprayCursor + 1) % MAX_SPRAY
            p.active = true
            p.x = (pos.x + (rng.nextFloat() - 0.5f) * 0.45f).toFloat()
            p.y = (pos.y + 0.06f + rng.nextFloat() * 0.12f).toFloat()
            p.z = (pos.z + (rng.nextFloat() - 0.5f) * 0.45f).toFloat()
            p.vx = (vel.x * 0.28 + (rng.nextFloat() - 0.5f) * 2.4 - turnFact * 1.5).toFloat()
            p.vy = (1.1f + rng.nextFloat() * 2.2f + (if (isBraking) 0.9f else 0f))
            p.vz = (vel.z * 0.28 + (rng.nextFloat() - 0.5f) * 1.8).toFloat()
            p.age = 0f
            p.death = 0.35f + rng.nextFloat() * 0.55f
            p.baseSize = 0.07f + rng.nextFloat() * 0.09f
            p.tile = rng.nextInt(4)
        }
    }

    fun updateTrackMarks(ctrl: PlayerControl, course: LoadedCourse) {
        if (ctrl.cairborne) {
            hasLastTrack = false
            return
        }
        val terrIdx = course.getTerrainIdx(ctrl.cpos.x, ctrl.cpos.z, 0.5)
        val onTrackTerrain = terrIdx in course.repo.terrainTypes.indices &&
            course.repo.terrainTypes[terrIdx].trackmarks
        if (!onTrackTerrain) {
            hasLastTrack = false
            return
        }

        val dx = ctrl.cpos.x - lastTrackCenterX
        val dz = ctrl.cpos.z - lastTrackCenterZ
        if (hasLastTrack && dx * dx + dz * dz < 0.36) return

        val forward = ctrl.cvel.normalized()
        val up = course.findCourseNormal(ctrl.cpos.x, ctrl.cpos.z)
        val right = cross(forward, up).normalized()
        val halfW = TRACK_WIDTH * 0.5

        val lx = ctrl.cpos.x - right.x * halfW
        val lz = ctrl.cpos.z - right.z * halfW
        val ly = course.findYCoord(lx, lz) + TRACK_HEIGHT

        val rx = ctrl.cpos.x + right.x * halfW
        val rz = ctrl.cpos.z + right.z * halfW
        val ry = course.findYCoord(rx, rz) + TRACK_HEIGHT

        if (hasLastTrack) {
            val q = trackMarks[trackCursor]
            trackCursor = (trackCursor + 1) % MAX_TRACK_MARKS
            q.active = true
            q.x1 = lastLeftX; q.y1 = lastLeftY; q.z1 = lastLeftZ
            q.x2 = lastRightX; q.y2 = lastRightY; q.z2 = lastRightZ
            q.x3 = lx.toFloat(); q.y3 = ly.toFloat(); q.z3 = lz.toFloat()
            q.x4 = rx.toFloat(); q.y4 = ry.toFloat(); q.z4 = rz.toFloat()
            q.alpha = 0.55f
        }

        lastLeftX = lx.toFloat(); lastLeftY = ly.toFloat(); lastLeftZ = lz.toFloat()
        lastRightX = rx.toFloat(); lastRightY = ry.toFloat(); lastRightZ = rz.toFloat()
        lastTrackCenterX = ctrl.cpos.x
        lastTrackCenterZ = ctrl.cpos.z
        hasLastTrack = true
    }

    fun update(dt: Float, ctrl: PlayerControl, snowEnabled: Boolean) {
        // Update spray particles
        for (p in spray) {
            if (!p.active) continue
            p.age += dt
            if (p.age >= p.death) {
                p.active = false
                continue
            }
            p.vy -= 9.81f * dt
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.z += p.vz * dt
        }

        // Update 3D ambient snowfall
        if (!snowEnabled) return
        val cx = ctrl.cpos.x.toFloat()
        val cy = ctrl.cpos.y.toFloat()
        val cz = ctrl.cpos.z.toFloat()

        if (!snowInitialized) {
            for (f in snowflakes) {
                f.x = cx + (rng.nextFloat() - 0.5f) * 32f
                f.y = cy + rng.nextFloat() * 16f - 2f
                f.z = cz - rng.nextFloat() * 34f + 6f
                f.size = 0.06f + rng.nextFloat() * 0.08f
                f.speedY = 2.0f + rng.nextFloat() * 2.5f
                f.driftPhase = rng.nextFloat() * 6.28f
            }
            snowInitialized = true
        } else {
            for (f in snowflakes) {
                f.y -= f.speedY * dt
                f.driftPhase += dt * 2.2f
                f.x += kotlin.math.sin(f.driftPhase) * 0.6f * dt
                if (f.y < cy - 5f || f.z > cz + 8f || f.z < cz - 38f || abs(f.x - cx) > 20f) {
                    f.x = cx + (rng.nextFloat() - 0.5f) * 30f
                    f.y = cy + 6f + rng.nextFloat() * 10f
                    f.z = cz - rng.nextFloat() * 32f + 2f
                }
            }
        }
    }

    companion object {
        const val MAX_SPRAY = 320
        const val MAX_TRACK_MARKS = 260
        const val MAX_SNOWFLAKES = 180
        private const val TRACK_WIDTH = 0.72
        private const val TRACK_HEIGHT = 0.05
    }
}
