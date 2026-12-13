package com.fatix.threed.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.fatix.brush.BrushEngine
import com.fatix.brush.BrushPresets
import com.fatix.brush.BrushSettings
import com.fatix.brush.BrushType
import com.fatix.brush.SymmetryMode
import com.fatix.threed.core.ExportObject
import com.fatix.threed.core.Hit
import com.fatix.threed.core.ImportedModel
import com.fatix.threed.core.Lighting
import com.fatix.threed.core.Mat4
import com.fatix.threed.core.MeshData
import com.fatix.threed.core.OrbitCamera
import com.fatix.threed.core.PrimitiveKind
import com.fatix.threed.core.Primitives
import com.fatix.threed.core.Raycast
import com.fatix.threed.core.SceneObject
import com.fatix.threed.core.Vec3
import java.io.ByteArrayOutputStream
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class Tool3D { ORBIT, MOVE, ROTATE, SCALE, PAINT }

/** Everything the 3D studio edits. Lives outside the GL view so the scene survives switching back to 2D. */
class StudioModel {
    companion object { const val TEX = 1024 }

    val objects = ArrayList<SceneObject>()
    var selectedId = -1
        private set
    val lighting = Lighting()
    val camera = OrbitCamera()
    var tool = Tool3D.ORBIT
    var paintBrush: BrushSettings = BrushPresets.default(BrushType.MARKER).copy(size = 24f, color = 0xFFE53935.toInt())
    private val listeners = ArrayList<() -> Unit>()
    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    var lightingDirty = true
    var version = 0
        private set
    private var nextId = 1

    fun selected(): SceneObject? = objects.firstOrNull { it.id == selectedId }
    private fun touch() { version++; listeners.toList().forEach { it() } }

    fun select(id: Int) { if (selectedId != id) { selectedId = id; touch() } }

    // ------------------------------------------------------------------ undo / redo
    private data class ObjState(
        val obj: SceneObject, val name: String, val pos: Vec3, val rot: Vec3, val scl: Vec3,
        val color: Int, val metallic: Float, val roughness: Float, val visible: Boolean, val hasTexture: Boolean
    )
    private data class Snap(val states: List<ObjState>, val sel: Int)

    private interface Act { val bytes: Long; fun undo(m: StudioModel); fun redo(m: StudioModel) }

    private class SceneAct(val before: Snap, val after: Snap) : Act {
        override val bytes = 256L
        override fun undo(m: StudioModel) = m.restore(before)
        override fun redo(m: StudioModel) = m.restore(after)
    }

    private class PaintAct(val obj: SceneObject, val rect: Rect, var patch: Bitmap) : Act {
        override val bytes = patch.byteCount.toLong()
        private val src = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
        private fun swap() {
            val bmp = obj.texture as? Bitmap ?: return
            val cur = crop(bmp, rect)
            Canvas(bmp).drawBitmap(patch, rect.left.toFloat(), rect.top.toFloat(), src)
            patch = cur
            obj.textureDirty = true
        }
        override fun undo(m: StudioModel) = swap()
        override fun redo(m: StudioModel) = swap()
    }

    private val undoStack = ArrayDeque<Act>()
    private val redoStack = ArrayDeque<Act>()
    private var bytes = 0L
    private var pending: Snap? = null

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    private fun snap() = Snap(
        objects.map { ObjState(it, it.name, it.position, it.rotation, it.scale, it.color, it.metallic, it.roughness, it.visible, it.hasTexture) },
        selectedId
    )

    private fun restore(s: Snap) {
        objects.clear()
        for (st in s.states) {
            val o = st.obj
            o.name = st.name; o.position = st.pos; o.rotation = st.rot; o.scale = st.scl
            o.color = st.color; o.metallic = st.metallic; o.roughness = st.roughness
            o.visible = st.visible; o.hasTexture = st.hasTexture
            objects.add(o)
        }
        selectedId = s.sel
    }

    private fun push(a: Act) {
        redoStack.forEach { bytes -= it.bytes }
        redoStack.clear()
        undoStack.addLast(a)
        bytes += a.bytes
        while (undoStack.size > 1 && (bytes > 48L * 1024 * 1024 || undoStack.size > 200)) bytes -= undoStack.removeFirst().bytes
    }

    fun undo(): Boolean {
        commit()
        val a = undoStack.removeLastOrNull() ?: return false
        a.undo(this); redoStack.addLast(a); touch(); return true
    }

    fun redo(): Boolean {
        val a = redoStack.removeLastOrNull() ?: return false
        a.redo(this); undoStack.addLast(a); touch(); return true
    }

    /** Applies a continuous edit (slider drag, gizmo drag); call [commit] when the gesture ends. */
    fun edit(block: () -> Unit) {
        if (pending == null) pending = snap()
        block()
        touch()
    }

    fun commit() {
        val p = pending ?: return
        pending = null
        val now = snap()
        if (now != p) push(SceneAct(p, now))
    }

    private fun structural(block: () -> Unit) {
        commit()
        val before = snap()
        block()
        push(SceneAct(before, snap()))
        touch()
    }

    // ------------------------------------------------------------------ objects
    private fun newTexture(): Bitmap {
        val b = Bitmap.createBitmap(TEX, TEX, Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.WHITE)
        return b
    }

    fun textureOf(o: SceneObject): Bitmap {
        (o.texture as? Bitmap)?.let { return it }
        return newTexture().also { o.texture = it }
    }

    fun addPrimitive(kind: PrimitiveKind, color: Int): SceneObject {
        lateinit var obj: SceneObject
        structural {
            val mesh = Primitives.create(kind)
            obj = SceneObject(nextId++, "${kind.label} ${nextId - 1}", mesh)
            val n = objects.size
            obj.position = Vec3(((n % 5) - 2) * 1.3f, if (kind == PrimitiveKind.PLANE) 0.01f else 0.5f, (n / 5) * -1.3f)
            obj.color = color
            textureOf(obj)
            objects.add(obj)
            selectedId = obj.id
        }
        return obj
    }

    fun addImported(m: ImportedModel, texture: Bitmap?): SceneObject {
        lateinit var obj: SceneObject
        structural {
            val mesh = m.mesh
            val c = mesh.center
            val ext = max(mesh.boundsMax.x - mesh.boundsMin.x, max(mesh.boundsMax.y - mesh.boundsMin.y, mesh.boundsMax.z - mesh.boundsMin.z))
            val s = if (ext > 1e-6f) 2f / ext else 1f
            val p = FloatArray(mesh.positions.size)
            for (i in 0 until mesh.vertexCount) {
                p[i * 3] = (mesh.positions[i * 3] - c.x) * s
                p[i * 3 + 1] = (mesh.positions[i * 3 + 1] - c.y) * s
                p[i * 3 + 2] = (mesh.positions[i * 3 + 2] - c.z) * s
            }
            val norm = MeshData(p, mesh.normals, mesh.uvs, mesh.indices)
            obj = SceneObject(nextId++, m.name.take(24), norm)
            obj.position = Vec3(0f, (norm.boundsMax.y - norm.boundsMin.y) / 2f, 0f)
            m.baseColor?.let { f ->
                fun enc(v: Float) = (v.coerceIn(0f, 1f).toDouble().pow(1.0 / 2.2) * 255).toInt()
                obj.color = Color.rgb(enc(f[0]), enc(f[1]), enc(f[2]))
            }
            val tex = newTexture()
            if (texture != null) {
                Canvas(tex).drawBitmap(texture, null, Rect(0, 0, TEX, TEX), Paint(Paint.FILTER_BITMAP_FLAG))
                obj.hasTexture = true
            }
            obj.texture = tex
            objects.add(obj)
            selectedId = obj.id
        }
        return obj
    }

    fun deleteSelected() {
        val o = selected() ?: return
        structural { objects.remove(o); selectedId = -1 }
    }

    fun duplicateSelected() {
        val o = selected() ?: return
        structural {
            val c = SceneObject(nextId++, o.name + " copy", o.mesh)
            c.position = o.position + Vec3(0.3f, 0f, 0.3f)
            c.rotation = o.rotation; c.scale = o.scale; c.color = o.color
            c.metallic = o.metallic; c.roughness = o.roughness; c.hasTexture = o.hasTexture
            (o.texture as? Bitmap)?.let { c.texture = it.copy(Bitmap.Config.ARGB_8888, true) }
            textureOf(c)
            objects.add(c)
            selectedId = c.id
        }
    }

    fun frameAll() {
        val vis = objects.filter { it.visible }
        if (vis.isEmpty()) { camera.frame(Vec3(0f, 0.5f, 0f), 1.5f); touch(); return }
        var mn = Vec3(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        var mx = Vec3(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (o in vis) {
            val w = o.world()
            val a = o.mesh.boundsMin; val b = o.mesh.boundsMax
            for (i in 0 until 8) {
                val p = Mat4.transformPoint(w, Vec3(if (i and 1 == 0) a.x else b.x, if (i and 2 == 0) a.y else b.y, if (i and 4 == 0) a.z else b.z))
                mn = Vec3(min(mn.x, p.x), min(mn.y, p.y), min(mn.z, p.z))
                mx = Vec3(max(mx.x, p.x), max(mx.y, p.y), max(mx.z, p.z))
            }
        }
        camera.frame((mn + mx) * 0.5f, (mx - mn).length() * 0.5f)
        touch()
    }

    fun resetCamera() { camera.target = Vec3(0f, 0.5f, 0f); camera.yaw = 35f; camera.pitch = 22f; camera.distance = 4.5f; touch() }

    fun lightingChanged() { lightingDirty = true; touch() }

    // ------------------------------------------------------------------ picking
    fun pick(ndcX: Float, ndcY: Float, aspect: Float): Pair<SceneObject, Hit>? {
        val (o, d) = camera.ray(ndcX, ndcY, aspect)
        var best: Pair<SceneObject, Hit>? = null
        for (obj in objects) {
            if (!obj.visible) continue
            val inv = Mat4.invert(obj.world()) ?: continue
            val h = Raycast.mesh(obj.mesh, inv, o, d) ?: continue
            if (best == null || h.t < best.second.t) best = obj to h
        }
        return best
    }

    // ------------------------------------------------------------------ 3D painting
    private val paintEngine = BrushEngine()
    private var paintObj: SceneObject? = null
    private var paintCanvas: Canvas? = null
    private var paintBackup: Bitmap? = null
    private var paintSettings: BrushSettings? = null
    private var lastU = 0f
    private var lastV = 0f

    private fun effectiveBrush(): BrushSettings {
        val b = paintBrush
        val flow = (b.flow * b.opacity).coerceIn(0.01f, 1f)
        return if (b.type == BrushType.ERASER) b.copy(type = BrushType.MARKER, color = Color.WHITE, flow = flow)
        else b.copy(flow = flow)
    }

    fun paintBegin(o: SceneObject, hit: Hit, pressure: Float) {
        commit()
        val bmp = textureOf(o)
        paintBackup = bmp.copy(Bitmap.Config.ARGB_8888, false)
        paintCanvas = Canvas(bmp)
        paintObj = o
        paintEngine.symmetry = SymmetryMode.NONE
        paintEngine.eraseMode = false
        val s = effectiveBrush()
        paintSettings = s
        paintEngine.begin(paintCanvas!!, s, TEX, TEX, hit.u * TEX, hit.v * TEX, pressure)
        lastU = hit.u; lastV = hit.v
        o.textureDirty = true
        o.hasTexture = true
    }

    fun paintMove(hit: Hit, pressure: Float) {
        val o = paintObj ?: return
        val c = paintCanvas ?: return
        val s = paintSettings ?: return
        if (hypot(hit.u - lastU, hit.v - lastV) > 0.12f) {
            paintEngine.end()
            paintEngine.begin(c, s, TEX, TEX, hit.u * TEX, hit.v * TEX, pressure)
        } else {
            paintEngine.moveTo(hit.u * TEX, hit.v * TEX, pressure)
        }
        lastU = hit.u; lastV = hit.v
        o.textureDirty = true
    }

    fun paintEnd() {
        val o = paintObj ?: return
        paintEngine.end()
        val d = paintEngine.dirtyRect()
        val bk = paintBackup
        if (d != null && bk != null) push(PaintAct(o, d, crop(bk, d)))
        bk?.recycle()
        paintBackup = null; paintCanvas = null; paintObj = null
        o.textureDirty = true
        touch()
    }

    /** Replaces the whole texture of the selected object (clear paint / load image). */
    fun replaceTexture(o: SceneObject, source: Bitmap?, fill: Int = Color.WHITE) {
        commit()
        val bmp = textureOf(o)
        val full = Rect(0, 0, TEX, TEX)
        val before = crop(bmp, full)
        val c = Canvas(bmp)
        c.drawColor(fill)
        if (source != null) c.drawBitmap(source, null, full, Paint(Paint.FILTER_BITMAP_FLAG))
        o.hasTexture = source != null
        o.textureDirty = true
        push(PaintAct(o, full, before))
        touch()
    }

    // ------------------------------------------------------------------ export helpers
    fun pngBytes(b: Bitmap): ByteArray {
        val os = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, os)
        return os.toByteArray()
    }

    fun exportObjects(): List<ExportObject> = objects.filter { it.visible }.map { o ->
        val c = o.color
        ExportObject(
            o.name, o.mesh, o.position, o.rotation, o.scale,
            floatArrayOf(
                Math.pow(Color.red(c) / 255.0, 2.2).toFloat(), Math.pow(Color.green(c) / 255.0, 2.2).toFloat(),
                Math.pow(Color.blue(c) / 255.0, 2.2).toFloat(), 1f
            ),
            o.metallic, o.roughness,
            if (o.hasTexture) (o.texture as? Bitmap)?.let { pngBytes(it) } else null
        )
    }
}

internal fun crop(src: Bitmap, r: Rect): Bitmap {
    val b = Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888)
    Canvas(b).drawBitmap(src, r, Rect(0, 0, r.width(), r.height()), null)
    return b
}
