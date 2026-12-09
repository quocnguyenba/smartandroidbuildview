package com.quocnguyen.smartbuildview

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VirtualFile

/**
 * Navigate → Go to Module Build File: opens the build.gradle(.kts) of the module containing the
 * current file (editor or Project view selection).
 *
 * Walks up the folder tree instead of asking for the IDE module, so it also works for Gradle
 * source-set modules (`app.main`, whose content root is src/main) and for nested Gradle roots.
 */
class GoToModuleBuildFileAction : AnAction(), DumbAware {

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = findBuildFile(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val buildFile = findBuildFile(e) ?: return
        OpenFileDescriptor(project, buildFile).navigate(true)
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    private fun findBuildFile(e: AnActionEvent): VirtualFile? {
        val project = e.project ?: return null
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return null
        val fileIndex = ProjectFileIndex.getInstance(project)
        // Project files only: library sources would walk up into the Gradle cache.
        if (!fileIndex.isInContent(file)) return null

        var dir: VirtualFile? = if (file.isDirectory) file else file.parent
        while (dir != null && fileIndex.isInContent(dir)) {
            dir.findChild("build.gradle.kts")?.let { return it }
            dir.findChild("build.gradle")?.let { return it }
            dir = dir.parent
        }
        return null
    }
}
