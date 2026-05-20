package com.github.xepozz.screen.capture.service

import com.github.xepozz.screen.capture.ScreenCaptureBundle
import com.github.xepozz.screen.capture.nativeapi.NativeCapture
import com.github.xepozz.screen.capture.nativeapi.SCKCapture
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.registry.Registry
import java.awt.image.BufferedImage
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * One capture session — owns the SCK stream (push path) and CG worker
 * (fallback poll path) for a single source. Multiple SessionControllers run
 * in parallel under G3's multi-tab UI; each has its own executor, its own
 * NativeCapture pool (via the per-instance refactor in G1), and its own
 * SCKCapture session.
 *
 * Every log line is prefixed with `[<sessionId>]` so multi-session logs in
 * `idea.log` remain readable when several captures run concurrently.
 *
 * Threading: `start`/`stop`/`changeSource` are EDT-safe (synchronized).
 * Frame delivery callbacks run on either the CG worker thread or SCK's
 * dispatch queue — listeners must marshal to the EDT themselves.
 */
class SessionController(
    private val sessionId: String = UUID.randomUUID().toString().take(8),
) : Disposable {

    private val log = Logger.getInstance(SessionController::class.java)

    private val executor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "ScreenCapture-Worker-$sessionId").apply { isDaemon = true }
        }

    private var task: ScheduledFuture<*>? = null
    private val running = AtomicBoolean(false)

    private val sck = SCKCapture()
    // CG-fallback path owns its own NativeCapture pool. SCKCapture has a
    // separate one internally — keeping them isolated prevents pool slots
    // being clobbered when callbacks land on different threads.
    private val cgNativeCapture = NativeCapture()
    @Volatile private var usingSck: Boolean = false

    private val frameCounter = AtomicInteger(0)
    @Volatile private var fpsWindowStart: Long = 0L

    // Profiling decomposition — accumulated within each FPS window when the
    // `screencapture.profiling.enabled` Registry flag is on. Flushed alongside
    // the per-second FPS update so one log line covers a full second of data.
    private var profNativeNsSum: Long = 0L
    private var profDeliverNsSum: Long = 0L
    private var profSamples: Int = 0

    @Volatile
    var currentSource: CaptureSource = CaptureSource.FullScreen
        private set

    val id: String get() = sessionId

    @Synchronized
    fun start(source: CaptureSource, fps: Int, listener: FrameListener) {
        stop()
        currentSource = source
        val safeFps = fps.coerceIn(1, 60)

        frameCounter.set(0)
        fpsWindowStart = System.nanoTime()
        profNativeNsSum = 0L
        profDeliverNsSum = 0L
        profSamples = 0
        running.set(true)

        // Prefer the ScreenCaptureKit push path on macOS 13+ — it bypasses
        // the synchronous CGDisplayCreateImage / CGWindowListCreateImage
        // roundtrip and delivers IOSurface-backed frames at the display's
        // native refresh rate. Fall through to the CG polling loop if the
        // shim isn't available (older OS, missing dylib, failed start).
        if (SystemInfo.isMacOSVentura) {
            val started = sck.start(source, safeFps) { img -> onPushedFrame(img, listener) }
            if (started) {
                usingSck = true
                log.info("[$sessionId] using SCK push path (source=$source, fps=$safeFps)")
                return
            }
            log.info("[$sessionId] SCK unavailable, falling back to CG polling")
        }

        usingSck = false
        val periodMs = (1000L / safeFps).coerceAtLeast(10L)
        task = executor.scheduleWithFixedDelay(
            { tick(listener) },
            0L,
            periodMs,
            TimeUnit.MILLISECONDS,
        )
    }

    @Synchronized
    fun changeSource(source: CaptureSource) {
        currentSource = source
        // SCK is bound to a specific filter at start time — a source change
        // means a full session restart. The CG polling path can pick up the
        // change at the next tick without restarting. The proper SCK restart
        // is planned as F10 (T25); leaving the current behaviour as-is here.
    }

    @Synchronized
    fun stop() {
        running.set(false)
        task?.cancel(false)
        task = null
        if (usingSck) {
            sck.stop()
            usingSck = false
        }
    }

    fun isRunning(): Boolean = running.get()

    /**
     * Common handling for frames delivered by the SCK push path. Mirrors the
     * accounting in `tick()` but without the native-ms measurement (the
     * frame already arrived from the GPU pipeline; there is no producer-side
     * time we can attribute to this thread).
     */
    private fun onPushedFrame(image: BufferedImage, listener: FrameListener) {
        if (!running.get()) return
        val profiling = Registry.`is`("screencapture.profiling.enabled", false)
        val tStart = if (profiling) System.nanoTime() else 0L
        try {
            listener.onFrame(image)
        } catch (t: Throwable) {
            log.warn("[$sessionId] SCK frame delivery failed", t)
            return
        }
        val tDelivered = if (profiling) System.nanoTime() else 0L
        frameCounter.incrementAndGet()
        if (profiling) {
            profDeliverNsSum += tDelivered - tStart
            profSamples++
        }

        val now = System.nanoTime()
        val elapsed = (now - fpsWindowStart) / 1_000_000_000.0
        if (elapsed >= 1.0) {
            val observed = frameCounter.getAndSet(0) / elapsed
            fpsWindowStart = now
            if (profiling && profSamples > 0) {
                val deliverMs = profDeliverNsSum / 1_000_000.0 / profSamples
                log.info(
                    "[$sessionId] profile (SCK): fps=%.1f deliver=%.2fms (n=%d)"
                        .format(observed, deliverMs, profSamples)
                )
                profDeliverNsSum = 0L
                profSamples = 0
            }
            listener.onFpsUpdate(observed)
        }
    }

    private fun tick(listener: FrameListener) {
        if (!running.get()) return
        val source = currentSource
        val profiling = Registry.`is`("screencapture.profiling.enabled", false)
        val tStart = if (profiling) System.nanoTime() else 0L
        try {
            val img = cgNativeCapture.captureFrame(source)
            val tCaptured = if (profiling) System.nanoTime() else 0L
            if (img == null) {
                if (source is CaptureSource.Window) {
                    listener.onError(ScreenCaptureBundle.message("session.error.windowClosed"))
                    stop()
                }
                return
            }
            listener.onFrame(img)
            val tDelivered = if (profiling) System.nanoTime() else 0L
            frameCounter.incrementAndGet()
            if (profiling) {
                profNativeNsSum += tCaptured - tStart
                profDeliverNsSum += tDelivered - tCaptured
                profSamples++
            }

            val now = System.nanoTime()
            val elapsed = (now - fpsWindowStart) / 1_000_000_000.0
            if (elapsed >= 1.0) {
                val observed = frameCounter.getAndSet(0) / elapsed
                fpsWindowStart = now
                if (profiling && profSamples > 0) {
                    val nativeMs = profNativeNsSum / 1_000_000.0 / profSamples
                    val deliverMs = profDeliverNsSum / 1_000_000.0 / profSamples
                    log.info(
                        "[$sessionId] profile: fps=%.1f native=%.2fms deliver=%.2fms (n=%d)"
                            .format(observed, nativeMs, deliverMs, profSamples)
                    )
                    profNativeNsSum = 0L
                    profDeliverNsSum = 0L
                    profSamples = 0
                }
                listener.onFpsUpdate(observed)
            }
        } catch (t: Throwable) {
            log.warn("[$sessionId] capture iteration failed", t)
        }
    }

    override fun dispose() {
        stop()
        executor.shutdownNow()
    }
}
