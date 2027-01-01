package app.circleselect.util

import android.graphics.Bitmap
import app.circleselect.core.ArgbImage

fun Bitmap.toArgbImage(): ArgbImage {
    val px = IntArray(width * height)
    getPixels(px, 0, width, 0, 0, width, height)
    return ArgbImage(width, height, px)
}

fun ArgbImage.toBitmap(): Bitmap =
    Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
