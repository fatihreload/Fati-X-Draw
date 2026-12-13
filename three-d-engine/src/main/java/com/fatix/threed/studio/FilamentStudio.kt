package com.fatix.threed.studio

import com.fatix.threed.core.Lighting
import com.fatix.threed.core.Mat4
import com.fatix.threed.core.MeshData
import com.fatix.threed.core.OrbitCamera
import com.fatix.threed.core.Primitives
import com.fatix.threed.core.SceneObject
import com.fatix.threed.core.TangentFrame
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.Colors
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.IndexBuffer
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Renderer
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Owns the Filament engine and everything drawn with it. Contains no Android UI types so it can be
 * driven from any surface; the surface object is passed to [createSwapChain] as an opaque handle.
 */
class FilamentStudio(materialData: ByteBuffer, private val callbackHandler: Any?) {
    companion object {
        init { Filament.init() }
        const val NEAR = 0.05
        const val FAR = 300.0
    }

    private class GpuObject(
        val entity: Int, val vb: VertexBuffer, val ib: IndexBuffer, val mi: MaterialInstance,
        var texture: Texture, val texW: Int, val texH: Int
    ) { var uploading = false }

    val engine: Engine = Engine.create()
    private val renderer: Renderer = engine.createRenderer()
    private val scene: Scene = engine.createScene()
    private val view: View = engine.createView()
    private val cameraEntity = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val material: Material
    private val sampler = TextureSampler(TextureSampler.MinFilter.LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT)
    private val sunEntity = EntityManager.get().create()
    private var skybox: Skybox? = null
    private var ibl: IndirectLight? = null
    private val iblTextures = ArrayList<Texture>()
    private var swapChain: SwapChain? = null
    private val objects = HashMap<Int, GpuObject>()
    private var ground: GpuObject? = null
    private var groundInScene = false
    private var vpW = 1
    private var vpH = 1
    private var destroyed = false

    init {
        material = Material.Builder().payload(materialData, materialData.remaining()).build(engine)
        view.camera = camera
        view.scene = scene
        view.antiAliasing = View.AntiAliasing.FXAA
        view.setShadowingEnabled(true)
        buildEnvironment()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1f, 0.97f, 0.9f).intensity(100000f).direction(0f, -1f, -0.3f).castShadows(true)
            .build(engine, sunEntity)
        scene.addEntity(sunEntity)
        buildGround()
    }

    // ------------------------------------------------------------ surface / frame
    fun createSwapChain(surface: Any) {
        swapChain?.let { engine.destroySwapChain(it) }
        swapChain = engine.createSwapChain(surface)
    }

    fun destroySwapChain() {
        swapChain?.let { engine.destroySwapChain(it); engine.flushAndWait() }
        swapChain = null
    }

    fun attachDisplay(attach: (Renderer) -> Unit) = attach(renderer)

    fun resize(w: Int, h: Int) {
        vpW = max(1, w); vpH = max(1, h)
        view.viewport = Viewport(0, 0, vpW, vpH)
    }

    val aspect: Double get() = vpW.toDouble() / vpH.toDouble()
    val width: Int get() = vpW
    val height: Int get() = vpH

    fun setCamera(cam: OrbitCamera) {
        val e = cam.eye()
        camera.lookAt(e.x.toDouble(), e.y.toDouble(), e.z.toDouble(), cam.target.x.toDouble(), cam.target.y.toDouble(), cam.target.z.toDouble(), 0.0, 1.0, 0.0)
        camera.setProjection(cam.fov.toDouble(), aspect, NEAR, FAR, Camera.Fov.VERTICAL)
    }

    /** Renders one frame. If [capture] is set the frame is also read back as RGBA (bottom-up rows). */
    fun render(frameTimeNanos: Long, capture: ((ByteBuffer, Int, Int) -> Unit)?): Boolean {
        val sc = swapChain ?: return false
        if (!renderer.beginFrame(sc, frameTimeNanos)) return false
        renderer.render(view)
        if (capture != null) {
            val w = vpW; val h = vpH
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            val pbd = Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.UBYTE, 1, 0, 0, 0, callbackHandler, Runnable { capture(buf, w, h) })
            renderer.readPixels(0, 0, w, h, pbd)
        }
        renderer.endFrame()
        return true
    }

    // ------------------------------------------------------------ lighting / background
    fun applyLighting(l: Lighting) {
        val lm = engine.lightManager
        val inst = lm.getInstance(sunEntity)
        val d = l.direction()
        lm.setDirection(inst, d.x, d.y, d.z)
        lm.setIntensity(inst, l.sunIntensity)
        ibl?.intensity = l.ambient
        view.setShadowingEnabled(l.shadows)
        skybox?.let { scene.skybox = null; engine.destroySkybox(it) }
        val c = l.background
        val sb = Skybox.Builder().color(
            srgbToLinear(((c shr 16) and 0xFF) / 255f), srgbToLinear(((c shr 8) and 0xFF) / 255f), srgbToLinear((c and 0xFF) / 255f), 1f
        ).build(engine)
        skybox = sb
        scene.skybox = sb
        ground?.let { g ->
            if (l.ground && !groundInScene) { scene.addEntity(g.entity); groundInScene = true }
            if (!l.ground && groundInScene) { scene.removeEntity(g.entity); groundInScene = false }
        }
    }

    private fun srgbToLinear(c: Float) = if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()

    // ------------------------------------------------------------ scene objects
    fun hasObject(id: Int) = objects.containsKey(id)

    fun addObject(o: SceneObject, texW: Int, texH: Int, pixels: ByteBuffer) {
        if (objects.containsKey(o.id)) return
        objects[o.id] = createGpu(o.mesh, texW, texH, pixels, true)
        o.textureDirty = false
    }

    fun removeObject(id: Int) {
        val g = objects.remove(id) ?: return
        destroyGpu(g)
    }

    fun objectIds(): Set<Int> = objects.keys.toSet()

    fun updateObject(o: SceneObject, selected: Boolean, highlight: Boolean) {
        val g = objects[o.id] ?: return
        val tm = engine.transformManager
        tm.setTransform(tm.getInstance(g.entity), o.world())
        if (o.visible) { if (!scene.hasEntity(g.entity)) scene.addEntity(g.entity) }
        else if (scene.hasEntity(g.entity)) scene.removeEntity(g.entity)
        val c = o.color
        g.mi.setParameter("baseColor", Colors.RgbaType.SRGB, ((c shr 16) and 0xFF) / 255f, ((c shr 8) and 0xFF) / 255f, (c and 0xFF) / 255f, 1f)
        g.mi.setParameter("metallic", o.metallic)
        g.mi.setParameter("roughness", o.roughness)
        if (selected && highlight) g.mi.setParameter("emissive", 0.07f, 0.035f, 0.16f)
        else g.mi.setParameter("emissive", 0f, 0f, 0f)
    }

    fun setHighlight(o: SceneObject, selected: Boolean, highlight: Boolean) = updateObject(o, selected, highlight)

    /** Uploads the whole texture. [done] runs (on the callback handler) once the GPU copy is finished with the buffer. */
    fun uploadTexture(id: Int, pixels: ByteBuffer, done: Runnable): Boolean {
        val g = objects[id] ?: return false
        if (g.uploading) return false
        g.uploading = true
        val pbd = Texture.PixelBufferDescriptor(pixels, Texture.Format.RGBA, Texture.Type.UBYTE, 1, 0, 0, 0, callbackHandler, Runnable {
            g.uploading = false
            done.run()
        })
        g.texture.setImage(engine, 0, pbd)
        return true
    }

    // ------------------------------------------------------------ geometry
    private fun directFloats(a: FloatArray): ByteBuffer {
        val b = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder())
        b.asFloatBuffer().put(a)
        return b
    }

    private fun createGpu(mesh: MeshData, texW: Int, texH: Int, pixels: ByteBuffer, castShadow: Boolean): GpuObject {
        val n = mesh.vertexCount
        val tangents = ShortArray(n * 4)
        for (i in 0 until n) TangentFrame.pack(mesh.normals[i * 3], mesh.normals[i * 3 + 1], mesh.normals[i * 3 + 2], tangents, i * 4)
        val tb = ByteBuffer.allocateDirect(tangents.size * 2).order(ByteOrder.nativeOrder())
        tb.asShortBuffer().put(tangents)

        val vb = VertexBuffer.Builder()
            .vertexCount(n)
            .bufferCount(3)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 1, VertexBuffer.AttributeType.SHORT4, 0, 8)
            .normalized(VertexBuffer.VertexAttribute.TANGENTS)
            .attribute(VertexBuffer.VertexAttribute.UV0, 2, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        vb.setBufferAt(engine, 0, directFloats(mesh.positions))
        vb.setBufferAt(engine, 1, tb)
        vb.setBufferAt(engine, 2, directFloats(mesh.uvs))

        val ib = IndexBuffer.Builder().indexCount(mesh.indices.size).bufferType(IndexBuffer.Builder.IndexType.UINT).build(engine)
        val ibuf = ByteBuffer.allocateDirect(mesh.indices.size * 4).order(ByteOrder.nativeOrder())
        ibuf.asIntBuffer().put(mesh.indices)
        ib.setBuffer(engine, ibuf)

        val tex = Texture.Builder().width(texW).height(texH).levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.SRGB8_A8).build(engine)
        tex.setImage(engine, 0, Texture.PixelBufferDescriptor(pixels, Texture.Format.RGBA, Texture.Type.UBYTE))

        val mi = material.createInstance()
        mi.setParameter("albedoMap", tex, sampler)
        mi.setParameter("baseColor", 1f, 1f, 1f, 1f)
        mi.setParameter("metallic", 0f)
        mi.setParameter("roughness", 0.5f)
        mi.setParameter("emissive", 0f, 0f, 0f)

        val entity = EntityManager.get().create()
        val c = mesh.center
        val half = (mesh.boundsMax - mesh.boundsMin) * 0.5f
        RenderableManager.Builder(1)
            .boundingBox(Box(c.x, c.y, c.z, max(half.x, 1e-3f), max(half.y, 1e-3f), max(half.z, 1e-3f)))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib)
            .material(0, mi)
            .castShadows(castShadow)
            .receiveShadows(true)
            .build(engine, entity)
        engine.transformManager.create(entity)
        scene.addEntity(entity)
        return GpuObject(entity, vb, ib, mi, tex, texW, texH)
    }

    private fun destroyGpu(g: GpuObject) {
        scene.removeEntity(g.entity)
        engine.renderableManager.destroy(g.entity)
        engine.transformManager.destroy(g.entity)
        engine.destroyEntity(g.entity)
        EntityManager.get().destroy(g.entity)
        engine.destroyMaterialInstance(g.mi)
        engine.destroyVertexBuffer(g.vb)
        engine.destroyIndexBuffer(g.ib)
        engine.destroyTexture(g.texture)
    }

    private fun buildGround() {
        val plane = Primitives.plane()
        val scaled = MeshData(
            FloatArray(plane.positions.size) { plane.positions[it] * 40f }, plane.normals,
            FloatArray(plane.uvs.size) { plane.uvs[it] * 40f }, plane.indices
        )
        val size = 128
        val px = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder())
        for (y in 0 until size) for (x in 0 until size) {
            val line = x < 2 || y < 2
            val v = if (line) 150 else 205
            px.put(v.toByte()).put(v.toByte()).put((v + 6).coerceAtMost(255).toByte()).put(0xFF.toByte())
        }
        px.flip()
        val g = createGpu(scaled, size, size, px, false)
        // the ground uses mipmaps so distant grid lines do not shimmer
        engine.destroyTexture(g.texture)
        val tex = Texture.Builder().width(size).height(size).levels(7)
            .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.SRGB8_A8).build(engine)
        px.rewind()
        tex.setImage(engine, 0, Texture.PixelBufferDescriptor(px, Texture.Format.RGBA, Texture.Type.UBYTE))
        tex.generateMipmaps(engine)
        val ms = TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT)
        g.mi.setParameter("albedoMap", tex, ms)
        g.mi.setParameter("roughness", 0.9f)
        ground = GpuObject(g.entity, g.vb, g.ib, g.mi, tex, size, size)
        groundInScene = true
    }

    // ------------------------------------------------------------ environment (generated, no asset files)
    private fun envColor(dx: Float, dy: Float, dz: Float, blur: Float): FloatArray {
        val sky = floatArrayOf(0.45f, 0.62f, 0.95f)
        val hor = floatArrayOf(0.95f, 0.95f, 0.97f)
        val gnd = floatArrayOf(0.32f, 0.31f, 0.33f)
        val out = FloatArray(3)
        if (dy >= 0f) {
            val t = min(1f, sqrt(dy))
            for (i in 0..2) out[i] = hor[i] + (sky[i] - hor[i]) * t
        } else {
            val t = min(1f, sqrt(-dy) * 1.5f)
            for (i in 0..2) out[i] = hor[i] + (gnd[i] - hor[i]) * t
        }
        // soft box light up and to the side
        val lx = 0.45f; val ly = 0.75f; val lz = 0.48f
        val ll = sqrt(lx * lx + ly * ly + lz * lz)
        val cosA = (dx * lx + dy * ly + dz * lz) / ll
        val width = 0.04f + blur * 0.5f
        val boost = 5f * exp(-(1f - cosA) / width) * (0.25f / (0.25f + blur))
        for (i in 0..2) out[i] += boost
        return out
    }

    private fun faceDir(face: Int, s: Float, t: Float): FloatArray {
        val v = when (face) {
            0 -> floatArrayOf(1f, -t, -s)
            1 -> floatArrayOf(-1f, -t, s)
            2 -> floatArrayOf(s, 1f, t)
            3 -> floatArrayOf(s, -1f, -t)
            4 -> floatArrayOf(s, -t, 1f)
            else -> floatArrayOf(-s, -t, -1f)
        }
        val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        return floatArrayOf(v[0] / l, v[1] / l, v[2] / l)
    }

    private fun cubemap(size: Int, levels: Int, fill: (face: Int, s: Float, t: Float, level: Int) -> FloatArray): Texture {
        val tex = Texture.Builder().width(size).height(size).levels(levels)
            .sampler(Texture.Sampler.SAMPLER_CUBEMAP).format(Texture.InternalFormat.R11F_G11F_B10F).build(engine)
        for (level in 0 until levels) {
            val n = max(1, size shr level)
            val faceBytes = n * n * 3 * 4
            val buf = ByteBuffer.allocateDirect(faceBytes * 6).order(ByteOrder.nativeOrder())
            val fb = buf.asFloatBuffer()
            for (face in 0 until 6) for (j in 0 until n) for (i in 0 until n) {
                val s = 2f * (i + 0.5f) / n - 1f
                val t = 2f * (j + 0.5f) / n - 1f
                val c = fill(face, s, t, level)
                fb.put(c[0]).put(c[1]).put(c[2])
            }
            val offsets = IntArray(6) { it * faceBytes }
            tex.setImage(engine, level, Texture.PixelBufferDescriptor(buf, Texture.Format.RGB, Texture.Type.FLOAT), offsets)
        }
        return tex
    }

    private fun buildEnvironment() {
        val levels = 6
        val refl = cubemap(32, levels) { face, s, t, level ->
            val d = faceDir(face, s, t)
            envColor(d[0], d[1], d[2], level / (levels - 1f))
        }
        // cosine-convolved irradiance from a fibonacci sphere of samples
        val samples = 600
        val dirs = Array(samples) { k ->
            val y = 1f - 2f * (k + 0.5f) / samples
            val r = sqrt(max(0f, 1f - y * y))
            val phi = (PI * (3.0 - sqrt(5.0)) * k).toFloat()
            floatArrayOf(cos(phi) * r, y, sin(phi) * r)
        }
        val radiance = Array(samples) { envColor(dirs[it][0], dirs[it][1], dirs[it][2], 0.6f) }
        val irr = cubemap(8, 1) { face, s, t, _ ->
            val n = faceDir(face, s, t)
            val acc = FloatArray(3)
            for (k in 0 until samples) {
                val c = max(0f, n[0] * dirs[k][0] + n[1] * dirs[k][1] + n[2] * dirs[k][2])
                for (i in 0..2) acc[i] += radiance[k][i] * c
            }
            for (i in 0..2) acc[i] = acc[i] * 4f / samples
            acc
        }
        iblTextures.add(refl); iblTextures.add(irr)
        val light = IndirectLight.Builder().reflections(refl).irradiance(irr).intensity(30000f).build(engine)
        ibl = light
        scene.indirectLight = light
    }

    // ------------------------------------------------------------ teardown
    fun destroy() {
        if (destroyed) return
        destroyed = true
        destroySwapChain()
        for (g in objects.values) destroyGpu(g)
        objects.clear()
        ground?.let { destroyGpu(it) }
        ground = null
        scene.removeEntity(sunEntity)
        engine.lightManager.destroy(sunEntity)
        engine.destroyEntity(sunEntity)
        EntityManager.get().destroy(sunEntity)
        skybox?.let { scene.skybox = null; engine.destroySkybox(it) }
        scene.indirectLight = null
        ibl?.let { engine.destroyIndirectLight(it) }
        iblTextures.forEach { engine.destroyTexture(it) }
        engine.destroyMaterial(material)
        engine.destroyCameraComponent(cameraEntity)
        engine.destroyEntity(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroyRenderer(renderer)
        engine.destroy()
    }
}
