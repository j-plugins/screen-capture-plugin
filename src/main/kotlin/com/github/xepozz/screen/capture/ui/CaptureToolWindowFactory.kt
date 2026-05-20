package com.github.xepozz.screen.capture.ui

import com.github.xepozz.screen.capture.ScreenCaptureBundle
import com.github.xepozz.screen.capture.editor.OpenInEditorAction
import com.github.xepozz.screen.capture.service.SessionController
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ex.ToolWindowEx
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.ContentManagerEvent
import com.intellij.ui.content.ContentManagerListener

/**
 * Factory for the Screen Capture tool window. Each Content tab owns one
 * `SessionController` + one `SessionPanel`; multiple tabs can run concurrent
 * captures. The "+ New capture" action creates additional Contents after this
 * factory has seeded the first one.
 *
 * Title bar holds two actions: `+ New capture` and `Open in Editor`. Drag-
 * and-drop / detach-to-floating-window attempts were tried and reverted —
 * the IntelliJ Platform's tool-window tab strip uses an internal JBTabs
 * configuration that does not honor `isTabDraggingEnabled`, and rewiring
 * the entire tab strip to a custom JBEditorTabs widget was deemed too
 * costly relative to the value delivered.
 */
class CaptureToolWindowFactory : ToolWindowFactory, DumbAware {

    private val log = Logger.getInstance(CaptureToolWindowFactory::class.java)

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        addCaptureContent(toolWindow, displayName = ScreenCaptureBundle.message("tab.defaultName"))

        toolWindow.setTitleActions(listOf(
            NewCaptureAction(toolWindow.id),
            OpenInEditorAction(toolWindow.id),
        ))

        toolWindow.contentManager.addContentManagerListener(object : ContentManagerListener {
            override fun selectionChanged(event: ContentManagerEvent) {
                log.debug("Screen Capture: active tab → ${event.content.displayName}")
            }
        })

        // Double-click-to-rename on tab titles. The installer is tied to the
        // tool window's disposable so it cleans up automatically when the
        // tool window is unregistered. The initial scan is deferred via
        // invokeLater because the tab strip's swing tree is populated by the
        // layout pass after createToolWindowContent returns.
        val renamer = CaptureTabRenamer(toolWindow)
        val parentDisposable = (toolWindow as? ToolWindowEx)?.disposable ?: toolWindow.contentManager
        Disposer.register(parentDisposable, renamer)
        ApplicationManager.getApplication().invokeLater {
            renamer.install()
        }
    }

    override suspend fun isApplicableAsync(project: Project): Boolean = SystemInfo.isMac

    override fun shouldBeAvailable(project: Project): Boolean = SystemInfo.isMac

    companion object {
        /**
         * Add a fresh Content (tab) to the given Screen Capture tool window.
         * Owns the SessionController lifetime via the Content's disposer
         * chain — closing the tab stops + disposes the capture loop.
         *
         * Exposed on the companion so the "+ New capture" action can call it
         * without re-implementing the wiring.
         */
        fun addCaptureContent(toolWindow: ToolWindow, displayName: String): Content {
            val session = SessionController()
            val panel = SessionPanel(session)
            return wireContent(toolWindow, panel, displayName)
        }

        /**
         * Variant of [addCaptureContent] that adopts a pre-existing
         * `SessionController + SessionPanel` pair. Used by the editor "Dock
         * back" action when a capture session was running as a FileEditor tab
         * and is being returned to the tool window — the SCK stream stays
         * live the whole time.
         */
        fun addCaptureContentExisting(
            toolWindow: ToolWindow,
            session: SessionController,
            panel: SessionPanel,
            displayName: String,
        ): Content = wireContent(toolWindow, panel, displayName)

        private fun wireContent(
            toolWindow: ToolWindow,
            panel: SessionPanel,
            displayName: String,
        ): Content {
            val content = ContentFactory.getInstance().createContent(panel, displayName, false)
            content.isCloseable = true
            content.setDisposer(Disposable { Disposer.dispose(panel.session) })
            panel.titleChangedListener = { name -> content.displayName = name }
            toolWindow.contentManager.addContent(content)
            toolWindow.contentManager.setSelectedContent(content, true)
            return content
        }
    }
}
