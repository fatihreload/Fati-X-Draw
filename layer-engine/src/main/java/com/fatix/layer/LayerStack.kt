package com.fatix.layer

import android.graphics.Bitmap
import java.util.Collections

class LayerStack(val width: Int, val height: Int, val maxLayers: Int) {
    class Node(val layer: Layer, val children: List<Node>)

    val roots = ArrayList<Layer>()
    var active: Layer? = null
    var nextId = 1
        private set

    fun newBitmap(): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

    fun newMask(): Bitmap {
        val m = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        m.eraseColor(0xFF000000.toInt())
        return m
    }

    fun createLayer(name: String) = Layer(nextId++, name, false, newBitmap())
    fun createGroup(name: String) = Layer(nextId++, name, true, null)

    fun siblings(l: Layer): ArrayList<Layer> = l.parent?.children ?: roots

    fun find(id: Int): Layer? {
        for (l in roots) {
            if (l.id == id) return l
            for (c in l.children) if (c.id == id) return c
        }
        return null
    }

    fun paintLayers(): List<Layer> {
        val out = ArrayList<Layer>()
        for (l in roots) if (l.isGroup) out.addAll(l.children) else out.add(l)
        return out
    }

    fun paintLayerCount() = paintLayers().size

    fun snapshot(): List<Node> = roots.map { r -> Node(r, r.children.map { c -> Node(c, emptyList()) }) }

    fun restore(s: List<Node>) {
        roots.clear()
        for (n in s) {
            n.layer.parent = null
            roots.add(n.layer)
            if (n.layer.isGroup) {
                n.layer.children.clear()
                for (c in n.children) {
                    c.layer.parent = n.layer
                    n.layer.children.add(c.layer)
                }
            }
        }
        ensureActive()
    }

    fun ensureActive() {
        val a = active
        if (a == null || find(a.id) !== a) active = paintLayers().lastOrNull() ?: roots.lastOrNull()
    }

    fun insertAbove(at: Layer?, layer: Layer) {
        if (at == null) { roots.add(layer); layer.parent = null; return }
        if (at.isGroup) { at.children.add(layer); layer.parent = at; at.expanded = true; return }
        val list = siblings(at)
        list.add(list.indexOf(at) + 1, layer)
        layer.parent = at.parent
    }

    fun remove(layer: Layer) { siblings(layer).remove(layer) }

    fun move(layer: Layer, up: Boolean): Boolean {
        val list = siblings(layer)
        val i = list.indexOf(layer)
        val j = if (up) i + 1 else i - 1
        if (j in list.indices) { Collections.swap(list, i, j); return true }
        val g = layer.parent ?: return false
        val gi = roots.indexOf(g)
        list.remove(layer)
        layer.parent = null
        roots.add(if (up) gi + 1 else gi, layer)
        return true
    }

    fun wrapInGroup(layer: Layer): Layer? {
        if (layer.isGroup || layer.parent != null) return null
        val g = createGroup("Group $nextId")
        val i = roots.indexOf(layer)
        roots[i] = g
        g.children.add(layer)
        layer.parent = g
        return g
    }

    fun ungroup(g: Layer) {
        val i = roots.indexOf(g)
        if (i < 0) return
        roots.removeAt(i)
        roots.addAll(i, g.children)
        g.children.forEach { it.parent = null }
        g.children.clear()
    }
}
