package com.example.tuxracer_android.engine.math

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

const val EPS = 1.0e-13

fun degToRad(deg: Double): Double = deg * PI / 180.0
fun radToDeg(rad: Double): Double = rad * 180.0 / PI

fun clamp(minVal: Double, value: Double, maxVal: Double): Double =
    when {
        value < minVal -> minVal
        value > maxVal -> maxVal
        else -> value
    }

fun clamp(minVal: Float, value: Float, maxVal: Float): Float =
    when {
        value < minVal -> minVal
        value > maxVal -> maxVal
        else -> value
    }

data class Vec2d(var x: Double = 0.0, var y: Double = 0.0) {
    fun copyOf(): Vec2d = Vec2d(x, y)
}

data class Vec2i(var x: Int = 0, var y: Int = 0)

data class Vec3d(var x: Double = 0.0, var y: Double = 0.0, var z: Double = 0.0) {
    operator fun plus(o: Vec3d): Vec3d = Vec3d(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3d): Vec3d = Vec3d(x - o.x, y - o.y, z - o.z)
    operator fun unaryMinus(): Vec3d = Vec3d(-x, -y, -z)
    operator fun times(s: Double): Vec3d = Vec3d(x * s, y * s, z * s)
    operator fun div(s: Double): Vec3d = Vec3d(x / s, y / s, z / s)

    fun addAssign(o: Vec3d) {
        x += o.x; y += o.y; z += o.z
    }

    fun scaleAssign(s: Double) {
        x *= s; y *= s; z *= s
    }

    fun lengthSquared(): Double = x * x + y * y + z * z
    fun length(): Double = sqrt(x * x + y * y + z * z)

    fun norm(): Double {
        val len = length()
        if (len > EPS) {
            x /= len
            y /= len
            z /= len
        }
        return len
    }

    fun normalized(): Vec3d {
        val len = length()
        return if (len > EPS) Vec3d(x / len, y / len, z / len) else Vec3d(0.0, 0.0, 0.0)
    }

    fun copyOf(): Vec3d = Vec3d(x, y, z)
}

operator fun Double.times(v: Vec3d): Vec3d = Vec3d(this * v.x, this * v.y, this * v.z)

fun dot(a: Vec3d, b: Vec3d): Double = a.x * b.x + a.y * b.y + a.z * b.z

fun cross(a: Vec3d, b: Vec3d): Vec3d = Vec3d(
    a.y * b.z - a.z * b.y,
    a.z * b.x - a.x * b.z,
    a.x * b.y - a.y * b.x
)

data class Quat(
    var x: Double = 0.0,
    var y: Double = 0.0,
    var z: Double = 0.0,
    var w: Double = 1.0
) {
    fun copyOf(): Quat = Quat(x, y, z, w)
}

fun dotQuat(a: Quat, b: Quat): Double = a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w

fun multiplyQuaternions(q: Quat, r: Quat): Quat = Quat(
    q.y * r.z - q.z * r.y + r.w * q.x + q.w * r.x,
    q.z * r.x - q.x * r.z + r.w * q.y + q.w * r.y,
    q.x * r.y - q.y * r.x + r.w * q.z + q.w * r.z,
    q.w * r.w - q.x * r.x - q.y * r.y - q.z * r.z
)

fun conjugateQuaternion(q: Quat): Quat = Quat(-q.x, -q.y, -q.z, q.w)

/**
 * Column-major 4x4 matrix matching Extreme Tux Racer's TMatrix<4,4>.
 * Index [col][row] is stored at data[col * 4 + row].
 */
class Mat4d {
    val data = DoubleArray(16)

    init {
        setIdentity()
    }

    operator fun get(col: Int, row: Int): Double = data[col * 4 + row]
    operator fun set(col: Int, row: Int, value: Double) {
        data[col * 4 + row] = value
    }

    fun setIdentity() {
        for (i in 0 until 16) data[i] = 0.0
        data[0] = 1.0
        data[5] = 1.0
        data[10] = 1.0
        data[15] = 1.0
    }

    fun setFrom(other: Mat4d) {
        System.arraycopy(other.data, 0, data, 0, 16)
    }

    fun copyOf(): Mat4d {
        val m = Mat4d()
        System.arraycopy(data, 0, m.data, 0, 16)
        return m
    }

    fun setBasis(w1: Vec3d, w2: Vec3d, w3: Vec3d) {
        setIdentity()
        this[0, 0] = w1.x; this[0, 1] = w1.y; this[0, 2] = w1.z
        this[1, 0] = w2.x; this[1, 1] = w2.y; this[1, 2] = w2.z
        this[2, 0] = w3.x; this[2, 1] = w3.y; this[2, 2] = w3.z
    }

    fun setRotation(angleDeg: Double, axis: Char) {
        val rad = degToRad(angleDeg)
        val s = sin(rad)
        val c = cos(rad)
        setIdentity()
        when (axis) {
            'x' -> {
                this[1, 1] = c
                this[2, 1] = -s
                this[1, 2] = s
                this[2, 2] = c
            }
            'y' -> {
                this[0, 0] = c
                this[2, 0] = s
                this[0, 2] = -s
                this[2, 2] = c
            }
            'z' -> {
                this[0, 0] = c
                this[1, 0] = -s
                this[0, 1] = s
                this[1, 1] = c
            }
        }
    }

    fun setTranslation(x: Double, y: Double, z: Double) {
        setIdentity()
        this[3, 0] = x
        this[3, 1] = y
        this[3, 2] = z
    }

    fun setScaling(x: Double, y: Double, z: Double) {
        setIdentity()
        this[0, 0] = x
        this[1, 1] = y
        this[2, 2] = z
    }

    fun transposed(): Mat4d {
        val r = Mat4d()
        for (c in 0 until 4) {
            for (row in 0 until 4) {
                r[row, c] = this[c, row]
            }
        }
        return r
    }

    operator fun times(r: Mat4d): Mat4d {
        val ret = Mat4d()
        for (row in 0 until 4) {
            for (col in 0 until 4) {
                ret[col, row] =
                    this[0, row] * r[col, 0] +
                    this[1, row] * r[col, 1] +
                    this[2, row] * r[col, 2] +
                    this[3, row] * r[col, 3]
            }
        }
        return ret
    }

    fun toFloatArray(out: FloatArray = FloatArray(16)): FloatArray {
        for (i in 0 until 16) out[i] = data[i].toFloat()
        return out
    }

    companion object {
        fun identity(): Mat4d = Mat4d()

        fun fromBasis(w1: Vec3d, w2: Vec3d, w3: Vec3d): Mat4d {
            val m = Mat4d()
            m.setBasis(w1, w2, w3)
            return m
        }

        fun rotation(angleDeg: Double, axis: Char): Mat4d {
            val m = Mat4d()
            m.setRotation(angleDeg, axis)
            return m
        }

        fun translation(x: Double, y: Double, z: Double): Mat4d {
            val m = Mat4d()
            m.setTranslation(x, y, z)
            return m
        }

        fun scaling(x: Double, y: Double, z: Double): Mat4d {
            val m = Mat4d()
            m.setScaling(x, y, z)
            return m
        }
    }
}

fun projectToPlane(nml: Vec3d, v: Vec3d): Vec3d {
    val d = dot(nml, v)
    return Vec3d(v.x - d * nml.x, v.y - d * nml.y, v.z - d * nml.z)
}

fun transformVector(mat: Mat4d, v: Vec3d): Vec3d = Vec3d(
    v.x * mat[0, 0] + v.y * mat[1, 0] + v.z * mat[2, 0],
    v.x * mat[0, 1] + v.y * mat[1, 1] + v.z * mat[2, 1],
    v.x * mat[0, 2] + v.y * mat[1, 2] + v.z * mat[2, 2]
)

fun transformPoint(mat: Mat4d, p: Vec3d): Vec3d = Vec3d(
    p.x * mat[0, 0] + p.y * mat[1, 0] + p.z * mat[2, 0] + mat[3, 0],
    p.x * mat[0, 1] + p.y * mat[1, 1] + p.z * mat[2, 1] + mat[3, 1],
    p.x * mat[0, 2] + p.y * mat[1, 2] + p.z * mat[2, 2] + mat[3, 2]
)

fun rotateAboutVectorMatrix(u: Vec3d, angleDeg: Double): Mat4d {
    val a = u.x
    val b = u.y
    val c = u.z
    val d = hypot(b, c)
    if (d < EPS) {
        return Mat4d.rotation(if (a < 0) -angleDeg else angleDeg, 'x')
    }

    val rx = Mat4d()
    rx[1, 1] = c / d; rx[2, 1] = -b / d
    rx[1, 2] = b / d; rx[2, 2] = c / d

    val irx = Mat4d()
    irx[1, 1] = c / d; irx[2, 1] = b / d
    irx[1, 2] = -b / d; irx[2, 2] = c / d

    val ry = Mat4d()
    ry[0, 0] = d; ry[2, 0] = -a
    ry[0, 2] = a; ry[2, 2] = d

    val iry = Mat4d()
    iry[0, 0] = d; iry[2, 0] = a
    iry[0, 2] = -a; iry[2, 2] = d

    var mat = Mat4d.rotation(angleDeg, 'z')
    mat = mat * ry
    mat = mat * rx
    mat = iry * mat
    mat = irx * mat
    return mat
}

fun makeMatrixFromQuaternion(q: Quat): Mat4d {
    val mat = Mat4d()
    mat[0, 0] = 1.0 - 2.0 * (q.y * q.y + q.z * q.z)
    mat[1, 0] = 2.0 * (q.x * q.y - q.w * q.z)
    mat[2, 0] = 2.0 * (q.x * q.z + q.w * q.y)

    mat[0, 1] = 2.0 * (q.x * q.y + q.w * q.z)
    mat[1, 1] = 1.0 - 2.0 * (q.x * q.x + q.z * q.z)
    mat[2, 1] = 2.0 * (q.y * q.z - q.w * q.x)

    mat[0, 2] = 2.0 * (q.x * q.z - q.w * q.y)
    mat[1, 2] = 2.0 * (q.y * q.z + q.w * q.x)
    mat[2, 2] = 1.0 - 2.0 * (q.x * q.x + q.y * q.y)

    mat[3, 0] = 0.0; mat[3, 1] = 0.0; mat[3, 2] = 0.0
    mat[0, 3] = 0.0; mat[1, 3] = 0.0; mat[2, 3] = 0.0
    mat[3, 3] = 1.0
    return mat
}

fun makeQuaternionFromMatrix(m: Mat4d): Quat {
    val nxt = intArrayOf(1, 2, 0)
    val tr = m[0, 0] + m[1, 1] + m[2, 2]
    return if (tr > 0.0) {
        val s = sqrt(tr + 1.0)
        val w = 0.5 * s
        val inv = 0.5 / s
        Quat(
            (m[1, 2] - m[2, 1]) * inv,
            (m[2, 0] - m[0, 2]) * inv,
            (m[0, 1] - m[1, 0]) * inv,
            w
        )
    } else {
        var i = 0
        if (m[1, 1] > m[0, 0]) i = 1
        if (m[2, 2] > m[i, i]) i = 2
        val j = nxt[i]
        val k = nxt[j]
        val s = sqrt((m[i, i] - m[j, j] - m[k, k] + 1.0).coerceAtLeast(0.0))
        val q = DoubleArray(4)
        q[i] = s * 0.5
        val inv = if (s != 0.0) 0.5 / s else 0.0
        q[3] = (m[j, k] - m[k, j]) * inv
        q[j] = (m[i, j] + m[j, i]) * inv
        q[k] = (m[i, k] + m[k, i]) * inv
        Quat(q[0], q[1], q[2], q[3])
    }
}

fun makeRotationQuaternion(s: Vec3d, t: Vec3d): Quat {
    val u = cross(s, t)
    val sin2phi = u.norm()
    return if (sin2phi < EPS) {
        Quat(0.0, 0.0, 0.0, 1.0)
    } else {
        val cos2phi = clamp(-1.0, dot(s, t), 1.0)
        val sinphi = sqrt(((1.0 - cos2phi) / 2.0).coerceAtLeast(0.0))
        val cosphi = sqrt(((1.0 + cos2phi) / 2.0).coerceAtLeast(0.0))
        Quat(sinphi * u.x, sinphi * u.y, sinphi * u.z, cosphi)
    }
}

fun interpolateQuaternions(q: Quat, rIn: Quat, t: Double): Quat {
    var r = rIn.copyOf()
    var cosphi = dotQuat(q, r)
    if (cosphi < 0.0) {
        cosphi = -cosphi
        r = Quat(-r.x, -r.y, -r.z, -r.w)
    }
    cosphi = clamp(-1.0, cosphi, 1.0)
    val scale0: Double
    val scale1: Double
    if (1.0 - cosphi > EPS) {
        val phi = acos(cosphi)
        val sinphi = sin(phi)
        scale0 = sin(phi * (1.0 - t)) / sinphi
        scale1 = sin(phi * t) / sinphi
    } else {
        scale0 = 1.0 - t
        scale1 = t
    }
    return Quat(
        scale0 * q.x + scale1 * r.x,
        scale0 * q.y + scale1 * r.y,
        scale0 * q.z + scale1 * r.z,
        scale0 * q.w + scale1 * r.w
    )
}

fun rotateVector(q: Quat, v: Vec3d): Vec3d {
    val p = Quat(v.x, v.y, v.z, 1.0)
    val qs = Quat(-q.x, -q.y, -q.z, q.w)
    val res = multiplyQuaternions(q, multiplyQuaternions(p, qs))
    return Vec3d(res.x, res.y, res.z)
}

data class Plane(var nml: Vec3d = Vec3d(0.0, 1.0, 0.0), var d: Double = 0.0) {
    fun distanceTo(pt: Vec3d): Double = dot(nml, pt) + d
}

data class Polygon(val vertices: IntArray)

class Polyhedron(
    val vertices: MutableList<Vec3d>,
    val polygons: List<Polygon>
) {
    fun copy(): Polyhedron = Polyhedron(
        vertices.mapTo(ArrayList(vertices.size)) { it.copyOf() },
        polygons
    )

    fun transform(mat: Mat4d) {
        for (i in vertices.indices) {
            vertices[i] = transformPoint(mat, vertices[i])
        }
    }
}

private fun makeNormal(p: Polygon, v: List<Vec3d>): Vec3d {
    val v1 = v[p.vertices[1]] - v[p.vertices[0]]
    val v2 = v[p.vertices[p.vertices.size - 1]] - v[p.vertices[0]]
    val normal = cross(v1, v2)
    normal.norm()
    return normal
}

fun intersectPolygon(p: Polygon, v: List<Vec3d>): Boolean {
    val nml = makeNormal(p, v)
    val nuDotProd = dot(nml, nml)
    if (abs(nuDotProd) < EPS) return false

    val d = -dot(nml, v[p.vertices[0]])
    if (abs(d) > 1.0) return false

    val n = p.vertices.size
    for (i in 0 until n) {
        val v0 = v[p.vertices[i]]
        val v1 = v[p.vertices[(i + 1) % n]]
        val edgeVec = v1 - v0
        val edgeLen = edgeVec.norm()
        val t = -dot(v0, edgeVec)
        val distSq = when {
            t < 0.0 -> v0.lengthSquared()
            t > edgeLen -> v1.lengthSquared()
            else -> (v0 + t * edgeVec).lengthSquared()
        }
        if (distSq <= 1.0) return true
    }

    val s = -d / nuDotProd
    val pt = s * nml

    for (i in 0 until n) {
        val v0 = v[p.vertices[i]]
        val v1 = v[p.vertices[(i + 1) % n]]
        val edgeNml = cross(nml, v1 - v0)
        val wec = dot(pt - v0, edgeNml)
        if (wec < 0.0) return false
    }
    return true
}

fun intersectPolyhedron(p: Polyhedron): Boolean {
    for (poly in p.polygons) {
        if (intersectPolygon(poly, p.vertices)) return true
    }
    return false
}

fun linearInterp(x: DoubleArray, y: DoubleArray, value: Double): Double {
    val n = x.size
    val i = when {
        value < x[0] -> 0
        value >= x[n - 1] -> n - 2
        else -> {
            var idx = 0
            while (idx < n - 1 && value >= x[idx + 1]) idx++
            idx.coerceAtMost(n - 2)
        }
    }
    val m = (y[i + 1] - y[i]) / (x[i + 1] - x[i])
    val b = y[i] - m * x[i]
    return m * value + b
}

/**
 * Bogacki-Shampine RK23 adaptive ODE solver matching Extreme Tux Racer's TOdeSolver.
 */
class OdeData {
    val k = DoubleArray(4)
    var initVal: Double = 0.0
    var h: Double = 0.0

    fun init(initial: Double, step: Double) {
        initVal = initial
        h = step
    }

    fun updateEstimate(step: Int, derivative: Double) {
        k[step] = h * derivative
    }

    fun nextValue(step: Int): Double {
        var value = initVal
        for (i in 0 until step) {
            value += COEFF_MAT[i][step] * k[i]
        }
        return value
    }

    fun finalEstimate(): Double {
        var value = initVal
        for (i in 0 until 3) {
            value += COEFF_MAT[i][3] * k[i]
        }
        return value
    }

    fun estimateError(): Double {
        var err = 0.0
        for (i in 0 until 4) {
            err += ERROR_MAT[i] * k[i]
        }
        return abs(err)
    }

    companion object {
        const val NUM_ESTIMATES = 4
        const val TIMESTEP_EXPONENT = 1.0 / 3.0
        private val COEFF_MAT = arrayOf(
            doubleArrayOf(0.0, 1.0 / 2.0, 0.0, 2.0 / 9.0),
            doubleArrayOf(0.0, 0.0, 3.0 / 4.0, 1.0 / 3.0),
            doubleArrayOf(0.0, 0.0, 0.0, 4.0 / 9.0),
            doubleArrayOf(0.0, 0.0, 0.0, 0.0)
        )
        private val ERROR_MAT = doubleArrayOf(-5.0 / 72.0, 1.0 / 12.0, 1.0 / 9.0, -1.0 / 8.0)
    }
}
