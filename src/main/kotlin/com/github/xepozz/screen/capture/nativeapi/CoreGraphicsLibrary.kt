package com.github.xepozz.screen.capture.nativeapi

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

/**
 * Thin JNA binding for the subset of CoreGraphics we need for window/display capture.
 *
 * Loaded through the ApplicationServices umbrella framework, which re-exports
 * the CoreGraphics symbols on macOS.
 *
 * `size_t` is mapped to Java `long` because we only ship on 64-bit macOS where
 * size_t is 8 bytes.
 */
interface CoreGraphicsLibrary : Library {

    fun CGWindowListCopyWindowInfo(option: Int, relativeToWindow: Int): Pointer?

    fun CGWindowListCreateImage(
        screenBounds: CGRect,
        listOption: Int,
        windowID: Int,
        imageOption: Int,
    ): Pointer?

    fun CGDisplayCreateImage(displayID: Int): Pointer?

    fun CGMainDisplayID(): Int

    fun CGPreflightScreenCaptureAccess(): Boolean
    fun CGRequestScreenCaptureAccess(): Boolean

    fun CGImageRelease(image: Pointer?)
    fun CGImageGetWidth(image: Pointer): Long
    fun CGImageGetHeight(image: Pointer): Long
    fun CGImageGetBytesPerRow(image: Pointer): Long
    fun CGImageGetBitsPerPixel(image: Pointer): Long
    fun CGImageGetDataProvider(image: Pointer): Pointer
    fun CGDataProviderCopyData(provider: Pointer): Pointer?

    fun CGRectMakeWithDictionaryRepresentation(dict: Pointer, rect: CGRect): Boolean

    companion object {
        @JvmStatic
        val INSTANCE: CoreGraphicsLibrary by lazy {
            Native.load("ApplicationServices", CoreGraphicsLibrary::class.java)
        }
    }
}

/** CGWindowListOption */
object CGWindowListOption {
    const val ALL: Int = 0
    const val ON_SCREEN_ONLY: Int = 1 shl 0
    const val ON_SCREEN_ABOVE_WINDOW: Int = 1 shl 1
    const val ON_SCREEN_BELOW_WINDOW: Int = 1 shl 2
    const val INCLUDING_WINDOW: Int = 1 shl 3
    const val EXCLUDE_DESKTOP_ELEMENTS: Int = 1 shl 4
}

/** CGWindowImageOption */
object CGWindowImageOption {
    const val DEFAULT: Int = 0
    const val BOUNDS_IGNORE_FRAMING: Int = 1 shl 0
    const val SHOULD_BE_OPAQUE: Int = 1 shl 1
    const val ONLY_SHADOWS: Int = 1 shl 2
    const val BEST_RESOLUTION: Int = 1 shl 3
    const val NOMINAL_RESOLUTION: Int = 1 shl 4
}

const val K_CG_NULL_WINDOW_ID: Int = 0
