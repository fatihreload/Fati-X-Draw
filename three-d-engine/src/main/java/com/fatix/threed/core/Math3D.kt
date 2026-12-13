package com.fatix.threed.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(dot(this))
    fun normalized(): Vec3 { val l = length(); return if (l < 1e-9f) Vec3(0f, 1f, 0f) else Vec3(x / l, y / l, z / l) }
}

/** 4x4 matrices are column-major FloatArray(16): element (row r, col c) is m[c * 4 + r]. */
object Mat4 {
    fun identity() = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)

    fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val o = FloatArray(16)
        for (c in 0 until 4) for (r in 0 until 4) {
            var s = 0f
            for (k in 0 until 4) s += a[k * 4 + r] * b[c * 4 + k]
            o[c * 4 + r] = s
        }
        return o
    }

    fun translation(t: Vec3): FloatArray { val m = identity(); m[12] = t.x; m[13] = t.y; m[14] = t.z; return m }

    fun scale(s: Vec3): FloatArray { val m = identity(); m[0] = s.x; m[5] = s.y; m[10] = s.z; return m }

    fun rotX(deg: Float): FloatArray {
        val a = Math.toRadians(deg.toDouble()); val c = cos(a).toFloat(); val s = sin(a).toFloat()
        val m = identity(); m[5] = c; m[6] = s; m[9] = -s; m[10] = c; return m
    }

    fun rotY(deg: Float): FloatArray {
        val a = Math.toRadians(deg.toDouble()); val c = cos(a).toFloat(); val s = sin(a).toFloat()
        val m = identity(); m[0] = c; m[2] = -s; m[8] = s; m[10] = c; return m
    }

    fun rotZ(deg: Float): FloatArray {
        val a = Math.toRadians(deg.toDouble()); val c = cos(a).toFloat(); val s = sin(a).toFloat()
        val m = identity(); m[0] = c; m[1] = s; m[4] = -s; m[5] = c; return m
    }

    /** R = Rz * Ry * Rx (degrees). */
    fun euler(deg: Vec3): FloatArray = mul(rotZ(deg.z), mul(rotY(deg.y), rotX(deg.x)))

    /** Extracts Euler angles (degrees) from a rotation matrix built as Rz*Ry*Rx. */
    fun toEuler(m: FloatArray): Vec3 {
        fun e(r: Int, c: Int) = m[c * 4 + r]
        val sb = (-e(2, 0)).coerceIn(-1f, 1f)
        val beta = asin(sb.toDouble())
        val alpha: Double
        val gamma: Double
        if (abs(sb) < 0.99999f) {
            alpha = atan2(e(2, 1).toDouble(), e(2, 2).toDouble())
            gamma = atan2(e(1, 0).toDouble(), e(0, 0).toDouble())
        } else {
            alpha = 0.0
            gamma = atan2(-e(0, 1).toDouble(), e(1, 1).toDouble())
        }
        val k = 180.0 / PI
        return Vec3((alpha * k).toFloat(), (beta * k).toFloat(), (gamma * k).toFloat())
    }

    fun compose(pos: Vec3, rotDeg: Vec3, scl: Vec3): FloatArray =
        mul(translation(pos), mul(euler(rotDeg), scale(scl)))

    fun transformPoint(m: FloatArray, p: Vec3) = Vec3(
        m[0] * p.x + m[4] * p.y + m[8] * p.z + m[12],
        m[1] * p.x + m[5] * p.y + m[9] * p.z + m[13],
        m[2] * p.x + m[6] * p.y + m[10] * p.z + m[14]
    )

    fun transformDir(m: FloatArray, p: Vec3) = Vec3(
        m[0] * p.x + m[4] * p.y + m[8] * p.z,
        m[1] * p.x + m[5] * p.y + m[9] * p.z,
        m[2] * p.x + m[6] * p.y + m[10] * p.z
    )

    /** General 4x4 inverse; returns null if singular. */
    fun invert(m: FloatArray): FloatArray? {
        val inv = DoubleArray(16)
        val a = DoubleArray(16) { m[it].toDouble() }
        inv[0] = a[5] * a[10] * a[15] - a[5] * a[11] * a[14] - a[9] * a[6] * a[15] + a[9] * a[7] * a[14] + a[13] * a[6] * a[11] - a[13] * a[7] * a[10]
        inv[4] = -a[4] * a[10] * a[15] + a[4] * a[11] * a[14] + a[8] * a[6] * a[15] - a[8] * a[7] * a[14] - a[12] * a[6] * a[11] + a[12] * a[7] * a[10]
        inv[8] = a[4] * a[9] * a[15] - a[4] * a[11] * a[13] - a[8] * a[5] * a[15] + a[8] * a[7] * a[13] + a[12] * a[5] * a[11] - a[12] * a[7] * a[9]
        inv[12] = -a[4] * a[9] * a[14] + a[4] * a[10] * a[13] + a[8] * a[5] * a[14] - a[8] * a[6] * a[13] - a[12] * a[5] * a[10] + a[12] * a[6] * a[9]
        inv[1] = -a[1] * a[10] * a[15] + a[1] * a[11] * a[14] + a[9] * a[2] * a[15] - a[9] * a[3] * a[14] - a[13] * a[2] * a[11] + a[13] * a[3] * a[10]
        inv[5] = a[0] * a[10] * a[15] - a[0] * a[11] * a[14] - a[8] * a[2] * a[15] + a[8] * a[3] * a[14] + a[12] * a[2] * a[11] - a[12] * a[3] * a[10]
        inv[9] = -a[0] * a[9] * a[15] + a[0] * a[11] * a[13] + a[8] * a[1] * a[15] - a[8] * a[3] * a[13] - a[12] * a[1] * a[11] + a[12] * a[3] * a[9]
        inv[13] = a[0] * a[9] * a[14] - a[0] * a[10] * a[13] - a[8] * a[1] * a[14] + a[8] * a[2] * a[13] + a[12] * a[1] * a[10] - a[12] * a[2] * a[9]
        inv[2] = a[1] * a[6] * a[15] - a[1] * a[7] * a[14] - a[5] * a[2] * a[15] + a[5] * a[3] * a[14] + a[13] * a[2] * a[7] - a[13] * a[3] * a[6]
        inv[6] = -a[0] * a[6] * a[15] + a[0] * a[7] * a[14] + a[4] * a[2] * a[15] - a[4] * a[3] * a[14] - a[12] * a[2] * a[7] + a[12] * a[3] * a[6]
        inv[10] = a[0] * a[5] * a[15] - a[0] * a[7] * a[13] - a[4] * a[1] * a[15] + a[4] * a[3] * a[13] + a[12] * a[1] * a[7] - a[12] * a[3] * a[5]
        inv[14] = -a[0] * a[5] * a[14] + a[0] * a[6] * a[13] + a[4] * a[1] * a[14] - a[4] * a[2] * a[13] - a[12] * a[1] * a[6] + a[12] * a[2] * a[5]
        inv[3] = -a[1] * a[6] * a[11] + a[1] * a[7] * a[10] + a[5] * a[2] * a[11] - a[5] * a[3] * a[10] - a[9] * a[2] * a[7] + a[9] * a[3] * a[6]
        inv[7] = a[0] * a[6] * a[11] - a[0] * a[7] * a[10] - a[4] * a[2] * a[11] + a[4] * a[3] * a[10] + a[8] * a[2] * a[7] - a[8] * a[3] * a[6]
        inv[11] = -a[0] * a[5] * a[11] + a[0] * a[7] * a[9] + a[4] * a[1] * a[11] - a[4] * a[3] * a[9] - a[8] * a[1] * a[7] + a[8] * a[3] * a[5]
        inv[15] = a[0] * a[5] * a[10] - a[0] * a[6] * a[9] - a[4] * a[1] * a[10] + a[4] * a[2] * a[9] + a[8] * a[1] * a[6] - a[8] * a[2] * a[5]
        val det = a[0] * inv[0] + a[1] * inv[4] + a[2] * inv[8] + a[3] * inv[12]
        if (abs(det) < 1e-12) return null
        return FloatArray(16) { (inv[it] / det).toFloat() }
    }

    /** Quaternion (x, y, z, w) from the rotation part of [m] (columns must be orthonormal, no scale). */
    fun toQuat(m: FloatArray): FloatArray {
        fun e(r: Int, c: Int) = m[c * 4 + r].toDouble()
        val tr = e(0, 0) + e(1, 1) + e(2, 2)
        val x: Double; val y: Double; val z: Double; val w: Double
        if (tr > 0) {
            val s = sqrt(tr + 1.0) * 2
            w = 0.25 * s; x = (e(2, 1) - e(1, 2)) / s; y = (e(0, 2) - e(2, 0)) / s; z = (e(1, 0) - e(0, 1)) / s
        } else if (e(0, 0) > e(1, 1) && e(0, 0) > e(2, 2)) {
            val s = sqrt(1.0 + e(0, 0) - e(1, 1) - e(2, 2)) * 2
            w = (e(2, 1) - e(1, 2)) / s; x = 0.25 * s; y = (e(0, 1) + e(1, 0)) / s; z = (e(0, 2) + e(2, 0)) / s
        } else if (e(1, 1) > e(2, 2)) {
            val s = sqrt(1.0 + e(1, 1) - e(0, 0) - e(2, 2)) * 2
            w = (e(0, 2) - e(2, 0)) / s; x = (e(0, 1) + e(1, 0)) / s; y = 0.25 * s; z = (e(1, 2) + e(2, 1)) / s
        } else {
            val s = sqrt(1.0 + e(2, 2) - e(0, 0) - e(1, 1)) * 2
            w = (e(1, 0) - e(0, 1)) / s; x = (e(0, 2) + e(2, 0)) / s; y = (e(1, 2) + e(2, 1)) / s; z = 0.25 * s
        }
        return floatArrayOf(x.toFloat(), y.toFloat(), z.toFloat(), w.toFloat())
    }

    /** Rotation matrix (column-major 4x4) from quaternion x,y,z,w. */
    fun fromQuat(q: FloatArray): FloatArray {
        val x = q[0]; val y = q[1]; val z = q[2]; val w = q[3]
        val m = identity()
        m[0] = 1 - 2 * (y * y + z * z); m[1] = 2 * (x * y + z * w); m[2] = 2 * (x * z - y * w)
        m[4] = 2 * (x * y - z * w); m[5] = 1 - 2 * (x * x + z * z); m[6] = 2 * (y * z + x * w)
        m[8] = 2 * (x * z + y * w); m[9] = 2 * (y * z - x * w); m[10] = 1 - 2 * (x * x + y * y)
        return m
    }

    fun axisAngle(axis: Vec3, deg: Float): FloatArray {
        val a = axis.normalized()
        val r = Math.toRadians(deg.toDouble())
        val c = cos(r).toFloat(); val s = sin(r).toFloat(); val t = 1 - c
        val m = identity()
        m[0] = t * a.x * a.x + c; m[4] = t * a.x * a.y - s * a.z; m[8] = t * a.x * a.z + s * a.y
        m[1] = t * a.x * a.y + s * a.z; m[5] = t * a.y * a.y + c; m[9] = t * a.y * a.z - s * a.x
        m[2] = t * a.x * a.z - s * a.y; m[6] = t * a.y * a.z + s * a.x; m[10] = t * a.z * a.z + c
        return m
    }
}
