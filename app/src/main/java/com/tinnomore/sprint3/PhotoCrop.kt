package com.tinnomore.sprint3

import kotlin.math.min

/** Offsets are fractions of the viewport, so rotation/resizing preserves the crop. */
data class PhotoCrop(val zoom: Float = 1f, val offsetX: Float = 0f, val offsetY: Float = 0f) {
    fun transform(width: Int, height: Int, centroidX: Float, centroidY: Float,
                  panX: Float, panY: Float, scale: Float): PhotoCrop {
        require(width > 0 && height > 0)
        val nextZoom = (zoom * scale).coerceIn(1f, 4f)
        val ratio = nextZoom / zoom
        val limitX = (width.toFloat() / min(width, height) * nextZoom - 1f) / 2f
        val limitY = (height.toFloat() / min(width, height) * nextZoom - 1f) / 2f
        return PhotoCrop(nextZoom,
            (centroidX - .5f - (centroidX - .5f - offsetX) * ratio + panX).coerceIn(-limitX, limitX),
            (centroidY - .5f - (centroidY - .5f - offsetY) * ratio + panY).coerceIn(-limitY, limitY))
    }
    fun bounds(width: Int, height: Int): CropBounds {
        val side = min(width, height) / zoom
        return CropBounds(((width - side) / 2 - offsetX * side).coerceIn(0f, width - side),
            ((height - side) / 2 - offsetY * side).coerceIn(0f, height - side), side)
    }
}
data class CropBounds(val left: Float, val top: Float, val side: Float)
