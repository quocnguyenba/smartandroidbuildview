package com.quocnguyen.smartbuildview

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import java.awt.Font

/**
 * Tool window on the right bar with instant-apply toggles for the "Android + Build" view.
 */
class AndroidBuildSettingsToolWindowFactory : ToolWindowFactory, DumbAware {

    companion object {
        /** Tool window id from plugin.xml. Kept stable: the IDE persists each user's window layout under it. */
        const val ID = "Build View Settings"
        const val TITLE = "Android + Build Settings"
    }

    // Display name shown on the stripe and in View → Tool Windows (the id itself stays unchanged).
    override fun init(toolWindow: ToolWindow) {
        toolWindow.stripeTitle = TITLE
    }

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val settings = ModuleFilesSettings.getInstance(project)

        val settingsPanel = panel {
            row {
                label(TITLE).applyToComponent {
                    font = font.deriveFont(Font.BOLD, font.size + 2f)
                }
            }
            for ((title, options) in SETTING_GROUPS) {
                group(title) {
                    for (option in options) {
                        row {
                            checkBox(option.label)
                                // Binding getter is what reset() re-reads when settings change elsewhere.
                                .bindSelected({ option.property.get(settings.state) }, {})
                                .applyToComponent {
                                    // ActionListener fires only on user clicks, not on reset(), so no feedback loop.
                                    addActionListener {
                                        option.property.set(settings.state, isSelected)
                                        ModuleFilesSettings.notifyChanged(project)
                                    }
                                }
                        }
                    }
                }
            }
            row {
                button("Use as Default for New Projects") { ModuleFilesSettings.saveAsDefaults(project) }
                    .comment("Projects without their own settings start with these toggles.")
            }
        }
        settingsPanel.border = JBUI.Borders.empty(12)

        // Keep checkboxes in sync with changes made from the Settings dialog or the gear menu.
        project.messageBus.connect(toolWindow.disposable)
            .subscribe(ModuleFilesSettings.TOPIC, Runnable { settingsPanel.reset() })

        val scrollPane = JBScrollPane(settingsPanel).apply {
            border = null
            isOpaque = false
        }
        val content = ContentFactory.getInstance().createContent(scrollPane, "", false)
        content.isCloseable = false
        toolWindow.contentManager.addContent(content)
    }

    // Only expose the settings tool window for Android projects, matching the
    // visibility of the "Android + Build" project view it configures.
    override fun shouldBeAvailable(project: Project): Boolean =
        AndroidProjectDetector.isAndroidProject(project)
}
