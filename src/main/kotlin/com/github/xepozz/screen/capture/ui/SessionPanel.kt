package com.github.xepozz.screen.capture.ui

import com.github.xepozz.screen.capture.ScreenCaptureBundle
import com.github.xepozz.screen.capture.permission.ScreenRecordingPermission
import com.github.xepozz.screen.capture.service.CaptureSource
import com.github.xepozz.screen.capture.service.FrameListener
import com.github.xepozz.screen.capture.service.SessionController
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.ImageUtil
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.FlowLayout
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JOptionPane

/**
 * Top-level panel mounted inside one Content tab of the Screen Capture tool
 * window. Two display states managed by a CardLayout:
 *
 *   - **picker**: shows [SourcePickerPanel] until the user picks a source.
 *   - **capturing**: shows the live preview plus a Stop button. On Stop
 *     the card flips back to picker for re-selection inside the same tab.
 *
 * The host's title (Content.displayName, FileEditor VirtualFile.name, or
 * JFrame.title) is refreshed via [titleChangedListener] whenever the user
 * picks a source and on stop. Each host sets its own callback when wrapping
 * the panel — see [CaptureToolWindowFactory.addCaptureContent] /
 * `addCaptureContentExisting` and the editor / floating action paths.
 *
 * Multi-session isolation: one SessionPanel = one SessionController. The
 * panel can be re-parented between hosts (tool window → editor → floating
 * window) without restarting the SCK stream — see H4/H5.
 */
class SessionPanel(
    internal val session: SessionController,
) : JBPanel<SessionPanel>(BorderLayout()), FrameListener {

    private val log = thisLogger()

    /** Wired by the host (Content / FileEditor / JFrame) so source changes can update the tab/title. */
    var titleChangedListener: ((String) -> Unit)? = null

    private val permissionBanner = PermissionBanner()
    private val preview = CapturePanel()
    private val stopButton = JButton(ScreenCaptureBundle.message("session.stop"))
    private val fpsLabel = JBLabel(ScreenCaptureBundle.message("session.fpsEmpty"))
    private val pickerPanel = SourcePickerPanel(::onPickerShare)

    private enum class State { PICKER, CAPTURING }
    private val cards = CardLayout()
    private val cardContainer = JBPanel<JBPanel<*>>(cards)

    // Worker-side scaled-image pool — preserved from the pre-G7 layout. With
    // CardLayout swapping us out the pool stays valid because BufferedImages
    // are detached from Swing components.
    private val scaledPool = arrayOfNulls<BufferedImage>(2)
    private var nextScaledSlot: Int = 0

    init {
        border = JBUI.Borders.empty(6)
        add(permissionBanner, BorderLayout.NORTH)
        add(cardContainer, BorderLayout.CENTER)
        add(buildStatusBar(), BorderLayout.SOUTH)

        cardContainer.add(pickerPanel, State.PICKER.name)
        cardContainer.add(buildCaptureView(), State.CAPTURING.name)

        stopButton.addActionListener { onStopClicked() }
        showCard(State.PICKER)
        refreshPermissionState()
    }

    private fun buildCaptureView(): JBPanel<*> = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        val topBar = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.emptyBottom(6)
            add(JLabel(ScreenCaptureBundle.message("session.capturing")), BorderLayout.WEST)
            val right = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply {
                add(stopButton)
            }
            add(right, BorderLayout.EAST)
        }
        add(topBar, BorderLayout.NORTH)
        add(preview, BorderLayout.CENTER)
    }

    private fun buildStatusBar() = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 4)).apply {
        add(fpsLabel)
    }

    private fun showCard(target: State) {
        cards.show(cardContainer, target.name)
    }

    private fun refreshPermissionState() {
        permissionBanner.update(ScreenRecordingPermission.isGranted())
    }

    /** Picker callback — invoked when the user clicks a thumbnail (CLICK_TO_START) or presses Share (SELECT_AND_SHARE). */
    private fun onPickerShare(source: CaptureSource) {
        if (!ScreenRecordingPermission.isGranted()) {
            ScreenRecordingPermission.request()
            refreshPermissionState()
            JOptionPane.showMessageDialog(
                this,
                ScreenCaptureBundle.message("permission.dialog.message"),
                ScreenCaptureBundle.message("permission.dialog.title"),
                JOptionPane.WARNING_MESSAGE,
            )
            return
        }
        log.info("Picker → starting session for source=$source")
        // mode hint removed in H1; picker is always click-to-start now.
        titleChangedListener?.invoke(tabTitleFor(source))
        preview.setPlaceholder(ScreenCaptureBundle.message("session.waitingFrame"))
        showCard(State.CAPTURING)
        session.start(source, fps = 30, listener = this)
    }

    private fun onStopClicked() {
        log.info("Session stop clicked")
        session.stop()
        fpsLabel.text = ScreenCaptureBundle.message("session.fpsEmpty")
        showCard(State.PICKER)
        pickerPanel.refresh()
    }

    private fun tabTitleFor(source: CaptureSource): String = when (source) {
        is CaptureSource.FullScreen -> ScreenCaptureBundle.message("source.mainDisplay")
        is CaptureSource.Window -> {
            val label = source.info.displayLabel
            if (label.length > 30) label.substring(0, 27) + "…" else label
        }
    }

    // --- FrameListener (worker thread) ------------------------------------

    override fun onFrame(image: BufferedImage) {
        val targetW = preview.width
        val targetH = preview.height
        val scaled = scaleToFit(image, targetW, targetH)
        ApplicationManager.getApplication().invokeLater { preview.setFrame(scaled) }
    }

    override fun onFpsUpdate(fps: Double) {
        ApplicationManager.getApplication().invokeLater {
            fpsLabel.text = ScreenCaptureBundle.message("session.fpsFormat", "%.1f".format(fps))
        }
    }

    override fun onError(message: String) {
        ApplicationManager.getApplication().invokeLater {
            fpsLabel.text = "FPS: —"
            preview.setPlaceholder(message)
            showCard(State.PICKER)
            pickerPanel.refresh()
        }
    }

    // --- HiDPI-aware multi-step bilinear scaler (kept from G3 era) --------

    private fun scaleToFit(src: BufferedImage, targetW: Int, targetH: Int): BufferedImage {
        if (targetW <= 0 || targetH <= 0) return src
        val srcW = src.width
        val srcH = src.height
        val scale = minOf(targetW.toDouble() / srcW, targetH.toDouble() / srcH)
        val logicalW = maxOf(1, (srcW * scale).toInt())
        val logicalH = maxOf(1, (srcH * scale).toInt())

        val gc = preview.graphicsConfiguration
        val sx = gc?.defaultTransform?.scaleX ?: 1.0
        val sy = gc?.defaultTransform?.scaleY ?: 1.0
        val physicalTargetW = maxOf(1, (logicalW * sx).toInt())
        val physicalTargetH = maxOf(1, (logicalH * sy).toInt())

        var current: BufferedImage = src
        var cw = srcW
        var ch = srcH
        while (cw > physicalTargetW * 2 && ch > physicalTargetH * 2) {
            cw /= 2
            ch /= 2
            val step = BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB)
            val sg = step.createGraphics()
            try {
                sg.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR,
                )
                sg.drawImage(current, 0, 0, cw, ch, null)
            } finally {
                sg.dispose()
            }
            current = step
        }

        val slot = nextScaledSlot
        nextScaledSlot = (nextScaledSlot + 1) and 1
        var dst = scaledPool[slot]
        if (dst == null || dst.width != logicalW || dst.height != logicalH) {
            dst = ImageUtil.createImage(gc, logicalW, logicalH, BufferedImage.TYPE_INT_ARGB)
            scaledPool[slot] = dst
        }
        val g = dst.createGraphics()
        try {
            g.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR,
            )
            g.drawImage(current, 0, 0, logicalW, logicalH, null)
        } finally {
            g.dispose()
        }
        return dst
    }
}
