package com.github.xepozz.screen.capture.nativeapi

import com.intellij.openapi.diagnostic.Logger
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * JNA binding for the bundled `libscshim.dylib` (Swift wrapper around
 * ScreenCaptureKit). Falls back to the CoreGraphics path when the library
 * can't be loaded (e.g. macOS <13 or a corrupted resource).
 *
 * The dylib is extracted from plugin resources into a tmp file at first use
 * and JNA loads it from there. `deleteOnExit` cleans up at JVM shutdown.
 */
interface SCShimLib : Library {

    /**
     * Frame delivery callback. `pixels` is a BGRA buffer valid only for the
     * duration of the call; the implementation must copy / scale out before
     * returning.
     */
    fun interface FrameCallback : Callback {
        fun invoke(ctx: Pointer?, pixels: Pointer?, width: Int, height: Int, bytesPerRow: Int)
    }

    fun sck_open_display(displayId: Int, fps: Int, cb: FrameCallback, ctx: Pointer?): Pointer?
    fun sck_open_window(windowId: Int, fps: Int, cb: FrameCallback, ctx: Pointer?): Pointer?
    fun sck_close(session: Pointer)
    fun sck_version(): Int

    /**
     * One-shot screenshot for picker thumbnails. Synchronous from the
     * caller's point of view: the shim waits up to 2 seconds on
     * `SCScreenshotManager.captureImage` (macOS 14+) or
     * `CGWindowListCreateImage` (macOS 13 fallback), then invokes the
     * callback exactly once with BGRA pixels at the requested size or
     * smaller, preserving aspect ratio.
     *
     * @param isWindow 1 if `sourceId` is a window ID; 0 if it is a display ID
     *                 (0 == main display).
     * @return 0 on success; negative on failure (e.g. -1 content discovery
     *         failed, -2 source not found, -3 capture failed/timed out).
     */
    fun sck_capture_thumbnail(
        sourceId: Int,
        isWindow: Int,
        maxWidth: Int,
        maxHeight: Int,
        cb: FrameCallback,
        ctx: Pointer?,
    ): Int

    companion object {
        private val LOG = Logger.getInstance(SCShimLib::class.java)

        /**
         * Lazily loaded — `null` when the dylib can't be loaded on this
         * platform / installation. Callers should treat `null` as a signal to
         * fall back to the CoreGraphics path.
         */
        val INSTANCE: SCShimLib? by lazy { tryLoad() }

        private fun tryLoad(): SCShimLib? {
            val path = try {
                extractToTemp()
            } catch (t: Throwable) {
                LOG.warn("libscshim.dylib resource extraction failed", t)
                return null
            }
            return try {
                Native.load(path, SCShimLib::class.java)
            } catch (t: Throwable) {
                LOG.warn("libscshim.dylib JNA load failed (path=$path)", t)
                null
            }
        }

        private fun extractToTemp(): String {
            val resourcePath = "/native/macos/libscshim.dylib"
            val stream = SCShimLib::class.java.getResourceAsStream(resourcePath)
                ?: error("Plugin resource not found: $resourcePath")
            val tempFile = Files.createTempFile("libscshim-", ".dylib")
            tempFile.toFile().deleteOnExit()
            stream.use { input ->
                Files.copy(input, tempFile, StandardCopyOption.REPLACE_EXISTING)
            }
            return tempFile.toAbsolutePath().toString()
        }
    }
}
