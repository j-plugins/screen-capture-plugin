package com.github.xepozz.screen.capture.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.wm.ToolWindow
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.JBTextField
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentManagerEvent
import com.intellij.ui.content.ContentManagerListener
import com.intellij.openapi.ui.popup.JBPopupFactory
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.Point
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.SwingUtilities

/**
 * Enables double-click-to-rename on Screen Capture tool window tabs.
 *
 * Approach: walk the Swing tree under the tool window's ContentManager
 * component to find `ContentTabLabel` instances (the JLabel-derived class
 * that renders each tab title), bind each label to its [Content] via the
 * label's `getContent()` accessor (reflection — the class is in IntelliJ's
 * internal package `com.intellij.openapi.wm.impl.content`), and attach a
 * `MouseAdapter` that opens an inline rename popup on left-double-click.
 *
 * The "in place" rendering effect is achieved with a [JBPopupFactory] popup
 * anchored to the label's top-left via [RelativePoint] — visually the
 * JBTextField sits exactly where the label was, but we never have to mutate
 * the JBTabs internal layout (which previously made drag-and-drop tabs
 * impractical in I4/J2).
 *
 * Lifecycle: install via [install] after the tool window is fully painted
 * (use `invokeLater`). Register as a `Disposable` against
 * `toolWindow.disposable` for automatic teardown — disposal removes the
 * `ContentManagerListener` and detaches any installed MouseAdapters that
 * still have a live label.
 */
class CaptureTabRenamer(
    private val toolWindow: ToolWindow,
) : Disposable {

    private val log = Logger.getInstance(CaptureTabRenamer::class.java)

    /** Labels we've already wired up — used to avoid double-attachment on re-scan. */
    private val attachedLabels = mutableSetOf<JComponent>()

    /** MouseAdapters we installed, indexed by the label, so dispose() can remove them. */
    private val installedListeners = mutableMapOf<JComponent, MouseAdapter>()

    private val contentManagerListener = object : ContentManagerListener {
        override fun contentAdded(event: ContentManagerEvent) {
            // Tab label for the new content is created in the strip layout pass;
            // defer the rescan so we see it after Swing finishes adding it.
            ApplicationManager.getApplication().invokeLater {
                scanAndAttach()
            }
        }
    }

    /**
     * Idempotent: scans the current tool window swing tree for tab labels,
     * attaches double-click listeners to any new ones, and subscribes to
     * future Content additions.
     */
    fun install() {
        toolWindow.contentManager.addContentManagerListener(contentManagerListener)
        scanAndAttach()
    }

    override fun dispose() {
        toolWindow.contentManager.removeContentManagerListener(contentManagerListener)
        installedListeners.forEach { (label, listener) ->
            label.removeMouseListener(listener)
        }
        installedListeners.clear()
        attachedLabels.clear()
    }

    private fun scanAndAttach() {
        val root = toolWindow.contentManager.component
        val labels = findTabLabels(root)
        var newlyAttached = 0
        for (label in labels) {
            if (label in attachedLabels) continue
            val content = contentOf(label) ?: continue
            attachListener(label, content)
            attachedLabels.add(label)
            newlyAttached++
        }
        if (newlyAttached > 0) {
            log.info("CaptureTabRenamer: attached double-click rename to $newlyAttached tab label(s) (total tracked: ${attachedLabels.size})")
        }
    }

    private fun findTabLabels(root: Component): List<JComponent> {
        val out = mutableListOf<JComponent>()
        val stack = ArrayDeque<Component>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val c = stack.removeFirst()
            if (c is JComponent && c.javaClass.simpleName.endsWith("ContentTabLabel")) {
                out.add(c)
            }
            if (c is Container) {
                for (child in c.components) {
                    stack.addLast(child)
                }
            }
        }
        return out
    }

    /**
     * Reflectively extract the [Content] this label represents.
     * `ContentTabLabel.getContent()` returns the bound content; the method
     * is part of the internal-but-stable `BaseLabel` hierarchy.
     */
    private fun contentOf(label: JComponent): Content? {
        return try {
            val m = label.javaClass.getMethod("getContent")
            m.invoke(label) as? Content
        } catch (e: NoSuchMethodException) {
            log.warn("CaptureTabRenamer: tab label class ${label.javaClass.name} has no getContent() — rename disabled for this tab", e)
            null
        } catch (e: ClassCastException) {
            log.warn("CaptureTabRenamer: getContent() on ${label.javaClass.name} returned unexpected type — rename disabled for this tab", e)
            null
        } catch (e: Exception) {
            log.warn("CaptureTabRenamer: reflection failed on ${label.javaClass.name} — rename disabled for this tab", e)
            null
        }
    }

    private fun attachListener(label: JComponent, content: Content) {
        val adapter = object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount != 2 || !SwingUtilities.isLeftMouseButton(e)) return
                // Skip clicks on the close-button safe zone (right edge of label).
                if (e.x >= label.width - CLOSE_BUTTON_INSET) {
                    log.debug("CaptureTabRenamer: double-click within close-button zone — ignored")
                    return
                }
                log.debug("CaptureTabRenamer: double-click on tab '${content.displayName}'")
                showRenamePopup(content, label)
            }
        }
        label.addMouseListener(adapter)
        installedListeners[label] = adapter
    }

    private fun showRenamePopup(content: Content, anchor: JComponent) {
        val currentName = content.displayName ?: ""
        val textField = JBTextField(currentName).apply {
            selectAll()
            preferredSize = Dimension(
                maxOf(anchor.width, MIN_POPUP_WIDTH),
                anchor.height.takeIf { it > 0 } ?: preferredSize.height,
            )
        }

        var cancelled = false

        val popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(textField, textField)
            .setRequestFocus(true)
            .setCancelOnClickOutside(true)
            .setCancelOnOtherWindowOpen(true)
            .setResizable(false)
            .setMovable(false)
            .setShowBorder(true)
            .setShowShadow(true)
            .createPopup()

        fun commit() {
            val newName = textField.text?.trim().orEmpty()
            if (newName.isEmpty()) {
                log.debug("CaptureTabRenamer: rename rejected (empty name) for '${content.displayName}'")
                popup.cancel()
                return
            }
            if (newName == content.displayName) {
                popup.cancel()
                return
            }
            val sessionId = (content.component as? SessionPanel)?.session?.id ?: "?"
            log.info("CaptureTabRenamer: tab rename: '${content.displayName}' → '$newName' (session=$sessionId)")
            content.displayName = newName
            popup.cancel()
        }

        textField.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                when (e.keyCode) {
                    KeyEvent.VK_ENTER -> {
                        e.consume()
                        commit()
                    }
                    KeyEvent.VK_ESCAPE -> {
                        e.consume()
                        cancelled = true
                        popup.cancel()
                    }
                }
            }
        })

        textField.addFocusListener(object : FocusAdapter() {
            override fun focusLost(e: FocusEvent) {
                if (cancelled || !popup.isVisible) return
                commit()
            }
        })

        popup.show(RelativePoint(anchor, Point(0, 0)))
    }

    companion object {
        /** Right-edge inset (px) that we treat as the close-button safe zone. */
        private const val CLOSE_BUTTON_INSET = 16

        /** Minimum width of the inline rename text field. */
        private const val MIN_POPUP_WIDTH = 140
    }
}
