package com.github.xepozz.screen.capture.editor

import com.github.xepozz.screen.capture.service.SessionController
import com.github.xepozz.screen.capture.ui.SessionPanel
import com.intellij.testFramework.LightVirtualFile

/**
 * In-memory virtual file that hosts an existing [SessionController] +
 * [SessionPanel] pair in the editor area. Mounting one capture session as a
 * `FileEditor` lets the IDE treat it like any other editor tab — split, move
 * to other editor groups, detach into a separate window — for free, with no
 * additional plumbing on our side.
 *
 * The file's `name` is wired as the editor tab title. Calling
 * `rename(requestor, newName)` fires a property-change event that the
 * editor tab UI picks up automatically.
 *
 * Identity-based equals/hashCode: each session corresponds to a unique file
 * regardless of name collisions.
 */
class CaptureSessionFile(
    val sessionController: SessionController,
    val sessionPanel: SessionPanel,
    initialName: String,
) : LightVirtualFile(initialName) {

    // Note: `isWritable` is intentionally left at the LightVirtualFile default
    // (true). Setting it to `false` makes `rename()` throw inside
    // `LightVirtualFileBase.assertWritable`, which fires whenever a picker pick
    // inside an editor-hosted SessionPanel updates the tab title. We do not
    // write to disk — "writable" here only governs Platform mutation APIs we
    // never invoke.

    override fun equals(other: Any?): Boolean = this === other

    override fun hashCode(): Int = System.identityHashCode(this)
}
