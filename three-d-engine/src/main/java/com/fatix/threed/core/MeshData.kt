package com.fatix.threed.core

import kotlin.math.max
import kotlin.math.min

class MeshData(val positions: FloatArray, val normals: FloatArray, val uvs: FloatArray, val indices: IntArray) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3

    val boundsMin: Vec3
    val boundsMax: Vec3

    init {
        require(normals.size == positions.size && uvs.size == vertexCount * 2) { "Mismatched vertex arrays" }
        var mnx = Float.MAX_VALUE; var mny = Float.MAX_VALUE; var mnz = Float.MAX_VALUE
        var mxx = -Float.MAX_VALUE; var mxy = -Float.MAX_VALUE; var mxz = -Float.MAX_VALUE
        for (i in 0 until vertexCount) {
            mnx = min(mnx, positions[i * 3]); mxx = max(mxx, positions[i * 3])
            mny = min(mny, positions[i * 3 + 1]); mxy = max(mxy, positions[i * 3 + 1])
            mnz = min(mnz, positions[i * 3 + 2]); mxz = max(mxz, positions[i * 3 + 2])
        }
        if (vertexCount == 0) { mnx = 0f; mny = 0f; mnz = 0f; mxx = 0f; mxy = 0f; mxz = 0f }
        boundsMin = Vec3(mnx, mny, mnz)
        boundsMax = Vec3(mxx, mxy, mxz)
    }

    val center: Vec3 get() = (boundsMin + boundsMax) * 0.5f
    val radius: Float get() = (boundsMax - boundsMin).length() * 0.5f

    companion object {
        /** Smooth per-vertex normals from triangle geometry. */
        fun computeNormals(pos: FloatArray, idx: IntArray): FloatArray {
            val n = FloatArray(pos.size)
            var t = 0
            while (t + 2 < idx.size) {
                val a = idx[t]; val b = idx[t + 1]; val c = idx[t + 2]
                val pa = Vec3(pos[a * 3], pos[a * 3 + 1], pos[a * 3 + 2])
                val pb = Vec3(pos[b * 3], pos[b * 3 + 1], pos[b * 3 + 2])
                val pc = Vec3(pos[c * 3], pos[c * 3 + 1], pos[c * 3 + 2])
                val f = (pb - pa).cross(pc - pa)
                for (v in intArrayOf(a, b, c)) { n[v * 3] += f.x; n[v * 3 + 1] += f.y; n[v * 3 + 2] += f.z }
                t += 3
            }
            for (i in 0 until pos.size / 3) {
                val v = Vec3(n[i * 3], n[i * 3 + 1], n[i * 3 + 2]).normalized()
                n[i * 3] = v.x; n[i * 3 + 1] = v.y; n[i * 3 + 2] = v.z
            }
            return n
        }

        /** Merges meshes, baking a world matrix into each. */
        fun merge(parts: List<Pair<MeshData, FloatArray>>): MeshData {
            val pos = ArrayList<Float>(); val nor = ArrayList<Float>(); val uv = ArrayList<Float>(); val idx = ArrayList<Int>()
            for ((m, w) in parts) {
                val base = pos.size / 3
                val nm = normalMatrix(w)
                for (i in 0 until m.vertexCount) {
                    val p = Mat4.transformPoint(w, Vec3(m.positions[i * 3], m.positions[i * 3 + 1], m.positions[i * 3 + 2]))
                    val n = Mat4.transformDir(nm, Vec3(m.normals[i * 3], m.normals[i * 3 + 1], m.normals[i * 3 + 2])).normalized()
                    pos.add(p.x); pos.add(p.y); pos.add(p.z)
                    nor.add(n.x); nor.add(n.y); nor.add(n.z)
                    uv.add(m.uvs[i * 2]); uv.add(m.uvs[i * 2 + 1])
                }
                for (i in m.indices) idx.add(base + i)
            }
            return MeshData(pos.toFloatArray(), nor.toFloatArray(), uv.toFloatArray(), idx.toIntArray())
        }

        /** Inverse-transpose of the upper 3x3 (as a 4x4) for transforming normals. */
        fun normalMatrix(w: FloatArray): FloatArray {
            val inv = Mat4.invert(w) ?: return Mat4.identity()
            val o = Mat4.identity()
            for (r in 0 until 3) for (c in 0 until 3) o[c * 4 + r] = inv[r * 4 + c]
            return o
        }
    }
}
