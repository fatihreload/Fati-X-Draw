package com.fatix.threed

import com.fatix.threed.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CoreTest {
    private fun near(a: Float, b: Float, e: Float = 1e-3f) = abs(a - b) <= e

    @Test fun primitivesAreWoundOutwardAndUvsInRange() {
        for (k in PrimitiveKind.values()) {
            val m = Primitives.create(k)
            assertTrue("${k.name} has triangles", m.triangleCount > 0)
            assertTrue(m.indices.all { it in 0 until m.vertexCount })
            assertTrue("${k.name} uv range", m.uvs.all { it >= -0.001f && it <= 1.001f })
            var bad = 0
            for (t in 0 until m.triangleCount) {
                val a = m.indices[t * 3]; val b = m.indices[t * 3 + 1]; val c = m.indices[t * 3 + 2]
                fun p(i: Int) = Vec3(m.positions[i * 3], m.positions[i * 3 + 1], m.positions[i * 3 + 2])
                val n = (p(b) - p(a)).cross(p(c) - p(a))
                if (n.length() < 1e-9f) continue
                val vn = Vec3(m.normals[a * 3], m.normals[a * 3 + 1], m.normals[a * 3 + 2])
                if (n.normalized().dot(vn) < 0f) bad++
            }
            assertEquals("${k.name} inward-facing triangles", 0, bad)
        }
    }

    @Test fun eulerRoundTrip() {
        val e = Vec3(20f, -35f, 70f)
        val back = Mat4.toEuler(Mat4.euler(e))
        assertTrue(near(e.x, back.x, 0.01f) && near(e.y, back.y, 0.01f) && near(e.z, back.z, 0.01f))
    }

    @Test fun invertMultipliesToIdentity() {
        val m = Mat4.compose(Vec3(1f, 2f, 3f), Vec3(10f, 20f, 30f), Vec3(2f, 1f, 0.5f))
        val inv = Mat4.invert(m)!!
        val id = Mat4.mul(m, inv)
        for (i in 0 until 16) assertTrue(near(id[i], Mat4.identity()[i], 1e-4f))
    }

    @Test fun quaternionRoundTrip() {
        val r = Mat4.euler(Vec3(15f, 40f, -80f))
        val r2 = Mat4.fromQuat(Mat4.toQuat(r))
        for (i in 0 until 16) assertTrue(near(r[i], r2[i], 1e-4f))
    }

    @Test fun rayHitsSphereAndCubeFront() {
        val inv = Mat4.invert(Mat4.compose(Vec3(0f, 0f, 0f), Vec3(0f, 0f, 0f), Vec3(2f, 2f, 2f)))!!
        val h = Raycast.mesh(Primitives.sphere(), inv, Vec3(0f, 0f, 5f), Vec3(0f, 0f, -1f))!!
        assertTrue("sphere radius 1 -> t=4", near(h.t, 4f, 0.02f))
        val hc = Raycast.mesh(Primitives.cube(), Mat4.identity(), Vec3(0f, 0.1f, 3f), Vec3(0f, 0f, -1f))!!
        assertTrue(near(hc.t, 2.5f, 1e-3f))
        assertTrue(hc.u in 0f..1f && hc.v in 0f..1f)
        assertTrue(Raycast.mesh(Primitives.cube(), Mat4.identity(), Vec3(5f, 5f, 3f), Vec3(0f, 0f, -1f)) == null)
    }

    @Test fun objRoundTripKeepsGeometry() {
        val mesh = Primitives.cube()
        val txt = ObjIO.write(listOf(ExportObject("Box", mesh, Vec3(1f, 0f, 0f), Vec3(0f, 0f, 0f), Vec3(1f, 1f, 1f), floatArrayOf(1f, 1f, 1f, 1f), 0f, 0.5f, null)))
        val back = ObjIO.parse(txt).mesh
        assertEquals(mesh.triangleCount, back.triangleCount)
        assertTrue(near(back.boundsMin.x, 0.5f) && near(back.boundsMax.x, 1.5f))
        // v is flipped on write and again on read
        assertTrue(near(back.uvs[1], mesh.uvs[1]))
    }

    @Test fun objTriangulatesQuads() {
        val m = ObjIO.parse("v 0 0 0\nv 1 0 0\nv 1 1 0\nv 0 1 0\nf 1 2 3 4\n").mesh
        assertEquals(2, m.triangleCount)
        assertTrue(near(m.normals[2], 1f))
    }

    @Test fun glbRoundTripBakesNodeTransform() {
        val mesh = Primitives.sphere(16, 8)
        val png = byteArrayOf(1, 2, 3, 4, 5)
        val bytes = GlbIO.write(listOf(
            ExportObject("A", mesh, Vec3(3f, 0f, 0f), Vec3(0f, 90f, 0f), Vec3(2f, 2f, 2f), floatArrayOf(0.5f, 0.25f, 1f, 1f), 0.3f, 0.7f, png),
            ExportObject("B", Primitives.cube(), Vec3(0f, 0f, 0f), Vec3(0f, 0f, 0f), Vec3(1f, 1f, 1f), floatArrayOf(1f, 1f, 1f, 1f), 0f, 1f, null)
        ))
        val back = GlbIO.read(bytes)
        assertEquals(mesh.triangleCount + Primitives.cube().triangleCount, back.mesh.triangleCount)
        assertTrue(near(back.baseColor!![0], 0.5f))
        assertTrue(back.textureBytes!!.contentEquals(png))
        assertTrue("sphere moved to x=3, radius 1", near(back.mesh.boundsMax.x, 4f, 0.01f))
    }

    @Test fun jsonParses() {
        @Suppress("UNCHECKED_CAST")
        val m = Json.parse("{\"a\":[1,2.5,{\"b\":\"x\\ny\"}],\"c\":true,\"d\":null}") as Map<String, Any?>
        assertEquals(true, m["c"])
        assertEquals(null, m["d"])
        assertEquals(3, (m["a"] as List<*>).size)
    }
}

class SceneTest {
    @Test fun rayThroughCentreHitsTarget() {
        val cam = OrbitCamera()
        cam.target = Vec3(0f, 0f, 0f); cam.yaw = 0f; cam.pitch = 0f; cam.distance = 5f
        val (o, d) = cam.ray(0f, 0f, 1.5f)
        assertTrue(abs(o.z - 5f) < 1e-3f && d.z < -0.999f)
        val hit = Raycast.mesh(Primitives.sphere(), Mat4.identity(), o, d)!!
        assertTrue(abs(hit.t - 4.5f) < 0.02f)
    }

    @Test fun panMovesTargetOppositeToDrag() {
        val cam = OrbitCamera()
        cam.target = Vec3(0f, 0f, 0f); cam.yaw = 0f; cam.pitch = 0f
        cam.pan(100f, 0f, 1000f)
        assertTrue(cam.target.x < 0f)
    }

    @Test fun tangentFramePointsAlongNormal() {
        val out = ShortArray(4)
        TangentFrame.pack(0f, 0f, 1f, out, 0)
        val q = floatArrayOf(out[0] / 32767f, out[1] / 32767f, out[2] / 32767f, out[3] / 32767f)
        val m = Mat4.fromQuat(q)
        assertTrue(abs(m[10] - 1f) < 1e-3f)
        assertTrue(out[3] > 0)
    }
}
