package com.github.xepozz.screen.capture.ui

import com.github.xepozz.screen.capture.ScreenCaptureBundle
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.swing.JPanel

/**
 * Single-frame preview panel. The latest frame is held as a soft volatile
 * reference and drawn scaled-to-fit on each EDT repaint.
 */
class CapturePanel : JPanel() {

    @Volatile private var currentFrame: BufferedImage? = null
    @Volatile private var placeholder: String = ScreenCaptureBundle.message("capture.placeholder")

    init {
        background = Color(0x1E, 0x1E, 0x1E)
        isOpaque = true
        preferredSize = JBUI.size(640, 360)
    }

    fun setFrame(image: BufferedImage) {
        currentFrame = image
        repaint()
    }

    fun setPlaceholder(text: String) {
        placeholder = text
        currentFrame = null
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val g2 = g as Graphics2D
        g2.color = background
        g2.fillRect(0, 0, width, height)

        val img = currentFrame
        if (img == null) {
            g2.color = Color(0xAA, 0xAA, 0xAA)
            val fm = g2.fontMetrics
            val text = placeholder
            val tx = (width - fm.stringWidth(text)) / 2
            val ty = (height + fm.ascent) / 2
            g2.drawString(text, tx, ty)
            return
        }

        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        val cw = width.toDouble()
        val ch = height.toDouble()
        val iw = img.width.toDouble()
        val ih = img.height.toDouble()
        if (iw <= 0 || ih <= 0) return
        val scale = minOf(cw / iw, ch / ih)
        val dw = (iw * scale).toInt()
        val dh = (ih * scale).toInt()
        val dx = ((cw - dw) / 2).toInt()
        val dy = ((ch - dh) / 2).toInt()
        g2.drawImage(img, dx, dy, dw, dh, null)
    }
}
