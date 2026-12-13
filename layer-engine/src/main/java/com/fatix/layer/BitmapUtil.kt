package com.fatix.layer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect

fun cropBitmap(src: Bitmap, r: Rect): Bitmap {
    val b = Bitmap.createBitmap(r.width(), r.height(), src.config ?: Bitmap.Config.ARGB_8888)
    Canvas(b).drawBitmap(src, r, Rect(0, 0, r.width(), r.height()), null)
    return b
}
