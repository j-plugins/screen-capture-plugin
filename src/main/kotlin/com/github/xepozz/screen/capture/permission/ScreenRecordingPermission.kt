package com.github.xepozz.screen.capture.permission

import com.github.xepozz.screen.capture.nativeapi.CoreGraphicsLibrary
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.util.SystemInfo
import java.awt.Desktop
import java.net.URI

/**
 * Wraps the macOS TCC (Transparency, Consent, and Control) screen recording
 * permission gate. After the user grants permission in System Settings the
 * change only takes effect on next IDE launch — that's a kernel-level
 * limitation of TCC, not a plugin bug.
 */
object ScreenRecordingPermission {

    private val log = thisLogger()

    fun isGranted(): Boolean {
        if (!SystemInfo.isMac) return false
        return try {
            CoreGraphicsLibrary.INSTANCE.CGPreflightScreenCaptureAccess()
        } catch (t: Throwable) {
            log.warn("CGPreflightScreenCaptureAccess failed", t)
            false
        }
    }

    /**
     * Triggers the system permission prompt. The dialog appears asynchronously
     * and the return value reflects the *current* state, not the user's choice.
     */
    fun request(): Boolean {
        if (!SystemInfo.isMac) return false
        return try {
            CoreGraphicsLibrary.INSTANCE.CGRequestScreenCaptureAccess()
        } catch (t: Throwable) {
            log.warn("CGRequestScreenCaptureAccess failed", t)
            false
        }
    }

    fun openPrivacySettings() {
        if (!SystemInfo.isMac) return
        try {
            Desktop.getDesktop().browse(
                URI("x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture"),
            )
        } catch (t: Throwable) {
            log.warn("Failed to open Privacy & Security settings", t)
        }
    }
}
