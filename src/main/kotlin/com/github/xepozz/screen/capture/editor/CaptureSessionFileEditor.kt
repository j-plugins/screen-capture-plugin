package com.github.xepozz.screen.capture.editor

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorLocation
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import java.beans.PropertyChangeListener
import javax.swing.JComponent

/**
 * `FileEditor` host for one capture session. The session's [SessionPanel]
 * is reused (re-parented) — capture continues uninterrupted across the
 * tool-window-to-editor move. When the editor is closed the
 * [SessionController] is disposed (stops SCK + executor).
 */
class CaptureSessionFileEditor(
    val sessionFile: CaptureSessionFile,
) : UserDataHolderBase(), FileEditor {

    private val log = Logger.getInstance(CaptureSessionFileEditor::class.java)

    /**
     * Cleared by [DockBackToToolWindowAction] and the symmetric floating-
     * window dock-back so closing the file does NOT stop the underlying
     * SCK stream when the session is merely being moved between hosts.
     */
    @Volatile var disposeControllerOnClose: Boolean = true

    init {
        log.info("FileEditor opened for session: ${sessionFile.sessionController.id}")
    }

    override fun getComponent(): JComponent = sessionFile.sessionPanel

    override fun getPreferredFocusedComponent(): JComponent = sessionFile.sessionPanel

    override fun getName(): String = sessionFile.name

    override fun getFile(): VirtualFile = sessionFile

    override fun setState(state: FileEditorState) {
        // No editor state to restore — sessions are live, not persisted.
    }

    override fun isModified(): Boolean = false

    override fun isValid(): Boolean = true

    override fun addPropertyChangeListener(listener: PropertyChangeListener) {
        // No properties on this editor mutate during its lifetime — tab
        // title changes go through VirtualFile.rename() instead.
    }

    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit

    override fun getCurrentLocation(): FileEditorLocation? = null

    override fun dispose() {
        if (disposeControllerOnClose) {
            log.info("FileEditor disposing — stopping session ${sessionFile.sessionController.id}")
            Disposer.dispose(sessionFile.sessionController)
        } else {
            log.info("FileEditor disposing without stopping session ${sessionFile.sessionController.id} (move in progress)")
        }
    }
}
