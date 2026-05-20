package com.github.xepozz.screen.capture.nativeapi

import com.sun.jna.Structure

@Structure.FieldOrder("x", "y")
open class CGPoint : Structure() {
    @JvmField var x: Double = 0.0
    @JvmField var y: Double = 0.0
}

@Structure.FieldOrder("width", "height")
open class CGSize : Structure() {
    @JvmField var width: Double = 0.0
    @JvmField var height: Double = 0.0
}

@Structure.FieldOrder("origin", "size")
open class CGRect : Structure(), Structure.ByValue {
    @JvmField var origin: CGPoint = CGPoint()
    @JvmField var size: CGSize = CGSize()

    companion object {
        /**
         * CGRectNull — the empty rectangle. When passed to CGWindowListCreateImage
         * it instructs CoreGraphics to use the natural bounds of the captured window.
         */
        fun null_(): CGRect = CGRect().apply {
            origin.x = Double.POSITIVE_INFINITY
            origin.y = Double.POSITIVE_INFINITY
            size.width = 0.0
            size.height = 0.0
        }
    }
}
