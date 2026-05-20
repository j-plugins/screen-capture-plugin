package com.github.xepozz.screen.capture.ui

import com.github.xepozz.screen.capture.ScreenCaptureBundle
import com.github.xepozz.screen.capture.service.CaptureSource
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.SwingConstants

/**
 * One tile in the [SourcePickerPanel] grid — a small preview image with the
 * source name below. Three visual states:
 *
 *   - default: panel-colour background, no border
 *   - hovered: faintly highlighted border
 *   - selected: focus-coloured border (only used in SELECT_AND_SHARE mode)
 *
 * Click handling is delegated to the parent picker.
 */
class SourceThumbnail(
    val source: CaptureSource,
    private val onClick: () -> Unit,
) : JBPanel<SourceThumbnail>(BorderLayout()) {

    private val nameLabel: JBLabel = JBLabel(sourceLabel(source))

    @Volatile private var image: BufferedImage? = null
    @Volatile var selected: Boolean = false
        set(value) {
            field = value
            repaint()
        }
    @Volatile private var hovered: Boolean = false

    init {
        nameLabel.horizontalAlignment = SwingConstants.CENTER
        nameLabel.border = JBUI.Borders.empty(4, 6)
        add(nameLabel, BorderLayout.SOUTH)

        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        preferredSize = JBUI.size(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT + LABEL_HEIGHT)
        isOpaque = false

        addMouseListener(object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) {
                hovered = true
                repaint()
            }

            override fun mouseExited(e: MouseEvent) {
                hovered = false
                repaint()
            }

            override fun mouseClicked(e: MouseEvent) {
                onClick()
            }
        })
    }

    fun setImage(img: BufferedImage?) {
        this.image = img
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val g2 = g as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

        val areaH = height - LABEL_HEIGHT
        val arc = JBUI.scale(10)

        // Tile background
        g2.color = when {
            selected -> UIUtil.getListSelectionBackground(true)
            hovered -> UIUtil.getPanelBackground().brighter()
            else -> SUBTLE_BACKGROUND
        }
        g2.fillRoundRect(0, 0, width, areaH, arc, arc)

        // Border for selected / hovered state
        if (selected || hovered) {
            val strokeWidth = if (selected) 2 else 1
            g2.stroke = BasicStroke(strokeWidth.toFloat())
            g2.color = if (selected) UIUtil.getFocusedBorderColor() else UIUtil.getBoundsColor()
            val inset = strokeWidth / 2f
            g2.drawRoundRect(
                inset.toInt(),
                inset.toInt(),
                width - 1 - strokeWidth,
                areaH - 1 - strokeWidth,
                arc,
                arc,
            )
        }

        // Image (if loaded)
        val img = image
        if (img != null) {
            val pad = JBUI.scale(8)
            val iw = img.width.toDouble()
            val ih = img.height.toDouble()
            val cw = (width - 2 * pad).toDouble()
            val ch = (areaH - 2 * pad).toDouble()
            if (iw > 0 && ih > 0 && cw > 0 && ch > 0) {
                val scale = minOf(cw / iw, ch / ih)
                val dw = (iw * scale).toInt()
                val dh = (ih * scale).toInt()
                val dx = pad + ((cw - dw) / 2).toInt()
                val dy = pad + ((ch - dh) / 2).toInt()
                g2.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR,
                )
                g2.drawImage(img, dx, dy, dw, dh, null)
            }
        } else {
            // Placeholder while loading
            g2.color = UIUtil.getInactiveTextColor()
            val text = ScreenCaptureBundle.message("thumbnail.loading")
            val fm = g2.fontMetrics
            val tx = (width - fm.stringWidth(text)) / 2
            val ty = (areaH + fm.ascent) / 2 - fm.descent
            g2.drawString(text, tx, ty)
        }
    }

    companion object {
        const val THUMBNAIL_WIDTH = 160
        const val THUMBNAIL_HEIGHT = 90
        const val LABEL_HEIGHT = 24

        private val SUBTLE_BACKGROUND = Color(0x2A, 0x2A, 0x2A)

        private fun sourceLabel(source: CaptureSource): String = when (source) {
            is CaptureSource.FullScreen -> ScreenCaptureBundle.message("source.mainDisplay")
            is CaptureSource.Window -> source.info.displayLabel
        }
    }
}
