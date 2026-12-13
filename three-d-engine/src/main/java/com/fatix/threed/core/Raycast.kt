package com.fatix.threed.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class Hit(val t: Float, val triangle: Int, val u: Float, val v: Float, val position: Vec3, val normal: Vec3)

object Raycast {
    /** Ray vs mesh. The ray is given in world space, [invWorld] maps world to object space. t is in world ray units. */
    fun mesh(mesh: MeshData, invWorld: FloatArray, origin: Vec3, dir: Vec3): Hit? {
        val o = Mat4.transformPoint(invWorld, origin)
        val d = Mat4.transformDir(invWorld, dir)
        if (!slab(mesh, o, d)) return null
        val p = mesh.positions
        val idx = mesh.indices
        var bestT = Float.MAX_VALUE
        var best = -1
        var bu = 0f
        var bv = 0f
        var t = 0
        while (t + 2 < idx.size) {
            val a = idx[t] * 3; val b = idx[t + 1] * 3; val c = idx[t + 2] * 3
            val e1x = p[b] - p[a]; val e1y = p[b + 1] - p[a + 1]; val e1z = p[b + 2] - p[a + 2]
            val e2x = p[c] - p[a]; val e2y = p[c + 1] - p[a + 1]; val e2z = p[c + 2] - p[a + 2]
            val px = d.y * e2z - d.z * e2y; val py = d.z * e2x - d.x * e2z; val pz = d.x * e2y - d.y * e2x
            val det = e1x * px + e1y * py + e1z * pz
            if (abs(det) > 1e-12f) {
                val inv = 1f / det
                val tx = o.x - p[a]; val ty = o.y - p[a + 1]; val tz = o.z - p[a + 2]
                val u = (tx * px + ty * py + tz * pz) * inv
                if (u in 0f..1f) {
                    val qx = ty * e1z - tz * e1y; val qy = tz * e1x - tx * e1z; val qz = tx * e1y - ty * e1x
                    val v = (d.x * qx + d.y * qy + d.z * qz) * inv
                    if (v >= 0f && u + v <= 1f) {
                        val tt = (e2x * qx + e2y * qy + e2z * qz) * inv
                        if (tt > 1e-5f && tt < bestT) { bestT = tt; best = t / 3; bu = u; bv = v }
                    }
                }
            }
            t += 3
        }
        if (best < 0) return null
        val i0 = idx[best * 3]; val i1 = idx[best * 3 + 1]; val i2 = idx[best * 3 + 2]
        val w0 = 1f - bu - bv
        val uvs = mesh.uvs
        val uu = uvs[i0 * 2] * w0 + uvs[i1 * 2] * bu + uvs[i2 * 2] * bv
        val vv = uvs[i0 * 2 + 1] * w0 + uvs[i1 * 2 + 1] * bu + uvs[i2 * 2 + 1] * bv
        val pos = origin + dir * bestT
        val n = mesh.normals
        val nrm = Vec3(
            n[i0 * 3] * w0 + n[i1 * 3] * bu + n[i2 * 3] * bv,
            n[i0 * 3 + 1] * w0 + n[i1 * 3 + 1] * bu + n[i2 * 3 + 1] * bv,
            n[i0 * 3 + 2] * w0 + n[i1 * 3 + 2] * bu + n[i2 * 3 + 2] * bv
        )
        return Hit(bestT, best, uu, vv, pos, nrm.normalized())
    }

    private fun slab(m: MeshData, o: Vec3, d: Vec3): Boolean {
        var tmin = -Float.MAX_VALUE
        var tmax = Float.MAX_VALUE
        val mn = floatArrayOf(m.boundsMin.x, m.boundsMin.y, m.boundsMin.z)
        val mx = floatArrayOf(m.boundsMax.x, m.boundsMax.y, m.boundsMax.z)
        val oo = floatArrayOf(o.x, o.y, o.z)
        val dd = floatArrayOf(d.x, d.y, d.z)
        for (i in 0..2) {
            if (abs(dd[i]) < 1e-12f) {
                if (oo[i] < mn[i] - 1e-4f || oo[i] > mx[i] + 1e-4f) return false
            } else {
                var t1 = (mn[i] - 1e-4f - oo[i]) / dd[i]
                var t2 = (mx[i] + 1e-4f - oo[i]) / dd[i]
                if (t1 > t2) { val s = t1; t1 = t2; t2 = s }
                tmin = max(tmin, t1); tmax = min(tmax, t2)
                if (tmin > tmax) return false
            }
        }
        return tmax >= 0f
    }
}
