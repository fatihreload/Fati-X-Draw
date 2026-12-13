package com.fatix.threed.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A model read from a file: merged geometry plus the first material's colour/texture (if any). */
class ImportedModel(val mesh: MeshData, val baseColor: FloatArray?, val textureBytes: ByteArray?, val name: String)

/** Writable description of one scene object for export. */
class ExportObject(
    val name: String, val mesh: MeshData, val position: Vec3, val rotation: Vec3, val scale: Vec3,
    val baseColor: FloatArray, val metallic: Float, val roughness: Float, val textureBytes: ByteArray?
)

object ObjIO {
    fun parse(text: String, name: String = "Model"): ImportedModel {
        val pos = ArrayList<Float>(); val tex = ArrayList<Float>(); val nor = ArrayList<Float>()
        val op = ArrayList<Float>(); val on = ArrayList<Float>(); val ot = ArrayList<Float>(); val oi = ArrayList<Int>()
        val cache = HashMap<Triple<Int, Int, Int>, Int>()
        var hasNormals = true
        fun resolve(i: Int, size: Int) = if (i < 0) size + i else i - 1
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line[0] == '#') continue
            val t = line.split(Regex("\\s+"))
            when (t[0]) {
                "v" -> { pos.add(t[1].toFloat()); pos.add(t[2].toFloat()); pos.add(t[3].toFloat()) }
                "vt" -> { tex.add(t[1].toFloat()); tex.add(1f - (t.getOrNull(2)?.toFloat() ?: 0f)) }
                "vn" -> { nor.add(t[1].toFloat()); nor.add(t[2].toFloat()); nor.add(t[3].toFloat()) }
                "f" -> {
                    val corners = IntArray(t.size - 1)
                    for (k in 1 until t.size) {
                        val parts = t[k].split("/")
                        val vi = resolve(parts[0].toInt(), pos.size / 3)
                        val ti = if (parts.size > 1 && parts[1].isNotEmpty()) resolve(parts[1].toInt(), tex.size / 2) else -1
                        val ni = if (parts.size > 2 && parts[2].isNotEmpty()) resolve(parts[2].toInt(), nor.size / 3) else -1
                        if (ni < 0) hasNormals = false
                        corners[k - 1] = cache.getOrPut(Triple(vi, ti, ni)) {
                            op.add(pos[vi * 3]); op.add(pos[vi * 3 + 1]); op.add(pos[vi * 3 + 2])
                            if (ti >= 0) { ot.add(tex[ti * 2]); ot.add(tex[ti * 2 + 1]) } else { ot.add(0f); ot.add(0f) }
                            if (ni >= 0) { on.add(nor[ni * 3]); on.add(nor[ni * 3 + 1]); on.add(nor[ni * 3 + 2]) } else { on.add(0f); on.add(0f); on.add(0f) }
                            op.size / 3 - 1
                        }
                    }
                    for (k in 1 until corners.size - 1) { oi.add(corners[0]); oi.add(corners[k]); oi.add(corners[k + 1]) }
                }
            }
        }
        require(oi.isNotEmpty()) { "The OBJ file contains no faces" }
        val p = op.toFloatArray(); val idx = oi.toIntArray()
        val n = if (hasNormals) on.toFloatArray() else MeshData.computeNormals(p, idx)
        return ImportedModel(MeshData(p, n, ot.toFloatArray(), idx), null, null, name)
    }

    fun write(objects: List<ExportObject>): String {
        val sb = StringBuilder("# Fati-X Draw export\n")
        var vBase = 1; var tBase = 1; var nBase = 1
        for (o in objects) {
            val w = Mat4.compose(o.position, o.rotation, o.scale)
            val nm = MeshData.normalMatrix(w)
            sb.append("o ").append(o.name.replace(' ', '_')).append('\n')
            val m = o.mesh
            for (i in 0 until m.vertexCount) {
                val p = Mat4.transformPoint(w, Vec3(m.positions[i * 3], m.positions[i * 3 + 1], m.positions[i * 3 + 2]))
                sb.append("v ").append(p.x).append(' ').append(p.y).append(' ').append(p.z).append('\n')
            }
            for (i in 0 until m.vertexCount) sb.append("vt ").append(m.uvs[i * 2]).append(' ').append(1f - m.uvs[i * 2 + 1]).append('\n')
            for (i in 0 until m.vertexCount) {
                val n = Mat4.transformDir(nm, Vec3(m.normals[i * 3], m.normals[i * 3 + 1], m.normals[i * 3 + 2])).normalized()
                sb.append("vn ").append(n.x).append(' ').append(n.y).append(' ').append(n.z).append('\n')
            }
            var t = 0
            while (t + 2 < m.indices.size) {
                sb.append("f")
                for (k in 0..2) {
                    sb.append(' ')
                    val vi = m.indices[t + k]
                    sb.append(vBase + vi).append('/').append(tBase + vi).append('/').append(nBase + vi)
                }
                sb.append('\n')
                t += 3
            }
            vBase += m.vertexCount; tBase += m.vertexCount; nBase += m.vertexCount
        }
        return sb.toString()
    }
}

object GlbIO {
    private const val MAGIC = 0x46546C67
    private const val JSON_CHUNK = 0x4E4F534A
    private const val BIN_CHUNK = 0x004E4942

    // ---------------------------------------------------------------- reading
    @Suppress("UNCHECKED_CAST")
    fun read(data: ByteArray, name: String = "Model"): ImportedModel {
        val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        require(data.size >= 20 && bb.getInt(0) == MAGIC) { "Not a GLB file" }
        var off = 12
        var json: String? = null
        var bin: ByteBuffer? = null
        while (off + 8 <= data.size) {
            val len = bb.getInt(off); val type = bb.getInt(off + 4)
            if (type == JSON_CHUNK) json = String(data, off + 8, len, Charsets.UTF_8)
            else if (type == BIN_CHUNK) bin = ByteBuffer.wrap(data, off + 8, len).slice().order(ByteOrder.LITTLE_ENDIAN)
            off += 8 + ((len + 3) and 3.inv())
        }
        require(json != null) { "GLB has no JSON chunk" }
        val root = Json.parse(json) as Map<String, Any?>
        val accessors = root["accessors"] as? List<Map<String, Any?>> ?: emptyList()
        val views = root["bufferViews"] as? List<Map<String, Any?>> ?: emptyList()
        val meshes = root["meshes"] as? List<Map<String, Any?>> ?: emptyList()
        val nodes = root["nodes"] as? List<Map<String, Any?>> ?: emptyList()
        val materials = root["materials"] as? List<Map<String, Any?>> ?: emptyList()
        val textures = root["textures"] as? List<Map<String, Any?>> ?: emptyList()
        val images = root["images"] as? List<Map<String, Any?>> ?: emptyList()
        val binBuf = bin ?: throw IllegalArgumentException("GLB has no binary chunk")

        fun num(m: Map<String, Any?>, k: String, d: Int = 0) = (m[k] as? Double)?.toInt() ?: d

        fun readAccessor(i: Int): FloatArray {
            val a = accessors[i]
            val count = num(a, "count")
            val comps = when (a["type"] as String) { "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; else -> throw IllegalArgumentException("Unsupported accessor type") }
            val ct = num(a, "componentType")
            val size = when (ct) { 5126, 5125 -> 4; 5123 -> 2; 5121 -> 1; 5122 -> 2; 5120 -> 1; else -> throw IllegalArgumentException("Unsupported component type $ct") }
            val bvIdx = a["bufferView"] as? Double ?: throw IllegalArgumentException("Sparse or empty accessors are not supported")
            val bv = views[bvIdx.toInt()]
            val base = num(bv, "byteOffset") + num(a, "byteOffset")
            val stride = num(bv, "byteStride").let { if (it == 0) size * comps else it }
            val normalized = a["normalized"] == true
            val out = FloatArray(count * comps)
            for (e in 0 until count) for (c in 0 until comps) {
                val p = base + e * stride + c * size
                val v: Float = when (ct) {
                    5126 -> binBuf.getFloat(p)
                    5125 -> (binBuf.getInt(p).toLong() and 0xFFFFFFFFL).toFloat()
                    5123 -> (binBuf.getShort(p).toInt() and 0xFFFF).toFloat().let { if (normalized) it / 65535f else it }
                    5121 -> (binBuf.get(p).toInt() and 0xFF).toFloat().let { if (normalized) it / 255f else it }
                    5122 -> binBuf.getShort(p).toFloat()
                    else -> binBuf.get(p).toFloat()
                }
                out[e * comps + c] = v
            }
            return out
        }

        fun local(n: Map<String, Any?>): FloatArray {
            (n["matrix"] as? List<Double>)?.let { return FloatArray(16) { i -> it[i].toFloat() } }
            val t = (n["translation"] as? List<Double>)?.map { it.toFloat() } ?: listOf(0f, 0f, 0f)
            val r = (n["rotation"] as? List<Double>)?.map { it.toFloat() } ?: listOf(0f, 0f, 0f, 1f)
            val s = (n["scale"] as? List<Double>)?.map { it.toFloat() } ?: listOf(1f, 1f, 1f)
            return Mat4.mul(Mat4.translation(Vec3(t[0], t[1], t[2])), Mat4.mul(Mat4.fromQuat(r.toFloatArray()), Mat4.scale(Vec3(s[0], s[1], s[2]))))
        }

        val parts = ArrayList<Pair<MeshData, FloatArray>>()
        var firstMaterial = -1
        fun visit(ni: Int, parent: FloatArray, depth: Int) {
            if (depth > 64) return
            val n = nodes[ni]
            val w = Mat4.mul(parent, local(n))
            (n["mesh"] as? Double)?.let { mi ->
                for (prim in meshes[mi.toInt()]["primitives"] as List<Map<String, Any?>>) {
                    if (num(prim, "mode", 4) != 4) continue
                    val attrs = prim["attributes"] as Map<String, Any?>
                    val pos = readAccessor((attrs["POSITION"] as Double).toInt())
                    val count = pos.size / 3
                    val idx: IntArray = (prim["indices"] as? Double)?.let { ai -> readAccessor(ai.toInt()).map { it.toInt() }.toIntArray() }
                        ?: IntArray(count) { it }
                    val uv = (attrs["TEXCOORD_0"] as? Double)?.let { readAccessor(it.toInt()) } ?: FloatArray(count * 2)
                    val nor = (attrs["NORMAL"] as? Double)?.let { readAccessor(it.toInt()) } ?: MeshData.computeNormals(pos, idx)
                    parts.add(MeshData(pos, nor, uv, idx) to w)
                    if (firstMaterial < 0) firstMaterial = num(prim, "material", -1)
                }
            }
            (n["children"] as? List<Double>)?.forEach { visit(it.toInt(), w, depth + 1) }
        }
        val sceneIdx = num(root, "scene", 0)
        val scenes = root["scenes"] as? List<Map<String, Any?>>
        val roots: List<Int> = scenes?.getOrNull(sceneIdx)?.get("nodes").let { n -> (n as? List<Double>)?.map { it.toInt() } }
            ?: nodes.indices.toList()
        for (r in roots) visit(r, Mat4.identity(), 0)
        require(parts.isNotEmpty()) { "The GLB contains no triangle meshes" }

        var color: FloatArray? = null
        var texBytes: ByteArray? = null
        if (firstMaterial in materials.indices) {
            val pbr = materials[firstMaterial]["pbrMetallicRoughness"] as? Map<String, Any?>
            (pbr?.get("baseColorFactor") as? List<Double>)?.let { color = FloatArray(4) { i -> it[i].toFloat() } }
            val ti = ((pbr?.get("baseColorTexture") as? Map<String, Any?>)?.get("index") as? Double)?.toInt()
            val src = ti?.let { (textures.getOrNull(it)?.get("source") as? Double)?.toInt() }
            val iv = src?.let { (images.getOrNull(it)?.get("bufferView") as? Double)?.toInt() }
            if (iv != null) {
                val bv = views[iv]
                val o = num(bv, "byteOffset"); val l = num(bv, "byteLength")
                texBytes = ByteArray(l).also { binBuf.position(o); binBuf.get(it); binBuf.position(0) }
            }
        }
        return ImportedModel(MeshData.merge(parts), color, texBytes, name)
    }

    // ---------------------------------------------------------------- writing
    fun write(objects: List<ExportObject>): ByteArray {
        val bin = ByteArrayOutputStream()
        val views = ArrayList<String>()
        val accessors = ArrayList<String>()
        val meshesJ = ArrayList<String>(); val nodesJ = ArrayList<String>(); val matsJ = ArrayList<String>()
        val texJ = ArrayList<String>(); val imgJ = ArrayList<String>()

        fun pad() { while (bin.size() % 4 != 0) bin.write(0) }
        fun f(v: Float) = if (v.isNaN() || v.isInfinite()) "0" else v.toString()
        fun addView(bytes: ByteArray, target: Int?): Int {
            pad()
            val off = bin.size()
            bin.write(bytes)
            views.add("{\"buffer\":0,\"byteOffset\":$off,\"byteLength\":${bytes.size}" + (if (target != null) ",\"target\":$target" else "") + "}")
            return views.size - 1
        }
        fun floats(a: FloatArray): ByteArray {
            val b = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (x in a) b.putFloat(x)
            return b.array()
        }

        for ((oi, o) in objects.withIndex()) {
            val m = o.mesh
            val pv = addView(floats(m.positions), 34962)
            accessors.add("{\"bufferView\":$pv,\"componentType\":5126,\"count\":${m.vertexCount},\"type\":\"VEC3\",\"min\":[${f(m.boundsMin.x)},${f(m.boundsMin.y)},${f(m.boundsMin.z)}],\"max\":[${f(m.boundsMax.x)},${f(m.boundsMax.y)},${f(m.boundsMax.z)}]}")
            val pa = accessors.size - 1
            val nv = addView(floats(m.normals), 34962)
            accessors.add("{\"bufferView\":$nv,\"componentType\":5126,\"count\":${m.vertexCount},\"type\":\"VEC3\"}")
            val na = accessors.size - 1
            val uv = addView(floats(m.uvs), 34962)
            accessors.add("{\"bufferView\":$uv,\"componentType\":5126,\"count\":${m.vertexCount},\"type\":\"VEC2\"}")
            val ua = accessors.size - 1
            val ib = ByteBuffer.allocate(m.indices.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (i in m.indices) ib.putInt(i)
            val iv = addView(ib.array(), 34963)
            accessors.add("{\"bufferView\":$iv,\"componentType\":5125,\"count\":${m.indices.size},\"type\":\"SCALAR\"}")
            val ia = accessors.size - 1

            var texPart = ""
            if (o.textureBytes != null) {
                val tv = addView(o.textureBytes, null)
                imgJ.add("{\"bufferView\":$tv,\"mimeType\":\"image/png\"}")
                texJ.add("{\"source\":${imgJ.size - 1}}")
                texPart = ",\"baseColorTexture\":{\"index\":${texJ.size - 1}}"
            }
            val c = o.baseColor
            matsJ.add("{\"name\":${Json.quote(o.name)},\"doubleSided\":true,\"pbrMetallicRoughness\":{\"baseColorFactor\":[${f(c[0])},${f(c[1])},${f(c[2])},${f(c[3])}],\"metallicFactor\":${f(o.metallic)},\"roughnessFactor\":${f(o.roughness)}$texPart}}")
            meshesJ.add("{\"name\":${Json.quote(o.name)},\"primitives\":[{\"attributes\":{\"POSITION\":$pa,\"NORMAL\":$na,\"TEXCOORD_0\":$ua},\"indices\":$ia,\"material\":${matsJ.size - 1},\"mode\":4}]}")
            val q = Mat4.toQuat(Mat4.euler(o.rotation))
            nodesJ.add("{\"name\":${Json.quote(o.name)},\"mesh\":${meshesJ.size - 1},\"translation\":[${f(o.position.x)},${f(o.position.y)},${f(o.position.z)}],\"rotation\":[${f(q[0])},${f(q[1])},${f(q[2])},${f(q[3])}],\"scale\":[${f(o.scale.x)},${f(o.scale.y)},${f(o.scale.z)}]}")
            if (oi < 0) break
        }
        pad()
        val sb = StringBuilder("{\"asset\":{\"version\":\"2.0\",\"generator\":\"Fati-X Draw\"},\"scene\":0,")
        sb.append("\"scenes\":[{\"nodes\":[").append(nodesJ.indices.joinToString(",")).append("]}],")
        sb.append("\"nodes\":[").append(nodesJ.joinToString(",")).append("],")
        sb.append("\"meshes\":[").append(meshesJ.joinToString(",")).append("],")
        sb.append("\"materials\":[").append(matsJ.joinToString(",")).append("],")
        if (texJ.isNotEmpty()) {
            sb.append("\"textures\":[").append(texJ.joinToString(",")).append("],")
            sb.append("\"images\":[").append(imgJ.joinToString(",")).append("],")
        }
        sb.append("\"accessors\":[").append(accessors.joinToString(",")).append("],")
        sb.append("\"bufferViews\":[").append(views.joinToString(",")).append("],")
        sb.append("\"buffers\":[{\"byteLength\":${bin.size()}}]}")
        var jsonBytes = sb.toString().toByteArray(Charsets.UTF_8)
        val jpad = (4 - jsonBytes.size % 4) % 4
        jsonBytes += ByteArray(jpad) { 0x20 }
        val binBytes = bin.toByteArray()
        val total = 12 + 8 + jsonBytes.size + 8 + binBytes.size
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(MAGIC).putInt(2).putInt(total)
        out.putInt(jsonBytes.size).putInt(JSON_CHUNK).put(jsonBytes)
        out.putInt(binBytes.size).putInt(BIN_CHUNK).put(binBytes)
        return out.array()
    }
}
