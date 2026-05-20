package com.github.xepozz.screen.capture.editor

import com.github.xepozz.screen.capture.ScreenCaptureBundle
import com.github.xepozz.screen.capture.ui.SessionPanel
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.wm.ToolWindowManager

/**
 * Title-action that pops the currently-selected capture tab out of the
 * Screen Capture tool window and re-hosts it as a `FileEditor` tab in the
 * editor area. The session keeps streaming throughout — only the Swing
 * parent of the SessionPanel changes.
 *
 * Implementation:
 *   1. Resolve active Content via project + tool-window-id.
 *   2. `removeContent(content, dispose = false)` — extract without firing
 *      the disposer (controller stays alive).
 *   3. Replace the Content's now-dangling disposer with a no-op so any
 *      stray future `Disposer.dispose(content)` does not stop the session.
 *   4. Build a [CaptureSessionFile] holding the same controller + panel.
 *   5. Wire `panel.titleChangedListener` so renames hit the VirtualFile.
 *   6. Open via `FileEditorManager.openFile(file, focus = true)`.
 */
class OpenInEditorAction(
    private val toolWindowId: String,
) : AnAction(
    ScreenCaptureBundle.messagePointer("action.OpenInEditor.text"),
    ScreenCaptureBundle.messagePointer("action.OpenInEditor.description"),
    AllIcons.Actions.MoveTo2,
), DumbAware {
    private val log = Logger.getInstance(OpenInEditorAction::class.java)

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        val toolWindow = e.project?.let {
            ToolWindowManager.getInstance(it).getToolWindow(toolWindowId)
        }
        val cm = toolWindow?.contentManager
        val current = cm?.selectedContent
        e.presentation.isEnabled = current != null && current.component is SessionPanel
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(toolWindowId) ?: return
        val cm = toolWindow.contentManager
        val content = cm.selectedContent ?: return
        val panel = content.component as? SessionPanel ?: return
        val displayName = content.displayName ?: ScreenCaptureBundle.message("tab.defaultName")

        log.info("Open in editor: session=${panel.session.id}, title='$displayName'")

        // Neutralise the Content's disposer so disposal of the now-orphaned
        // Content object never reaches the SessionController. Swing-side
        // re-parenting happens implicitly when the FileEditor renders the
        // panel into its own container.
        content.setDisposer(com.intellij.openapi.Disposable { })
        cm.removeContent(content, false)

        val file = CaptureSessionFile(panel.session, panel, displayName)
        panel.titleChangedListener = { name -> file.rename(this, name) }
        FileEditorManager.getInstance(project).openFile(file, true)
    }
}
