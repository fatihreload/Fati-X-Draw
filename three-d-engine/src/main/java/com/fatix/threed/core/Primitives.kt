package com.fatix.threed.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class PrimitiveKind(val label: String) {
    CUBE("Cube"), SPHERE("Sphere"), CYLINDER("Cylinder"), CONE("Cone"), PLANE("Plane"), TORUS("Torus")
}

/** Procedural meshes. Every primitive has unique, non-overlapping UVs so it can be painted. */
object Primitives {
    private class B {
        val p = ArrayList<Float>(); val n = ArrayList<Float>(); val t = ArrayList<Float>(); val i = ArrayList<Int>()
        fun v(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, u: Float, v: Float): Int {
            p.add(x); p.add(y); p.add(z); n.add(nx); n.add(ny); n.add(nz); t.add(u); t.add(v)
            return p.size / 3 - 1
        }
        fun tri(a: Int, b: Int, c: Int) { i.add(a); i.add(b); i.add(c) }
        fun build() = MeshData(p.toFloatArray(), n.toFloatArray(), t.toFloatArray(), i.toIntArray())
    }

    fun create(kind: PrimitiveKind): MeshData = when (kind) {
        PrimitiveKind.CUBE -> cube()
        PrimitiveKind.SPHERE -> sphere()
        PrimitiveKind.CYLINDER -> cylinder()
        PrimitiveKind.CONE -> cone()
        PrimitiveKind.PLANE -> plane()
        PrimitiveKind.TORUS -> torus()
    }

    /** Unit cube centred at the origin, faces laid out in a 3x2 UV atlas. */
    fun cube(): MeshData {
        val b = B()
        // face: normal, u axis, v axis (right-handed so that u x v = normal)
        val faces = listOf(
            Triple(Vec3(0f, 0f, 1f), Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f)),
            Triple(Vec3(0f, 0f, -1f), Vec3(-1f, 0f, 0f), Vec3(0f, 1f, 0f)),
            Triple(Vec3(1f, 0f, 0f), Vec3(0f, 0f, -1f), Vec3(0f, 1f, 0f)),
            Triple(Vec3(-1f, 0f, 0f), Vec3(0f, 0f, 1f), Vec3(0f, 1f, 0f)),
            Triple(Vec3(0f, 1f, 0f), Vec3(1f, 0f, 0f), Vec3(0f, 0f, -1f)),
            Triple(Vec3(0f, -1f, 0f), Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f))
        )
        for ((fi, f) in faces.withIndex()) {
            val (n, ua, va) = f
            val cu = (fi % 3) / 3f
            val cv = (fi / 3) / 2f
            val corners = arrayOf(floatArrayOf(-1f, -1f), floatArrayOf(1f, -1f), floatArrayOf(1f, 1f), floatArrayOf(-1f, 1f))
            val ids = IntArray(4)
            for ((k, c) in corners.withIndex()) {
                val pos = n * 0.5f + ua * (c[0] * 0.5f) + va * (c[1] * 0.5f)
                val u = cu + (c[0] * 0.5f + 0.5f) / 3f
                val v = cv + (1f - (c[1] * 0.5f + 0.5f)) / 2f
                ids[k] = b.v(pos.x, pos.y, pos.z, n.x, n.y, n.z, u, v)
            }
            b.tri(ids[0], ids[1], ids[2]); b.tri(ids[0], ids[2], ids[3])
        }
        return b.build()
    }

    fun sphere(segments: Int = 40, rings: Int = 20): MeshData {
        val b = B()
        for (r in 0..rings) {
            val v = r.toFloat() / rings
            val phi = PI * v
            for (s in 0..segments) {
                val u = s.toFloat() / segments
                val th = 2 * PI * u
                val x = (sin(phi) * cos(th)).toFloat(); val y = cos(phi).toFloat(); val z = (sin(phi) * sin(th)).toFloat()
                b.v(x * 0.5f, y * 0.5f, z * 0.5f, x, y, z, u, v)
            }
        }
        val w = segments + 1
        for (r in 0 until rings) for (s in 0 until segments) {
            val a = r * w + s; val c = a + w
            b.tri(a, a + 1, c); b.tri(a + 1, c + 1, c)
        }
        return b.build()
    }

    private fun disc(b: B, y: Float, ny: Float, cu: Float, cv: Float, ru: Float, rv: Float, segments: Int, radius: Float) {
        val center = b.v(0f, y, 0f, 0f, ny, 0f, cu, cv)
        val first = b.p.size / 3
        for (s in 0..segments) {
            val th = 2 * PI * s / segments
            val c = cos(th).toFloat(); val sn = sin(th).toFloat()
            b.v(c * radius, y, sn * radius, 0f, ny, 0f, cu + c * ru, cv + sn * rv)
        }
        for (s in 0 until segments) {
            if (ny > 0) b.tri(center, first + s + 1, first + s) else b.tri(center, first + s, first + s + 1)
        }
    }

    fun cylinder(segments: Int = 40): MeshData {
        val b = B()
        for (row in 0..1) {
            val y = if (row == 0) 0.5f else -0.5f
            for (s in 0..segments) {
                val u = s.toFloat() / segments
                val th = 2 * PI * u
                val c = cos(th).toFloat(); val sn = sin(th).toFloat()
                b.v(c * 0.5f, y, sn * 0.5f, c, 0f, sn, u, row * 0.55f)
            }
        }
        val w = segments + 1
        for (s in 0 until segments) { val a = s; val c = a + w; b.tri(a, a + 1, c); b.tri(a + 1, c + 1, c) }
        disc(b, 0.5f, 1f, 0.25f, 0.78f, 0.2f, 0.2f, segments, 0.5f)
        disc(b, -0.5f, -1f, 0.75f, 0.78f, 0.2f, 0.2f, segments, 0.5f)
        return b.build()
    }

    fun cone(segments: Int = 40): MeshData {
        val b = B()
        for (s in 0..segments) {
            val u = s.toFloat() / segments
            val th = 2 * PI * u
            val c = cos(th).toFloat(); val sn = sin(th).toFloat()
            val ny = 0.5f / sqrt(1.25f)
            val nl = 1f / sqrt(1.25f)
            b.v(0f, 0.5f, 0f, c * nl, ny, sn * nl, u, 0f)
            b.v(c * 0.5f, -0.5f, sn * 0.5f, c * nl, ny, sn * nl, u, 0.55f)
        }
        for (s in 0 until segments) {
            val a = s * 2
            b.tri(a, a + 3, a + 1)
        }
        disc(b, -0.5f, -1f, 0.5f, 0.78f, 0.2f, 0.2f, segments, 0.5f)
        return b.build()
    }

    fun plane(): MeshData {
        val b = B()
        val a = b.v(-0.5f, 0f, -0.5f, 0f, 1f, 0f, 0f, 0f)
        val c = b.v(0.5f, 0f, -0.5f, 0f, 1f, 0f, 1f, 0f)
        val d = b.v(0.5f, 0f, 0.5f, 0f, 1f, 0f, 1f, 1f)
        val e = b.v(-0.5f, 0f, 0.5f, 0f, 1f, 0f, 0f, 1f)
        b.tri(a, e, d); b.tri(a, d, c)
        return b.build()
    }

    fun torus(major: Float = 0.35f, minor: Float = 0.15f, segs: Int = 40, sides: Int = 20): MeshData {
        val b = B()
        for (i in 0..segs) {
            val u = i.toFloat() / segs
            val th = 2 * PI * u
            val ct = cos(th).toFloat(); val st = sin(th).toFloat()
            for (j in 0..sides) {
                val v = j.toFloat() / sides
                val ph = 2 * PI * v
                val cp = cos(ph).toFloat(); val sp = sin(ph).toFloat()
                val x = (major + minor * cp) * ct
                val y = minor * sp
                val z = (major + minor * cp) * st
                b.v(x, y, z, cp * ct, sp, cp * st, u, v)
            }
        }
        val w = sides + 1
        for (i in 0 until segs) for (j in 0 until sides) {
            val a = i * w + j; val c = a + w
            b.tri(a, a + 1, c); b.tri(a + 1, c + 1, c)
        }
        return b.build()
    }
}
