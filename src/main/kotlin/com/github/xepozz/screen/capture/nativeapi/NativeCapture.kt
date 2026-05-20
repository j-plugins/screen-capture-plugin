package com.github.xepozz.screen.capture.nativeapi

import com.github.xepozz.screen.capture.service.CaptureSource
import com.github.xepozz.screen.capture.service.WindowInfo
import com.sun.jna.Memory
import com.sun.jna.Pointer
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.nio.ByteOrder

// File-private accessors for the lazily-loaded JNA library handles. Used by
// both the per-instance capture pipeline below and the stateless helpers in
// `NativeCapture.Companion`.
private val CG get() = CoreGraphicsLibrary.INSTANCE
private val CF get() = CoreFoundationLibrary.INSTANCE

/**
 * High-level macOS window/display capture facade over CoreGraphics +
 * CoreFoundation.
 *
 * Per-instance — each capture session (CG worker tick or SCK frame delivery)
 * gets its own two-slot `BufferedImage` pool. With multi-session support
 * (one capture per tab) several `NativeCapture` instances live in parallel;
 * pool state cannot be shared without the threads stepping on each other's
 * frames.
 *
 * All public methods must be invoked from a background thread — never from
 * the EDT. Pixel buffers and CGImageRef instances are released eagerly so a
 * long-running 30 FPS loop does not leak RSS.
 *
 * Stateless helpers (`listWindows`) stay on the companion so callers that
 * just need to enumerate sources do not need to allocate a capture pool.
 */
class NativeCapture {

    // Two-slot BufferedImage pool, addressed only from the single worker /
    // delivery thread that owns this instance. The other slot holds the
    // previous frame so the EDT can still paint it while we write the next.
    // Reallocated only when (width, height) changes.
    private val poolImages = arrayOfNulls<BufferedImage>(2)
    private val poolPixels = arrayOfNulls<IntArray>(2)
    private var nextSlot: Int = 0

    private fun acquireSlot(width: Int, height: Int): Pair<BufferedImage, IntArray> {
        val slot = nextSlot
        nextSlot = (nextSlot + 1) and 1
        val cached = poolImages[slot]
        if (cached == null || cached.width != width || cached.height != height) {
            val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            poolImages[slot] = img
            poolPixels[slot] = (img.raster.dataBuffer as DataBufferInt).data
        }
        return poolImages[slot]!! to poolPixels[slot]!!
    }

    fun captureFrame(source: CaptureSource): BufferedImage? = when (source) {
        is CaptureSource.FullScreen -> captureDisplay()
        is CaptureSource.Window -> captureWindow(source.id)
    }

    private fun captureDisplay(): BufferedImage? {
        val displayId = CG.CGMainDisplayID()
        val img = CG.CGDisplayCreateImage(displayId) ?: return null
        return try {
            cgImageToBufferedImage(img)
        } finally {
            CG.CGImageRelease(img)
        }
    }

    private fun captureWindow(windowId: Int): BufferedImage? {
        val img = CG.CGWindowListCreateImage(
            CGRect.null_(),
            CGWindowListOption.INCLUDING_WINDOW,
            windowId,
            CGWindowImageOption.BOUNDS_IGNORE_FRAMING or CGWindowImageOption.BEST_RESOLUTION,
        ) ?: return null
        return try {
            cgImageToBufferedImage(img)
        } finally {
            CG.CGImageRelease(img)
        }
    }

    private fun cgImageToBufferedImage(image: Pointer): BufferedImage? {
        val width = CG.CGImageGetWidth(image).toInt()
        val height = CG.CGImageGetHeight(image).toInt()
        if (width <= 0 || height <= 0) return null
        val bytesPerRow = CG.CGImageGetBytesPerRow(image).toInt()

        val provider = CG.CGImageGetDataProvider(image)
        val data = CG.CGDataProviderCopyData(provider) ?: return null
        try {
            val ptr = CF.CFDataGetBytePtr(data)
            return copyBgraPixelsToImage(ptr, width, height, bytesPerRow)
        } finally {
            CF.CFRelease(data)
        }
    }

    /**
     * Copy a native BGRA32-little-endian pixel buffer into this instance's
     * pooled `BufferedImage(TYPE_INT_ARGB)`. Reused by both the CoreGraphics
     * and ScreenCaptureKit paths inside a single session.
     *
     * macOS lays bytes out as `B, G, R, A` in memory (premultiplied BGRA,
     * `kCGBitmapByteOrder32Little`). All supported macOS (Intel and Apple
     * Silicon) is little-endian, so a 32-bit int read in native byte order
     * yields exactly `(A << 24) | (R << 16) | (G << 8) | B` — i.e.
     * `TYPE_INT_ARGB`. A single `IntBuffer.get(int[], …)` (vectorised memcpy)
     * replaces the per-pixel swizzle.
     *
     * Caller owns the pointer's lifetime — this function returns after the
     * memcpy, so it is safe to release the underlying CFData / unlock the
     * CVPixelBuffer immediately afterwards.
     *
     * Threading: not safe for concurrent calls on the SAME instance — uses
     * its two-slot pool. With one `NativeCapture` per session, two sessions
     * run safely in parallel.
     */
    internal fun copyBgraPixelsToImage(
        ptr: Pointer,
        width: Int,
        height: Int,
        bytesPerRow: Int,
    ): BufferedImage? {
        if (width <= 0 || height <= 0) return null
        val byteLength = bytesPerRow.toLong() * height
        if (byteLength <= 0L) return null

        val intBuf = ptr.getByteBuffer(0, byteLength)
            .order(ByteOrder.LITTLE_ENDIAN)
            .asIntBuffer()

        val (bi, pixels) = acquireSlot(width, height)
        if (bytesPerRow == width * 4) {
            intBuf.get(pixels, 0, width * height)
        } else {
            // Stride padding — Apple sometimes pads rows to a SIMD-friendly
            // boundary, so source rowInts > width. Copy row by row.
            val rowInts = bytesPerRow ushr 2
            for (y in 0 until height) {
                intBuf.position(y * rowInts)
                intBuf.get(pixels, y * width, width)
            }
        }
        return bi
    }

    companion object {
        /**
         * Copy a native BGRA32-LE pixel buffer into a freshly allocated
         * `BufferedImage(TYPE_INT_ARGB)`. Same byte-layout reasoning as the
         * pooled `copyBgraPixelsToImage` instance method, but allocates a
         * new image each call — intended for one-shot use cases like the
         * `SourcePickerPanel` thumbnails, where pooling buys nothing because
         * each thumbnail lives independently for the whole picker session.
         */
        @JvmStatic
        fun copyBgraToFreshImage(
            ptr: Pointer,
            width: Int,
            height: Int,
            bytesPerRow: Int,
        ): BufferedImage? {
            if (width <= 0 || height <= 0) return null
            val byteLength = bytesPerRow.toLong() * height
            if (byteLength <= 0L) return null

            val intBuf = ptr.getByteBuffer(0, byteLength)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asIntBuffer()

            val bi = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            val pixels = (bi.raster.dataBuffer as DataBufferInt).data
            if (bytesPerRow == width * 4) {
                intBuf.get(pixels, 0, width * height)
            } else {
                val rowInts = bytesPerRow ushr 2
                for (y in 0 until height) {
                    intBuf.position(y * rowInts)
                    intBuf.get(pixels, y * width, width)
                }
            }
            return bi
        }

        /**
         * Enumerate on-screen, non-desktop windows. Stateless — no
         * `NativeCapture` instance required. Returns layer-0 windows with a
         * non-blank title; system overlays and Dock/menu-bar layers are
         * filtered out by the `layer != 0` check.
         */
        @JvmStatic
        fun listWindows(): List<WindowInfo> {
            val opts = CGWindowListOption.ON_SCREEN_ONLY or CGWindowListOption.EXCLUDE_DESKTOP_ELEMENTS
            val arr = CG.CGWindowListCopyWindowInfo(opts, K_CG_NULL_WINDOW_ID) ?: return emptyList()
            try {
                val count = CF.CFArrayGetCount(arr).toInt()
                val out = ArrayList<WindowInfo>(count)
                for (i in 0 until count) {
                    val dict = CF.CFArrayGetValueAtIndex(arr, i.toLong()) ?: continue

                    val layer = readIntFromDict(dict, "kCGWindowLayer") ?: continue
                    if (layer != 0) continue

                    val number = readIntFromDict(dict, "kCGWindowNumber") ?: continue
                    val ownerName = readStringFromDict(dict, "kCGWindowOwnerName") ?: continue
                    val title = readStringFromDict(dict, "kCGWindowName")
                    if (title.isNullOrBlank()) continue

                    val pid = readIntFromDict(dict, "kCGWindowOwnerPID") ?: 0
                    out += WindowInfo(id = number, title = title, ownerName = ownerName, pid = pid)
                }
                return out
            } finally {
                CF.CFRelease(arr)
            }
        }

        private fun readIntFromDict(dict: Pointer, key: String): Int? {
            val keyRef = CF.CFStringCreateWithCString(null, key, CFStringEncoding.UTF8)
            try {
                val value = CF.CFDictionaryGetValue(dict, keyRef) ?: return null
                val mem = Memory(4)
                if (!CF.CFNumberGetValue(value, CFNumberType.SINT32, mem)) return null
                return mem.getInt(0)
            } finally {
                CF.CFRelease(keyRef)
            }
        }

        private fun readStringFromDict(dict: Pointer, key: String): String? {
            val keyRef = CF.CFStringCreateWithCString(null, key, CFStringEncoding.UTF8)
            try {
                val value = CF.CFDictionaryGetValue(dict, keyRef) ?: return null
                val len = CF.CFStringGetLength(value)
                val maxBytes = CF.CFStringGetMaximumSizeForEncoding(len, CFStringEncoding.UTF8) + 1
                val buf = Memory(maxBytes.coerceAtLeast(16L))
                if (!CF.CFStringGetCString(value, buf, buf.size(), CFStringEncoding.UTF8)) return null
                return buf.getString(0, "UTF-8")
            } finally {
                CF.CFRelease(keyRef)
            }
        }
    }
}
