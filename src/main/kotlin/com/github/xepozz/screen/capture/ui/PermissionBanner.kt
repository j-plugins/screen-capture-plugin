package com.github.xepozz.screen.capture.ui

import com.github.xepozz.screen.capture.ScreenCaptureBundle
import com.github.xepozz.screen.capture.permission.ScreenRecordingPermission
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Color
import javax.swing.JButton
import javax.swing.JTextArea

/**
 * Warning strip shown above the controls when Screen Recording is denied.
 *
 * Uses BorderLayout with a wrapping JTextArea in CENTER so the button is never
 * pushed off-screen and the message gains height (rather than being clipped)
 * when the tool window is narrow.
 */
class PermissionBanner : JBPanel<PermissionBanner>(BorderLayout(JBUI.scale(8), 0)) {

    private val message = JTextArea().apply {
        isEditable = false
        isFocusable = false
        lineWrap = true
        wrapStyleWord = true
        isOpaque = false
        border = null
        // Multi-line label must defer to the parent's width — otherwise its
        // intrinsic preferred width hugs the longest line and re-introduces the
        // clipping problem we're trying to solve.
        columns = 0
    }
    private val openSettingsButton = JButton(ScreenCaptureBundle.message("permission.banner.button"))

    init {
        border = JBUI.Borders.empty(6, 8)
        add(message, BorderLayout.CENTER)
        add(openSettingsButton, BorderLayout.EAST)
        openSettingsButton.addActionListener { ScreenRecordingPermission.openPrivacySettings() }
        update(granted = false)
    }

    fun update(granted: Boolean) {
        if (granted) {
            isVisible = false
            return
        }
        isVisible = true
        background = Color(0x55, 0x33, 0x10)
        isOpaque = true
        message.foreground = Color(0xFF, 0xEE, 0xAA)
        message.text = ScreenCaptureBundle.message("permission.banner.text")
    }
}
