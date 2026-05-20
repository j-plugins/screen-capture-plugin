package com.github.xepozz.screen.capture.ui

import com.github.xepozz.screen.capture.ScreenCaptureBundle
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.wm.ToolWindowManager

/**
 * Tool-window title action that adds a fresh capture tab. Registered in
 * `CaptureToolWindowFactory.setTitleActions(...)` so it appears as a "+"
 * icon in the Screen Capture tool window header.
 */
class NewCaptureAction(
    private val toolWindowId: String,
) : AnAction(
    ScreenCaptureBundle.messagePointer("action.NewCapture.text"),
    ScreenCaptureBundle.messagePointer("action.NewCapture.description"),
    AllIcons.General.Add,
), DumbAware {
    private val log = Logger.getInstance(NewCaptureAction::class.java)

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(toolWindowId)
            ?: return
        val content = CaptureToolWindowFactory.addCaptureContent(
            toolWindow,
            ScreenCaptureBundle.message("tab.newName"),
        )
        log.info("New capture tab created in '$toolWindowId': ${content.displayName}")
    }
}
