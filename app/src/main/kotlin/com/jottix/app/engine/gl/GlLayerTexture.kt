package com.jottix.app.engine.gl

import android.graphics.Bitmap
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * GPU Framebuffer Object + RGBA8 texture holding premultiplied pixel data for a single layer
 * or offscreen compositing buffer.
 *
 * Orientation contract:
 * - Canvas Y=0 (top) is stored at GL row (height - 1) (top of OpenGL texture, UV v = 1.0).
 * - Bitmap upload & readback flip rows so Bitmaps always remain standard Android top-down.
 */
class GlLayerTexture(
    val width: Int,
    val height: Int,
) {
    val textureId: Int
    val fboId: Int
    private var released = false

    init {
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        textureId = tex[0]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_RGBA8,
            width,
            height,
            0,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            null,
        )

        val fbo = IntArray(1)
        GLES30.glGenFramebuffers(1, fbo, 0)
        fboId = fbo[0]

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboId)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER,
            GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D,
            textureId,
            0,
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)

        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            release()
            throw IllegalStateException("Framebuffer incomplete for ${width}x${height}: status=$status")
        }

        clear(0f, 0f, 0f, 0f)
    }

    fun bindFbo() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboId)
        GLES30.glViewport(0, 0, width, height)
    }

    fun clear(r: Float, g: Float, b: Float, a: Float) {
        bindFbo()
        GLES30.glClearColor(r, g, b, a)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /**
     * Reads a canvas-space top-down rectangle [x, y, w, h] directly as raw premultiplied RGBA bytes
     * in GL bottom-up row order (fastest path for GPU undo/redo patches).
     */
    fun readSubRegionGlOrder(canvasX: Int, canvasY: Int, regionW: Int, regionH: Int): ByteArray {
        val clampedX = canvasX.coerceIn(0, width - 1)
        val clampedY = canvasY.coerceIn(0, height - 1)
        val w = regionW.coerceIn(1, width - clampedX)
        val h = regionH.coerceIn(1, height - clampedY)
        val glY = height - (clampedY + h)

        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        bindFbo()
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
        GLES30.glReadPixels(clampedX, glY, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val out = ByteArray(w * h * 4)
        buf.rewind()
        buf.get(out)
        return out
    }

    /**
     * Writes raw premultiplied RGBA bytes (in GL bottom-up row order) back into canvas-space rect.
     */
    fun writeSubRegionGlOrder(canvasX: Int, canvasY: Int, regionW: Int, regionH: Int, rgbaBytes: ByteArray) {
        val clampedX = canvasX.coerceIn(0, width - 1)
        val clampedY = canvasY.coerceIn(0, height - 1)
        val w = regionW.coerceIn(1, width - clampedX)
        val h = regionH.coerceIn(1, height - clampedY)
        val glY = height - (clampedY + h)

        val buf = ByteBuffer.allocateDirect(rgbaBytes.size).order(ByteOrder.nativeOrder())
        buf.put(rgbaBytes)
        buf.rewind()

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexSubImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            clampedX,
            glY,
            w,
            h,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            buf,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    /**
     * Reads a single pixel at canvas coordinate (canvasX, canvasY) as straight ARGB Int.
     */
    fun readPixelArgb(canvasX: Int, canvasY: Int): Int {
        val x = canvasX.coerceIn(0, width - 1)
        val y = canvasY.coerceIn(0, height - 1)
        val glY = height - 1 - y
        val buf = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        bindFbo()
        GLES30.glReadPixels(x, glY, 1, 1, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val pr = buf.get(0).toInt() and 0xFF
        val pg = buf.get(1).toInt() and 0xFF
        val pb = buf.get(2).toInt() and 0xFF
        val a = buf.get(3).toInt() and 0xFF
        if (a == 0) return 0
        val r = ((pr * 255) / a).coerceIn(0, 255)
        val g = ((pg * 255) / a).coerceIn(0, 255)
        val b = ((pb * 255) / a).coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Reads the full texture into an Android ARGB_8888 Bitmap (premultiplied, standard top-down).
     */
    fun toBitmap(): Bitmap {
        val raw = readSubRegionGlOrder(0, 0, width, height)
        val flipped = ByteArray(raw.size)
        val rowBytes = width * 4
        for (row in 0 until height) {
            val srcOffset = (height - 1 - row) * rowBytes
            val dstOffset = row * rowBytes
            System.arraycopy(raw, srcOffset, flipped, dstOffset, rowBytes)
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.isPremultiplied = true
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(flipped))
        return bitmap
    }

    /**
     * Uploads an Android ARGB_8888 Bitmap (premultiplied, top-down) into this GL texture.
     */
    fun uploadBitmap(bitmap: Bitmap) {
        val scaled = if (bitmap.width != width || bitmap.height != height) {
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        } else {
            bitmap
        }
        val converted = if (scaled.config != Bitmap.Config.ARGB_8888 || !scaled.isPremultiplied) {
            scaled.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            scaled
        }

        val buf = ByteBuffer.allocate(width * height * 4)
        converted.copyPixelsToBuffer(buf)
        val topDown = buf.array()

        val flipped = ByteArray(topDown.size)
        val rowBytes = width * 4
        for (row in 0 until height) {
            val srcOffset = (height - 1 - row) * rowBytes
            val dstOffset = row * rowBytes
            System.arraycopy(topDown, srcOffset, flipped, dstOffset, rowBytes)
        }

        writeSubRegionGlOrder(0, 0, width, height, flipped)

        if (converted !== scaled) converted.recycle()
        if (scaled !== bitmap) scaled.recycle()
    }

    fun copyFrom(source: GlLayerTexture) {
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, source.fboId)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, fboId)
        GLES30.glBlitFramebuffer(
            0, 0, source.width, source.height,
            0, 0, width, height,
            GLES30.GL_COLOR_BUFFER_BIT,
            GLES30.GL_NEAREST,
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    fun release() {
        if (released) return
        released = true
        if (fboId != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
        }
        if (textureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
        }
    }
}
