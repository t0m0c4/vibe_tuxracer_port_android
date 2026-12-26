package com.example.tuxracer_android.engine.camera

import com.example.tuxracer_android.engine.data.LoadedCourse
import com.example.tuxracer_android.engine.math.Mat4d
import com.example.tuxracer_android.engine.math.Vec3d
import com.example.tuxracer_android.engine.math.clamp
import com.example.tuxracer_android.engine.math.cross
import com.example.tuxracer_android.engine.math.degToRad
import com.example.tuxracer_android.engine.math.dot
import com.example.tuxracer_android.engine.math.interpolateQuaternions
import com.example.tuxracer_android.engine.math.makeMatrixFromQuaternion
import com.example.tuxracer_android.engine.math.makeQuaternionFromMatrix
import com.example.tuxracer_android.engine.math.makeRotationQuaternion
import com.example.tuxracer_android.engine.math.projectToPlane
import com.example.tuxracer_android.engine.math.radToDeg
import com.example.tuxracer_android.engine.math.rotateAboutVectorMatrix
import com.example.tuxracer_android.engine.math.rotateVector
import com.example.tuxracer_android.engine.math.times
import com.example.tuxracer_android.engine.math.transformPoint
import com.example.tuxracer_android.engine.math.transformVector
import com.example.tuxracer_android.engine.physics.CameraViewMode
import com.example.tuxracer_android.engine.physics.PlayerControl
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Exact port of Extreme Tux Racer's view.cpp (FOLLOW, BEHIND, ABOVE chase cameras).
 */
class CameraController {
    var cameraDistance: Double = 4.2
    val glViewMatrix = FloatArray(16)

    fun reset() {
        cameraDistance = 4.2
    }

    fun incCameraDistance(dt: Float) {
        cameraDistance += dt * CAMERA_DISTANCE_INCREMENT
    }

    fun update(ctrl: PlayerControl, course: LoadedCourse, dt: Float) {
        if (ctrl.finished) {
            incCameraDistance(dt)
        }

        val speed = ctrl.cvel.length()
        val interpFactor = clamp(
            0.05,
            (speed - NO_INTERPOLATION_SPEED) / (BASELINE_INTERPOLATION_SPEED - NO_INTERPOLATION_SPEED),
            1.0
        )
        val timeConstantMult = 1.0 / interpFactor

        val velDir = ctrl.cvel.normalized()
        var viewVec = makeViewVector(course)
        var viewPt: Vec3d
        var viewDir: Vec3d

        when (ctrl.viewMode) {
            CameraViewMode.BEHIND, CameraViewMode.FOLLOW -> {
                val velProj = projectToPlane(Y_VEC, velDir)
                velProj.norm()
                val rotQuat = makeRotationQuaternion(MZ_VEC, velProj)
                viewVec = rotateVector(rotQuat, viewVec)
                viewPt = ctrl.cpos + viewVec

                var yCoord = course.findYCoord(viewPt.x, viewPt.z)
                if (viewPt.y < yCoord + MIN_CAMERA_HEIGHT) {
                    viewPt.y = yCoord + MIN_CAMERA_HEIGHT
                }

                if (ctrl.viewInit) {
                    val anchor1 = if (ctrl.viewMode == CameraViewMode.BEHIND) ctrl.cpos else ctrl.plyrPos
                    for (i in 0 until 2) {
                        viewPt = interpolateViewPos(
                            anchor1, ctrl.cpos, MAX_CAMERA_PITCH,
                            ctrl.viewPos, viewPt, cameraDistance, dt,
                            (ORBIT_TIME_CONSTANT * timeConstantMult).toFloat()
                        )
                    }
                }

                yCoord = course.findYCoord(viewPt.x, viewPt.z)
                if (viewPt.y < yCoord + ABSOLUTE_MIN_CAMERA_HEIGHT) {
                    viewPt.y = yCoord + ABSOLUTE_MIN_CAMERA_HEIGHT
                }

                viewVec = viewPt - ctrl.cpos
                val axis = cross(Y_VEC, viewVec)
                axis.norm()
                val rotMat = rotateAboutVectorMatrix(axis, PLAYER_ANGLE_IN_CAMERA)
                viewDir = -transformVector(rotMat, viewVec)

                if (ctrl.viewInit) {
                    val upOut = Vec3d(0.0, 1.0, 0.0)
                    for (i in 0 until 2) {
                        viewDir = interpolateViewFrame(
                            ctrl.viewUp, ctrl.viewDir,
                            upOut, viewDir, dt, ORIENT_TIME_CONSTANT
                        )
                    }
                }
            }

            CameraViewMode.ABOVE -> {
                viewPt = ctrl.cpos + viewVec
                val yCoord = course.findYCoord(viewPt.x, viewPt.z)
                if (viewPt.y < yCoord + MIN_CAMERA_HEIGHT) {
                    viewPt.y = yCoord + MIN_CAMERA_HEIGHT
                }
                viewVec = viewPt - ctrl.cpos
                val rotMat = Mat4d.rotation(PLAYER_ANGLE_IN_CAMERA, 'x')
                viewDir = -transformVector(rotMat, viewVec)
            }
        }

        ctrl.viewPos = viewPt
        ctrl.viewDir = viewDir
        ctrl.viewUp = Vec3d(0.0, 1.0, 0.0)
        ctrl.plyrPos = ctrl.cpos.copyOf()
        ctrl.viewInit = true

        buildViewMatrix(ctrl)
    }

    private fun makeViewVector(course: LoadedCourse): Vec3d {
        val rad = degToRad(course.info.angle - CAMERA_ANGLE_ABOVE_SLOPE + PLAYER_ANGLE_IN_CAMERA)
        return Vec3d(0.0, cameraDistance * sin(rad), cameraDistance * cos(rad))
    }

    private fun interpolateViewPos(
        ctrlPos1: Vec3d,
        ctrlPos2: Vec3d,
        maxVecAngle: Double,
        pos1: Vec3d,
        pos2: Vec3d,
        dist: Double,
        dt: Float,
        timeConstant: Float
    ): Vec3d {
        val vec1 = (pos1 - ctrlPos1).normalized()
        var vec2 = (pos2 - ctrlPos2).normalized()

        val q1 = makeRotationQuaternion(Y_VEC, vec1)
        var q2 = makeRotationQuaternion(Y_VEC, vec2)
        val alpha = min(MAX_INTERPOLATION_VALUE.toDouble(), 1.0 - exp((-dt / timeConstant).toDouble()))
        q2 = interpolateQuaternions(q1, q2, alpha)

        vec2 = rotateVector(q2, Y_VEC)
        val cosAngle = clamp(-1.0, dot(vec2, Y_VEC), 1.0)
        val theta = radToDeg(PI / 2.0 - acos(cosAngle))
        if (theta > maxVecAngle) {
            val axis = cross(Y_VEC, vec2)
            axis.norm()
            val rotMat = rotateAboutVectorMatrix(axis, theta - maxVecAngle)
            vec2 = transformVector(rotMat, vec2)
        }
        return ctrlPos2 + dist * vec2
    }

    private fun interpolateViewFrame(
        up1: Vec3d,
        dir1: Vec3d,
        up2: Vec3d,
        dir2: Vec3d,
        dt: Float,
        timeConstant: Double
    ): Vec3d {
        val z1 = (-dir1).normalized()
        val y1 = projectToPlane(z1, up1).normalized()
        val x1 = cross(y1, z1)
        val q1 = makeQuaternionFromMatrix(Mat4d.fromBasis(x1, y1, z1))

        val z2 = (-dir2).normalized()
        val y2 = projectToPlane(z2, up2).normalized()
        val x2 = cross(y2, z2)
        var q2 = makeQuaternionFromMatrix(Mat4d.fromBasis(x2, y2, z2))

        val alpha = min(MAX_INTERPOLATION_VALUE.toDouble(), 1.0 - exp(-dt / timeConstant))
        q2 = interpolateQuaternions(q1, q2, alpha)
        val cobMat = makeMatrixFromQuaternion(q2)

        up2.x = cobMat[1, 0]; up2.y = cobMat[1, 1]; up2.z = cobMat[1, 2]
        return Vec3d(-cobMat[2, 0], -cobMat[2, 1], -cobMat[2, 2])
    }

    private fun buildViewMatrix(ctrl: PlayerControl) {
        val viewZ = (-ctrl.viewDir).normalized()
        val viewX = cross(ctrl.viewUp, viewZ).normalized()
        val viewY = cross(viewZ, viewX).normalized()

        val worldMat = Mat4d.fromBasis(viewX, viewY, viewZ)
        worldMat[3, 0] = ctrl.viewPos.x
        worldMat[3, 1] = ctrl.viewPos.y
        worldMat[3, 2] = ctrl.viewPos.z
        ctrl.viewMat = worldMat

        val viewMat = worldMat.transposed()
        viewMat[0, 3] = 0.0
        viewMat[1, 3] = 0.0
        viewMat[2, 3] = 0.0

        val viewPtInFrame = transformPoint(viewMat, ctrl.viewPos)
        viewMat[3, 0] = -viewPtInFrame.x
        viewMat[3, 1] = -viewPtInFrame.y
        viewMat[3, 2] = -viewPtInFrame.z
        viewMat.toFloatArray(glViewMatrix)
    }

    companion object {
        private const val MIN_CAMERA_HEIGHT = 1.5
        private const val ABSOLUTE_MIN_CAMERA_HEIGHT = 0.3
        private const val CAMERA_ANGLE_ABOVE_SLOPE = 10.0
        private const val PLAYER_ANGLE_IN_CAMERA = 20.0
        private const val MAX_CAMERA_PITCH = 40.0
        private const val ORBIT_TIME_CONSTANT = 0.06
        private const val ORIENT_TIME_CONSTANT = 0.06
        private const val MAX_INTERPOLATION_VALUE = 0.3f
        private const val BASELINE_INTERPOLATION_SPEED = 4.5
        private const val NO_INTERPOLATION_SPEED = 2.0
        private const val CAMERA_DISTANCE_INCREMENT = 2.0

        private val Y_VEC = Vec3d(0.0, 1.0, 0.0)
        private val MZ_VEC = Vec3d(0.0, 0.0, -1.0)
    }
}
