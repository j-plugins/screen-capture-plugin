package com.github.xepozz.screen.capture.service

sealed class CaptureSource {
    object FullScreen : CaptureSource() {
        override fun toString(): String = "Full Screen"
    }

    data class Window(val info: WindowInfo) : CaptureSource() {
        val id: Int get() = info.id
        override fun toString(): String = info.displayLabel
    }
}
