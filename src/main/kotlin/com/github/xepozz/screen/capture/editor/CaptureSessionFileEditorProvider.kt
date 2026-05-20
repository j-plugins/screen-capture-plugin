package com.github.xepozz.screen.capture.editor

import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/**
 * Registers [CaptureSessionFileEditor] as the editor for
 * [CaptureSessionFile] instances. Returns `HIDE_DEFAULT_EDITOR` so the
 * Platform does not also try to open a generic text editor for the
 * in-memory file.
 */
class CaptureSessionFileEditorProvider : FileEditorProvider, DumbAware {

    override fun accept(project: Project, file: VirtualFile): Boolean = file is CaptureSessionFile

    override fun createEditor(project: Project, file: VirtualFile): FileEditor {
        require(file is CaptureSessionFile) {
            "CaptureSessionFileEditorProvider.createEditor called with ${file::class}"
        }
        return CaptureSessionFileEditor(file)
    }

    override fun getEditorTypeId(): String = "screencapture-session"

    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}
