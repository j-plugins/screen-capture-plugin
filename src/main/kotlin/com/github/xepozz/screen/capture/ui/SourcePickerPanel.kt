package com.github.xepozz.screen.capture.ui

import com.github.xepozz.screen.capture.ScreenCaptureBundle
import com.github.xepozz.screen.capture.nativeapi.NativeCapture
import com.github.xepozz.screen.capture.nativeapi.SCShimLib
import com.github.xepozz.screen.capture.service.CaptureSource
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.image.BufferedImage
import javax.swing.BorderFactory
import javax.swing.ButtonGroup
import javax.swing.JButton
import javax.swing.JScrollPane
import javax.swing.JToggleButton

/**
 * Chrome / Meet / Zoom-style source picker — a grid of thumbnails the user
 * picks from before a capture session starts. Click on a tile immediately
 * fires `onShare(source)` and the SessionPanel transitions to the capture
 * card. There is intentionally no "Share" confirmation step; the A/B period
 * established that click-to-start is the preferred UX.
 *
 * Thumbnails are static snapshots fetched via `sck_capture_thumbnail` on a
 * background pool; the Refresh button re-captures them.
 */
class SourcePickerPanel(
    private val onShare: (CaptureSource) -> Unit,
) : JBPanel<SourcePickerPanel>(BorderLayout()) {

    private val log = Logger.getInstance(SourcePickerPanel::class.java)

    private enum class Segment { WINDOWS, DISPLAYS }

    @Volatile private var activeSegment: Segment = Segment.WINDOWS

    // Tiles wrap horizontally with WrapLayout (a FlowLayout subclass that
    // reports correct preferredSize.height when wrapping). ScrollableTilesPanel
    // forces the panel width to match the viewport so the scroll stays
    // vertical-only regardless of tool-window width.
    private val gridPanel = ScrollableTilesPanel().apply {
        layout = WrapLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(8))
        border = JBUI.Borders.empty(8)
    }
    private val gridScroll = JBScrollPane(gridPanel).apply {
        border = BorderFactory.createEmptyBorder()
        verticalScrollBar.unitIncrement = JBUI.scale(16)
        horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
    }

    private val windowsToggle = JToggleButton(ScreenCaptureBundle.message("picker.windows"), true)
    private val displaysToggle = JToggleButton(ScreenCaptureBundle.message("picker.displays"), false)
    private val refreshButton = JButton(ScreenCaptureBundle.message("picker.refresh"))
    private val emptyLabel = JBLabel(ScreenCaptureBundle.message("picker.loading")).apply {
        horizontalAlignment = JBLabel.CENTER
    }

    init {
        border = JBUI.Borders.empty(8)
        add(buildHeader(), BorderLayout.NORTH)
        add(gridScroll, BorderLayout.CENTER)
        add(buildFooter(), BorderLayout.SOUTH)

        ButtonGroup().apply {
            add(windowsToggle)
            add(displaysToggle)
        }
        windowsToggle.addActionListener { switchSegment(Segment.WINDOWS) }
        displaysToggle.addActionListener { switchSegment(Segment.DISPLAYS) }
        refreshButton.addActionListener { refresh() }

        log.debug("SourcePickerPanel created")
        refresh()
    }

    private fun buildHeader(): JBPanel<*> = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        val title = JBLabel(ScreenCaptureBundle.message("picker.title")).apply {
            font = font.deriveFont(font.size2D + 2f)
            border = JBUI.Borders.emptyBottom(8)
        }
        val segments = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            add(windowsToggle)
            add(displaysToggle)
        }
        add(title, BorderLayout.NORTH)
        add(segments, BorderLayout.WEST)
    }

    private fun buildFooter(): JBPanel<*> = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
        border = JBUI.Borders.emptyTop(8)
        add(refreshButton)
    }

    private fun switchSegment(target: Segment) {
        if (activeSegment == target) return
        activeSegment = target
        refresh()
    }

    /**
     * Repopulate the grid for the active segment. Source enumeration is fast
     * (CG window list) but thumbnail capture goes through SCK / CG and can
     * take ~30–80 ms per source — both are pushed to a background pool so
     * the EDT stays responsive.
     */
    fun refresh() {
        log.debug("Picker refresh (segment=$activeSegment)")
        gridPanel.removeAll()
        gridPanel.add(emptyLabel)
        gridPanel.revalidate()
        gridPanel.repaint()

        AppExecutorUtil.getAppExecutorService().execute {
            val sources = enumerateSources()
            ApplicationManager.getApplication().invokeLater {
                gridPanel.removeAll()
                if (sources.isEmpty()) {
                    gridPanel.add(JBLabel(ScreenCaptureBundle.message("picker.empty")).apply {
                        horizontalAlignment = JBLabel.CENTER
                    })
                } else {
                    sources.forEach { src ->
                        val tile = SourceThumbnail(src) { onTileClicked(src) }
                        gridPanel.add(tile)
                        scheduleThumbnailLoad(src, tile)
                    }
                }
                gridPanel.revalidate()
                gridPanel.repaint()
            }
        }
    }

    private fun enumerateSources(): List<CaptureSource> = when (activeSegment) {
        Segment.WINDOWS -> runCatching { NativeCapture.listWindows() }
            .onFailure { log.warn("Failed to enumerate windows for picker", it) }
            .getOrDefault(emptyList())
            .map { CaptureSource.Window(it) }
        Segment.DISPLAYS -> listOf(CaptureSource.FullScreen)
    }

    private fun scheduleThumbnailLoad(source: CaptureSource, tile: SourceThumbnail) {
        AppExecutorUtil.getAppExecutorService().execute {
            val image = captureThumbnail(source)
            ApplicationManager.getApplication().invokeLater { tile.setImage(image) }
        }
    }

    private fun captureThumbnail(source: CaptureSource): BufferedImage? {
        val lib = SCShimLib.INSTANCE ?: return null
        val maxW = JBUI.scale(SourceThumbnail.THUMBNAIL_WIDTH * 2)
        val maxH = JBUI.scale(SourceThumbnail.THUMBNAIL_HEIGHT * 2)

        // Capture the bytes synchronously inside the callback while CFData is
        // still alive; copying to a heap-backed BufferedImage detaches us
        // from the native lifetime.
        var captured: BufferedImage? = null
        val cb = SCShimLib.FrameCallback { _, pixels, w, h, bytesPerRow ->
            if (pixels != null) {
                captured = NativeCapture.copyBgraToFreshImage(pixels, w, h, bytesPerRow)
            }
        }
        val sourceId: Int
        val isWindow: Int
        when (source) {
            is CaptureSource.FullScreen -> {
                sourceId = 0
                isWindow = 0
            }
            is CaptureSource.Window -> {
                sourceId = source.id
                isWindow = 1
            }
        }
        return try {
            val code = lib.sck_capture_thumbnail(sourceId, isWindow, maxW, maxH, cb, null)
            if (code != 0) log.warn("sck_capture_thumbnail($source) failed with code=$code")
            captured
        } catch (t: Throwable) {
            log.warn("sck_capture_thumbnail($source) threw", t)
            null
        }
    }

    private fun onTileClicked(source: CaptureSource) {
        log.info("Picker: clicked source=$source, starting capture")
        onShare(source)
    }
}
