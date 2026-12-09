package top.lplblog.bystander

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy

/**
 * 把 YUV_420_888 的相机帧转成 Bitmap。
 *
 * 为什么不用 YuvImage -> JPEG -> decode：
 * 那条路会做一次中间 JPEG 压缩，等于凭空给画面加了一层有损处理，
 * 与「不修饰」的宪法冲突。这里直接做 YUV -> ARGB 整数近似换算，一次成型。
 *
 * 方向：先按 rotationDegrees 旋正，再（可选）水平翻转。
 * ImageAnalysis 的输出本身不带镜像，所以「他人视角」下与 PreviewView 的 scaleX=-1f 一致。
 */
object ImageIo {

    fun toBitmap(image: ImageProxy, mirror: Boolean): Bitmap {
        val w = image.width
        val h = image.height
        require(w > 0 && h > 0) { "bad frame ${w}x$h" }

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val y = copyPlane(yPlane)
        val u = copyPlane(uPlane)
        val v = copyPlane(vPlane)

        val yRow = yPlane.rowStride
        val yPix = yPlane.pixelStride
        val uvRow = uPlane.rowStride
        val uvPix = uPlane.pixelStride

        val argb = IntArray(w * h)

        var out = 0
        for (row in 0 until h) {
            val yBase = row * yRow
            val uvBase = (row shr 1) * uvRow
            for (col in 0 until w) {
                val yv = (y[yBase + col * yPix].toInt() and 0xFF)
                val uvIdx = uvBase + (col shr 1) * uvPix
                val uv = (u[uvIdx].toInt() and 0xFF) - 128
                val vv = (v[uvIdx].toInt() and 0xFF) - 128

                // 整数近似（1.402 / 0.344136 / 0.714136 / 1.772 定点化到 1/1024）
                var r = yv + ((1436 * vv) shr 10)
                var g = yv - ((352 * uv + 731 * vv) shr 10)
                var b = yv + ((1815 * uv) shr 10)

                if (r < 0) r = 0 else if (r > 255) r = 255
                if (g < 0) g = 0 else if (g > 255) g = 255
                if (b < 0) b = 0 else if (b > 255) b = 255

                argb[out++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        var bmp = Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)

        val rot = image.imageInfo.rotationDegrees
        if (rot != 0) {
            val m = Matrix().apply { postRotate(rot.toFloat()) }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            bmp = r
        }

        if (mirror) {
            val m = Matrix().apply { postScale(-1f, 1f) }
            val f = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (f !== bmp) bmp.recycle()
            bmp = f
        }

        return bmp
    }

    private fun copyPlane(plane: ImageProxy.PlaneProxy): ByteArray {
        val buf = plane.buffer.duplicate()
        buf.rewind()
        val arr = ByteArray(buf.remaining())
        buf.get(arr)
        return arr
    }
}
