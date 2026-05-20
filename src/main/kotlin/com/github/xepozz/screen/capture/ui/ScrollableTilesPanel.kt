package com.github.xepozz.screen.capture.ui

import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import java.awt.Container
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Rectangle
import javax.swing.JScrollPane
import javax.swing.Scrollable
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import kotlin.math.max

/**
 * Container for the source picker tiles inside a `JBScrollPane`. Combined
 * with [WrapLayout] it wraps tiles horizontally to whatever space is
 * available, scrolls vertically only.
 *
 * Without `getScrollableTracksViewportWidth() = true`, FlowLayout would
 * compute its preferred width from the row that holds all the tiles in a
 * single line, forcing the scroll pane to render a horizontal scrollbar.
 *
 * Without [WrapLayout] (a FlowLayout subclass that overrides
 * `preferredLayoutSize` to account for row wrapping), the panel's preferred
 * height would be only one row tall — and subsequent rows would render
 * outside the panel's bounds, invisible.
 */
class ScrollableTilesPanel : JBPanel<ScrollableTilesPanel>(), Scrollable {

    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize

    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int =
        JBUI.scale(16)

    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int =
        if (orientation == SwingConstants.VERTICAL) visibleRect.height else visibleRect.width

    override fun getScrollableTracksViewportWidth(): Boolean = true

    override fun getScrollableTracksViewportHeight(): Boolean = false
}

/**
 * FlowLayout that computes preferred size assuming row wrapping at the
 * container's current width. Stock `FlowLayout.preferredLayoutSize` returns
 * the width needed to render every component in one row — useful for
 * non-wrapping flows, broken for vertical-scroll wrap pickers like ours.
 *
 * Adapted from the well-known Rob Camick recipe; see also
 * https://tips4java.wordpress.com/2008/11/06/wrap-layout/.
 */
class WrapLayout(
    align: Int = LEFT,
    hgap: Int = 0,
    vgap: Int = 0,
) : FlowLayout(align, hgap, vgap) {

    override fun preferredLayoutSize(target: Container): Dimension = layoutSize(target, true)

    override fun minimumLayoutSize(target: Container): Dimension {
        val minimum = layoutSize(target, false)
        minimum.width -= (hgap + 1)
        return minimum
    }

    private fun layoutSize(target: Container, preferred: Boolean): Dimension {
        synchronized(target.treeLock) {
            // Walk up the hierarchy looking for a non-zero width, in case the
            // immediate target hasn't been sized yet on the first layout pass.
            var container: Container = target
            while (container.size.width == 0 && container.parent != null) {
                container = container.parent
            }
            var targetWidth = container.size.width
            if (targetWidth == 0) targetWidth = Int.MAX_VALUE

            val insets = target.insets
            val horizontalInsetsAndGap = insets.left + insets.right + hgap * 2
            val maxWidth = targetWidth - horizontalInsetsAndGap

            val dim = Dimension(0, 0)
            var rowWidth = 0
            var rowHeight = 0

            for (i in 0 until target.componentCount) {
                val m = target.getComponent(i)
                if (!m.isVisible) continue
                val d = if (preferred) m.preferredSize else m.minimumSize

                if (rowWidth + d.width > maxWidth) {
                    addRow(dim, rowWidth, rowHeight)
                    rowWidth = 0
                    rowHeight = 0
                }
                if (rowWidth != 0) rowWidth += hgap
                rowWidth += d.width
                rowHeight = max(rowHeight, d.height)
            }
            addRow(dim, rowWidth, rowHeight)

            dim.width += horizontalInsetsAndGap
            dim.height += insets.top + insets.bottom + vgap * 2

            // Inside a JScrollPane (which our picker is) shave 2 px off the
            // width so the vertical scrollbar's appearance never re-triggers
            // a horizontal wrap calculation.
            val scrollPane = SwingUtilities.getAncestorOfClass(JScrollPane::class.java, target)
            if (scrollPane != null && target.isValid) {
                dim.width -= (hgap + 1)
            }
            return dim
        }
    }

    private fun addRow(dim: Dimension, rowWidth: Int, rowHeight: Int) {
        dim.width = max(dim.width, rowWidth)
        if (dim.height > 0) dim.height += vgap
        dim.height += rowHeight
    }
}
