package com.example.tuxracer_android.engine.character

import android.content.res.AssetManager
import com.example.tuxracer_android.engine.data.SpListParser
import com.example.tuxracer_android.engine.math.Mat4d
import com.example.tuxracer_android.engine.math.Polyhedron
import com.example.tuxracer_android.engine.math.Vec3d
import com.example.tuxracer_android.engine.math.clamp
import com.example.tuxracer_android.engine.math.cross
import com.example.tuxracer_android.engine.math.interpolateQuaternions
import com.example.tuxracer_android.engine.math.intersectPolyhedron
import com.example.tuxracer_android.engine.math.makeMatrixFromQuaternion
import com.example.tuxracer_android.engine.math.makeQuaternionFromMatrix
import com.example.tuxracer_android.engine.math.projectToPlane
import com.example.tuxracer_android.engine.math.rotateAboutVectorMatrix
import com.example.tuxracer_android.engine.math.rotateVector
import com.example.tuxracer_android.engine.physics.PlayerControl
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class CharMaterial(
    val diffuse: FloatArray,   // RGBA 0..1
    val specular: FloatArray,  // RGBA 0..1
    val shininess: Float
)

class CharNode(
    val nodeName: Int,
    val parent: CharNode?,
    val joint: String,
    val renderShadow: Boolean
) {
    val children = ArrayList<CharNode>()
    val trans = Mat4d()
    val invTrans = Mat4d()
    var material: CharMaterial? = null
    var visible: Boolean = false
    var divisions: Int = 8
}

/**
 * Exact port of Extreme Tux Racer's CCharShape (hierarchical sphere-node 3D characters:
 * Tux, Trixi, Boris, Samuel, Beastie) with joint animation, orientation, and collision.
 */
class CharShape {
    private val nodesById = HashMap<Int, CharNode>()
    private val jointToId = HashMap<String, Int>()
    private val materials = HashMap<String, CharMaterial>()
    var root: CharNode? = null
        private set

    private val defaultMaterial = CharMaterial(
        diffuse = floatArrayOf(0.5f, 0.5f, 0.5f, 1f),
        specular = floatArrayOf(0f, 0f, 0f, 1f),
        shininess = 10f
    )

    fun load(assets: AssetManager, charDir: String): Boolean {
        nodesById.clear()
        jointToId.clear()
        materials.clear()

        val rootNode = CharNode(0, null, "root", false)
        nodesById[0] = rootNode
        jointToId["root"] = 0
        root = rootNode

        val lines = SpListParser.load(assets, "etr/char/$charDir/shape.lst")
        if (lines.isEmpty()) return false

        for (line in lines) {
            if (SpListParser.spInt(line, "material", 0) > 0) {
                val diff = SpListParser.spVec3(line, "diff", Vec3d(0.5, 0.5, 0.5))
                val spec = SpListParser.spVec3(line, "spec", Vec3d(0.2, 0.2, 0.2))
                val exp = SpListParser.spFloat(line, "exp", 50f)
                val matName = SpListParser.spStr(line, "mat")
                if (matName.isNotEmpty()) {
                    materials[matName] = CharMaterial(
                        diffuse = floatArrayOf(diff.x.toFloat(), diff.y.toFloat(), diff.z.toFloat(), 1f),
                        specular = floatArrayOf(spec.x.toFloat(), spec.y.toFloat(), spec.z.toFloat(), 1f),
                        shininess = exp
                    )
                }
            } else {
                val nodeId = SpListParser.spInt(line, "node", -1)
                val parentId = SpListParser.spInt(line, "par", -1)
                if (nodeId < 0 || parentId < 0) continue
                val parent = nodesById[parentId] ?: continue

                val joint = SpListParser.spStr(line, "joint")
                val matName = SpListParser.spStr(line, "mat")
                val vis = SpListParser.spFloat(line, "vis", -1f)
                val shadow = SpListParser.spBool(line, "shad", false)
                val order = SpListParser.spStr(line, "order")
                val rot = SpListParser.spVec3(line, "rot", Vec3d())

                val node = CharNode(nodeId, parent, joint, shadow)
                parent.children.add(node)
                nodesById[nodeId] = node
                if (joint.isNotEmpty()) {
                    jointToId[joint] = nodeId
                }
                if (matName.isNotEmpty()) {
                    node.material = materials[matName]
                }

                for (ch in order) {
                    when (ch) {
                        '0' -> {
                            val t = SpListParser.spVec3(line, "trans", Vec3d())
                            translateNode(nodeId, t)
                        }
                        '1' -> rotateNode(nodeId, 1, rot.x)
                        '2' -> rotateNode(nodeId, 2, rot.y)
                        '3' -> rotateNode(nodeId, 3, rot.z)
                        '4' -> {
                            val s = SpListParser.spVec3(line, "scale", Vec3d(1.0, 1.0, 1.0))
                            scaleNode(nodeId, s)
                        }
                        '5' -> {
                            node.visible = vis > 0f
                            if (node.visible) {
                                node.divisions = (12f * vis / 10f).roundToInt().coerceIn(4, 14)
                            }
                        }
                        '9' -> rotateNode(nodeId, 2, rot.z)
                    }
                }
            }
        }
        return true
    }

    fun resetNode(nodeId: Int) {
        val node = nodesById[nodeId] ?: return
        node.trans.setIdentity()
        node.invTrans.setIdentity()
    }

    fun resetNode(jointName: String) {
        val id = jointToId[jointName] ?: return
        resetNode(id)
    }

    fun translateNode(nodeId: Int, vec: Vec3d) {
        val node = nodesById[nodeId] ?: return
        val m = Mat4d.translation(vec.x, vec.y, vec.z)
        node.trans.setFrom(node.trans * m)
        val inv = Mat4d.translation(-vec.x, -vec.y, -vec.z)
        node.invTrans.setFrom(inv * node.invTrans)
    }

    fun rotateNode(nodeId: Int, axis: Int, angleDeg: Double) {
        val node = nodesById[nodeId] ?: return
        val axisChar = when (axis) {
            1 -> 'x'
            2 -> 'y'
            3 -> 'z'
            else -> return
        }
        val m = Mat4d.rotation(angleDeg, axisChar)
        node.trans.setFrom(node.trans * m)
        val inv = Mat4d.rotation(-angleDeg, axisChar)
        node.invTrans.setFrom(inv * node.invTrans)
    }

    fun rotateNode(jointName: String, axis: Int, angleDeg: Double) {
        val id = jointToId[jointName] ?: return
        rotateNode(id, axis, angleDeg)
    }

    fun scaleNode(nodeId: Int, vec: Vec3d) {
        val node = nodesById[nodeId] ?: return
        val m = Mat4d.scaling(vec.x, vec.y, vec.z)
        node.trans.setFrom(node.trans * m)
        val inv = Mat4d.scaling(1.0 / vec.x, 1.0 / vec.y, 1.0 / vec.z)
        node.invTrans.setFrom(inv * node.invTrans)
    }

    fun transformNode(nodeId: Int, mat: Mat4d, invMat: Mat4d) {
        val node = nodesById[nodeId] ?: return
        node.trans.setFrom(node.trans * mat)
        node.invTrans.setFrom(invMat * node.invTrans)
    }

    fun resetJoints() {
        resetNode("left_shldr")
        resetNode("right_shldr")
        resetNode("left_hip")
        resetNode("right_hip")
        resetNode("left_knee")
        resetNode("right_knee")
        resetNode("left_ankle")
        resetNode("right_ankle")
        resetNode("tail")
        resetNode("neck")
        resetNode("head")
    }

    private fun adjustRollVector(ctrl: PlayerControl, velIn: Vec3d, zvec: Vec3d): Vec3d {
        val vel = projectToPlane(zvec, velIn)
        vel.norm()
        val rollAngle = if (ctrl.isBraking) PlayerControl.BRAKING_ROLL_ANGLE else PlayerControl.MAX_ROLL_ANGLE
        val rotMat = rotateAboutVectorMatrix(vel, ctrl.turnFact * rollAngle)
        return com.example.tuxracer_android.engine.math.transformVector(rotMat, zvec)
    }

    fun adjustOrientation(
        ctrl: PlayerControl,
        dtime: Double,
        distFromSurface: Double,
        surfNml: Vec3d
    ) {
        var newY: Vec3d
        var newZ: Vec3d

        if (distFromSurface > 0.0) {
            newY = ctrl.cvel.normalized()
            newZ = projectToPlane(newY, Vec3d(0.0, -1.0, 0.0))
            newZ.norm()
            newZ = adjustRollVector(ctrl, ctrl.cvel, newZ)
        } else {
            newZ = -surfNml
            newZ = adjustRollVector(ctrl, ctrl.cvel, newZ)
            newY = projectToPlane(surfNml, ctrl.cvel)
            newY.norm()
        }

        val newX = cross(newY, newZ)
        var cobMat = Mat4d.fromBasis(newX, newY, newZ)
        val newOrient = makeQuaternionFromMatrix(cobMat)

        if (!ctrl.orientationInitialized) {
            ctrl.orientationInitialized = true
            ctrl.corientation = newOrient
        }

        val timeConstant = if (distFromSurface > 0.0) TO_AIR_TIME else TO_TIME
        ctrl.corientation = interpolateQuaternions(
            ctrl.corientation,
            newOrient,
            min(dtime / timeConstant, 1.0)
        )

        ctrl.planeNml = rotateVector(ctrl.corientation, MINUS_Z_VEC)
        ctrl.cdirection = rotateVector(ctrl.corientation, Y_VEC)
        cobMat = makeMatrixFromQuaternion(ctrl.corientation)

        // Trick rotations
        if (ctrl.rollFactor != 0.0) {
            val yAxis = Vec3d(cobMat[1, 0], cobMat[1, 1], cobMat[1, 2])
            val rotMat = rotateAboutVectorMatrix(yAxis, ctrl.rollFactor * 360.0)
            cobMat = rotMat * cobMat
        }
        if (ctrl.flipFactor != 0.0) {
            val xAxis = Vec3d(cobMat[0, 0], cobMat[0, 1], cobMat[0, 2])
            val rotMat = rotateAboutVectorMatrix(xAxis, ctrl.flipFactor * 360.0)
            cobMat = rotMat * cobMat
        }

        transformNode(0, cobMat, cobMat.transposed())
    }

    fun adjustJoints(
        turnFact: Double,
        isBraking: Boolean,
        paddlingFactor: Double,
        speed: Double,
        netForce: Vec3d,
        flapFactor: Double
    ) {
        val brakingAngle = if (isBraking) MAX_ARM_ANGLE2 else 0.0
        val paddlingAngle = MAX_PADDLING_ANGLE2 * sin(paddlingFactor * PI)
        val extPaddlingAngle = MAX_EXT_PADDLING_ANGLE2 * sin(paddlingFactor * PI)
        val kickPaddlingAngle = MAX_KICK_PADDLING_ANGLE2 * sin(paddlingFactor * PI * 2.0)

        val turnLeft = max(-turnFact, 0.0) * MAX_ARM_ANGLE2
        val turnRight = max(turnFact, 0.0) * MAX_ARM_ANGLE2
        val flapAngle = MAX_ARM_ANGLE2 * (0.5 + 0.5 * sin(PI * flapFactor * 6.0 - PI / 2.0))
        val forceAngle = clamp(-20.0, -netForce.z / 300.0, 20.0)
        val turnLegAngle = turnFact * 10.0

        resetJoints()

        rotateNode("left_shldr", 3, min(brakingAngle + paddlingAngle + turnLeft, MAX_ARM_ANGLE2) + flapAngle)
        rotateNode("right_shldr", 3, min(brakingAngle + paddlingAngle + turnRight, MAX_ARM_ANGLE2) + flapAngle)
        rotateNode("left_shldr", 2, -extPaddlingAngle)
        rotateNode("right_shldr", 2, extPaddlingAngle)

        rotateNode("left_hip", 3, -20.0 + turnLegAngle + forceAngle)
        rotateNode("right_hip", 3, -20.0 - turnLegAngle + forceAngle)

        rotateNode("left_knee", 3, -10.0 + turnLegAngle - min(35.0, speed) + kickPaddlingAngle + forceAngle)
        rotateNode("right_knee", 3, -10.0 - turnLegAngle - min(35.0, speed) - kickPaddlingAngle + forceAngle)

        rotateNode("left_ankle", 3, -20.0 + min(50.0, speed))
        rotateNode("right_ankle", 3, -20.0 + min(50.0, speed))
        rotateNode("tail", 3, turnFact * 20.0)
        rotateNode("neck", 3, -50.0)
        rotateNode("head", 3, -30.0)
        rotateNode("head", 2, -turnFact * 70.0)
    }

    fun checkCollision(pos: Vec3d, ph: Polyhedron): Boolean {
        val r = root ?: return false
        val savedTrans = r.trans.copyOf()
        val savedInv = r.invTrans.copyOf()
        resetNode(0)
        translateNode(0, pos)
        val hit = checkNodeCollision(r, Mat4d.identity(), ph)
        r.trans.setFrom(savedTrans)
        r.invTrans.setFrom(savedInv)
        return hit
    }

    private fun checkNodeCollision(node: CharNode, invModelMat: Mat4d, ph: Polyhedron): Boolean {
        val newInv = node.invTrans * invModelMat
        if (node.visible) {
            val copy = ph.copy()
            copy.transform(newInv)
            if (intersectPolyhedron(copy)) return true
        }
        for (child in node.children) {
            if (checkNodeCollision(child, newInv, ph)) return true
        }
        return false
    }

    fun traverseVisible(onDraw: (modelMatrix: Mat4d, normalMatrix: Mat4d, material: CharMaterial, divisions: Int, castShadow: Boolean) -> Unit) {
        val r = root ?: return
        traverseNode(r, Mat4d.identity(), Mat4d.identity(), onDraw)
    }

    private fun traverseNode(
        node: CharNode,
        parentMat: Mat4d,
        parentInvMat: Mat4d,
        onDraw: (Mat4d, Mat4d, CharMaterial, Int, Boolean) -> Unit
    ) {
        val curMat = parentMat * node.trans
        val curInvMat = node.invTrans * parentInvMat
        if (node.visible) {
            onDraw(curMat, curInvMat.transposed(), node.material ?: defaultMaterial, node.divisions, node.renderShadow)
        }
        for (child in node.children) {
            traverseNode(child, curMat, curInvMat, onDraw)
        }
    }

    companion object {
        private const val MAX_ARM_ANGLE2 = 30.0
        private const val MAX_PADDLING_ANGLE2 = 35.0
        private const val MAX_EXT_PADDLING_ANGLE2 = 30.0
        private const val MAX_KICK_PADDLING_ANGLE2 = 20.0
        private const val TO_AIR_TIME = 0.5
        private const val TO_TIME = 0.14
        private val MINUS_Z_VEC = Vec3d(0.0, 0.0, -1.0)
        private val Y_VEC = Vec3d(0.0, 1.0, 0.0)
    }
}
