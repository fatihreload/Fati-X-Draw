package com.fatix.threed.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

class SceneObject(val id: Int, var name: String, val mesh: MeshData) {
    var position = Vec3(0f, 0f, 0f)
    var rotation = Vec3(0f, 0f, 0f)
    var scale = Vec3(1f, 1f, 1f)
    var color = 0xFFFFFFFF.toInt()
    var metallic = 0f
    var roughness = 0.5f
    var visible = true

    /** Platform paint texture (an Android Bitmap); kept opaque here so this file stays platform independent. */
    var texture: Any? = null
    var hasTexture = false
    var textureDirty = true

    fun world(): FloatArray = Mat4.compose(position, rotation, scale)
}

class Lighting {
    var sunIntensity = 100000f
    var sunAzimuth = 40f
    var sunElevation = 50f
    var ambient = 30000f
    var shadows = true
    var ground = true
    var background = 0xFF2B2838.toInt()

    /** Direction the sun light travels (from the sun towards the scene). */
    fun direction(): Vec3 {
        val az = Math.toRadians(sunAzimuth.toDouble())
        val el = Math.toRadians(sunElevation.toDouble())
        return Vec3(
            (-cos(el) * sin(az)).toFloat(), (-sin(el)).toFloat(), (-cos(el) * cos(az)).toFloat()
        )
    }
}

class OrbitCamera {
    var target = Vec3(0f, 0.5f, 0f)
    var yaw = 35f
    var pitch = 22f
    var distance = 4.5f
    var fov = 45f

    fun eye(): Vec3 {
        val y = Math.toRadians(yaw.toDouble()); val p = Math.toRadians(pitch.toDouble())
        return target + Vec3(
            (cos(p) * sin(y)).toFloat(), sin(p).toFloat(), (cos(p) * cos(y)).toFloat()
        ) * distance
    }

    fun forward(): Vec3 = (target - eye()).normalized()
    fun right(): Vec3 = forward().cross(Vec3(0f, 1f, 0f)).normalized()
    fun up(): Vec3 = right().cross(forward()).normalized()

    fun orbit(dxPx: Float, dyPx: Float) {
        yaw -= dxPx * 0.4f
        pitch = (pitch + dyPx * 0.4f).coerceIn(-89f, 89f)
    }

    fun pan(dxPx: Float, dyPx: Float, viewHeightPx: Float) {
        val s = 2f * distance * tan(Math.toRadians(fov / 2.0)).toFloat() / max(1f, viewHeightPx)
        target = target - right() * (dxPx * s) + up() * (dyPx * s)
    }

    fun zoom(factor: Float) { distance = (distance / factor).coerceIn(0.3f, 80f) }

    fun frame(center: Vec3, radius: Float) {
        target = center
        distance = (max(radius, 0.2f) / sin(Math.toRadians(fov / 2.0)).toFloat() * 1.15f).coerceIn(0.5f, 80f)
    }

    /** World-space ray through normalized device coordinates (x right, y up, both -1..1). */
    fun ray(ndcX: Float, ndcY: Float, aspect: Float): Pair<Vec3, Vec3> {
        val t = tan(Math.toRadians(fov / 2.0)).toFloat()
        val f = forward(); val r = right(); val u = up()
        val d = (f + r * (ndcX * t * aspect) + u * (ndcY * t)).normalized()
        return eye() to d
    }

    /** World units per screen pixel at the given depth along the view direction. */
    fun unitsPerPixel(depth: Float, viewHeightPx: Float): Float =
        2f * depth * tan(Math.toRadians(fov / 2.0)).toFloat() / max(1f, viewHeightPx)
}

object TangentFrame {
    /** Packs a tangent frame (quaternion, SNORM16 x4) for a vertex normal. */
    fun pack(nx: Float, ny: Float, nz: Float, out: ShortArray, o: Int) {
        val n = Vec3(nx, ny, nz).normalized()
        val helper = if (abs(n.y) < 0.99f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
        val t = helper.cross(n).normalized()
        val b = n.cross(t)
        val m = Mat4.identity()
        m[0] = t.x; m[1] = t.y; m[2] = t.z
        m[4] = b.x; m[5] = b.y; m[6] = b.z
        m[8] = n.x; m[9] = n.y; m[10] = n.z
        var q = Mat4.toQuat(m)
        if (q[3] < 0f) q = floatArrayOf(-q[0], -q[1], -q[2], -q[3])
        val len = kotlin.math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
        for (i in 0..3) out[o + i] = (q[i] / len * 32767f).toInt().coerceIn(-32767, 32767).toShort()
        if (out[o + 3] <= 0) out[o + 3] = 1
    }
}
