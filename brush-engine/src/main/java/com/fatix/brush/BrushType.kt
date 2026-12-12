package com.fatix.brush

enum class BrushType(val label: String) {
    PENCIL("Pencil"), INK("Ink"), MARKER("Marker"), WATERCOLOR("Watercolor"),
    OIL("Oil"), AIRBRUSH("Airbrush"), ERASER("Eraser")
}

enum class SymmetryMode { NONE, VERTICAL, HORIZONTAL, QUAD }
