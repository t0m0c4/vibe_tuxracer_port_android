package com.example.tuxracer_android

import com.example.tuxracer_android.engine.data.SpListParser
import com.example.tuxracer_android.engine.math.Mat4d
import com.example.tuxracer_android.engine.math.OdeData
import com.example.tuxracer_android.engine.math.Vec3d
import com.example.tuxracer_android.engine.math.makeMatrixFromQuaternion
import com.example.tuxracer_android.engine.math.makeQuaternionFromMatrix
import com.example.tuxracer_android.engine.math.makeRotationQuaternion
import com.example.tuxracer_android.engine.math.rotateAboutVectorMatrix
import com.example.tuxracer_android.engine.math.rotateVector
import com.example.tuxracer_android.engine.math.transformPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MathAndPhysicsTest {

    @Test
    fun mat4RotationAndTranslationMatchesEtrConvention() {
        val rot = Mat4d.rotation(90.0, 'y')
        val tr = Mat4d.translation(10.0, 2.0, -5.0)
        val combined = tr * rot
        val pt = transformPoint(combined, Vec3d(1.0, 0.0, 0.0))
        assertEquals(10.0, pt.x, 1e-6)
        assertEquals(2.0, pt.y, 1e-6)
        assertEquals(-6.0, pt.z, 1e-6)
    }

    @Test
    fun quaternionRoundTripPreservesRotation() {
        val mat = rotateAboutVectorMatrix(Vec3d(0.0, 1.0, 0.0), 45.0)
        val q = makeQuaternionFromMatrix(mat)
        val mat2 = makeMatrixFromQuaternion(q)
        for (i in 0 until 16) {
            assertEquals("Element $i mismatch", mat.data[i], mat2.data[i], 1e-6)
        }

        val rq = makeRotationQuaternion(Vec3d(0.0, 0.0, -1.0), Vec3d(1.0, 0.0, 0.0))
        val rotated = rotateVector(rq, Vec3d(0.0, 0.0, -1.0))
        assertEquals(1.0, rotated.x, 1e-5)
        assertEquals(0.0, rotated.y, 1e-5)
        assertEquals(0.0, rotated.z, 1e-5)
    }

    @Test
    fun ode23IntegratesFreeFallAccurately() {
        // y'' = -9.81, y(0) = 10, v(0) = 0 -> y(1) = 10 - 0.5*9.81 = 5.095
        val y = OdeData()
        val v = OdeData()
        var pos = 10.0
        var vel = 0.0
        val h = 0.1
        repeat(10) {
            y.init(pos, h)
            v.init(vel, h)
            y.updateEstimate(0, vel)
            v.updateEstimate(0, -9.81)
            for (i in 1 until OdeData.NUM_ESTIMATES) {
                val nv = v.nextValue(i)
                y.updateEstimate(i, nv)
                v.updateEstimate(i, -9.81)
            }
            pos = y.finalEstimate()
            vel = v.finalEstimate()
        }
        assertEquals(5.095, pos, 1e-4)
        assertEquals(-9.81, vel, 1e-4)
        assertTrue(abs(y.estimateError()) < 1e-4)
    }

    @Test
    fun spListParserExtractsEtrTags() {
        val line = "*[width]90.0[length]520.0[play_width]85.0[play_length] 470.0 #470 [env] tuxracer [use_keyframe] 1"
        assertEquals(90.0, SpListParser.spDouble(line, "width"), 1e-6)
        assertEquals(520.0, SpListParser.spDouble(line, "length"), 1e-6)
        assertEquals(470.0, SpListParser.spDouble(line, "play_length"), 1e-6)
        assertEquals("tuxracer", SpListParser.spStr(line, "env"))
        assertTrue(SpListParser.spBool(line, "use_keyframe"))
    }
}
