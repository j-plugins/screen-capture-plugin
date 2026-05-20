package com.github.xepozz.screen.capture.editor

import com.github.xepozz.screen.capture.ui.CaptureToolWindowFactory
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.wm.ToolWindowManager

/**
 * Returns a capture session hosted as a `FileEditor` tab back to the
 * Screen Capture tool window without restarting the SCK stream.
 *
 * Available in the editor tab context-menu (via plugin.xml registration in
 * `EditorTabPopupMenu`) — `update()` greys it out unless the active editor
 * is a [CaptureSessionFileEditor].
 *
 * Implementation:
 *   1. Find the selected `CaptureSessionFileEditor` for the active project.
 *   2. Mark it `disposeControllerOnClose = false` so the upcoming close
 *      does not stop the session.
 *   3. `FileEditorManager.closeFile(file)` — Swing-detaches the panel.
 *   4. Add a fresh Content in the tool window via
 *      `CaptureToolWindowFactory.addCaptureContentExisting(...)` reusing
 *      the same controller + panel.
 */
class DockBackToToolWindowAction : AnAction(), DumbAware {

    private val log = Logger.getInstance(DockBackToToolWindowAction::class.java)

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        val project = e.project
        val editor = project?.let {
            FileEditorManager.getInstance(it).selectedEditor
        }
        e.presentation.isEnabledAndVisible = editor is CaptureSessionFileEditor
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val fem = FileEditorManager.getInstance(project)
        val editor = fem.selectedEditor as? CaptureSessionFileEditor ?: return
        val file = editor.sessionFile
        val panel = file.sessionPanel
        val session = file.sessionController
        val displayName = file.name

        log.info("Dock back to tool window: session=${session.id}, title='$displayName'")

        editor.disposeControllerOnClose = false
        fem.closeFile(file)

        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow("Screen Capture")
        if (toolWindow == null) {
            log.warn("Screen Capture tool window unavailable; session is still alive but unparented")
            return
        }
        toolWindow.show {
            CaptureToolWindowFactory.addCaptureContentExisting(toolWindow, session, panel, displayName)
        }
    }
}
