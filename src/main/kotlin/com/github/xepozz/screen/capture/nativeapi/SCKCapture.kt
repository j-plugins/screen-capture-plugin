package com.github.xepozz.screen.capture.nativeapi

import com.github.xepozz.screen.capture.service.CaptureSource
import com.intellij.openapi.diagnostic.Logger
import com.sun.jna.Pointer
import java.awt.image.BufferedImage

/**
 * Push-based capture driver backed by the bundled SCK shim. Replaces the
 * CoreGraphics polling loop entirely on macOS 13+:
 *
 *   user thread (SessionController.start)
 *      │
 *      ▼
 *   sck_open_*  ── blocks ~50 ms while SCK warms up the stream
 *      │
 *      ▼
 *   SCK delivers frames on its own dispatch queue
 *      │
 *      ▼
 *   FrameCallback  ── copies BGRA bytes → pooled BufferedImage ── listener.onFrame
 *
 * Single capture session per instance. `stop()` is idempotent.
 */
class SCKCapture {

    private val log = Logger.getInstance(SCKCapture::class.java)

    // Per-session NativeCapture instance — owns its own two-slot
    // BufferedImage pool. Multiple SCKCapture instances coexist (one per
    // capture tab) without trampling each other's frames.
    private val nativeCapture = NativeCapture()

    // The callback object MUST stay strongly referenced for the lifetime of
    // the native session — JNA installs a function pointer that targets this
    // object's invoke method; if it's GC'd, SCK calls into freed memory.
    private var callback: SCShimLib.FrameCallback? = null
    @Volatile private var session: Pointer? = null

    /**
     * Start a capture session. Returns `true` if SCK accepted the start
     * synchronously; `false` if the shim is missing or the source could not be
     * matched — callers should fall back to the CoreGraphics path in that case.
     *
     * `onFrame` is invoked on SCK's dispatch queue (a background thread). The
     * delivered `BufferedImage` is backed by `NativeCapture`'s shared two-slot
     * pool, so it must be consumed (or scaled out) before the next frame
     * arrives.
     */
    @Synchronized
    fun start(source: CaptureSource, fps: Int, onFrame: (BufferedImage) -> Unit): Boolean {
        if (session != null) return true
        val lib = SCShimLib.INSTANCE ?: run {
            log.info("SCK shim unavailable — CG fallback will be used")
            return false
        }

        val cb = SCShimLib.FrameCallback { _, pixels, width, height, bytesPerRow ->
            if (pixels == null) return@FrameCallback
            try {
                val image = nativeCapture.copyBgraPixelsToImage(pixels, width, height, bytesPerRow)
                if (image != null) onFrame(image)
            } catch (t: Throwable) {
                log.warn("SCK frame copy failed", t)
            }
        }
        callback = cb

        val opaque = try {
            when (source) {
                is CaptureSource.FullScreen -> lib.sck_open_display(0, fps, cb, null)
                is CaptureSource.Window -> lib.sck_open_window(source.id, fps, cb, null)
            }
        } catch (t: Throwable) {
            log.warn("SCK open call threw", t)
            callback = null
            return false
        }

        if (opaque == null) {
            log.warn("SCK open returned null — source=$source")
            callback = null
            return false
        }
        session = opaque
        log.info("SCK session started: source=$source fps=$fps version=${lib.sck_version()}")
        return true
    }

    @Synchronized
    fun stop() {
        val current = session
        session = null
        if (current != null) {
            try {
                SCShimLib.INSTANCE?.sck_close(current)
            } catch (t: Throwable) {
                log.warn("sck_close failed", t)
            }
        }
        callback = null
    }

    fun isRunning(): Boolean = session != null
}
