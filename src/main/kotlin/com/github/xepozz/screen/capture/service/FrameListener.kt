package com.github.xepozz.screen.capture.service

import java.awt.image.BufferedImage

interface FrameListener {
    /** Invoked on a background thread for each captured frame. */
    fun onFrame(image: BufferedImage)

    /** Invoked at ~1 Hz with the observed frames-per-second over the last interval. */
    fun onFpsUpdate(fps: Double)

    /** Invoked when the capture loop has stopped due to an error condition. */
    fun onError(message: String)
}
