package com.quocnguyen.smartbuildview

import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.panel

/**
 * Settings → Tools → Android + Build.
 * isModified / apply / reset come from [BoundConfigurable] via the checkbox bindings.
 */
class AndroidBuildViewConfigurable(private val project: Project) : BoundConfigurable("Android + Build") {

    private val settings = ModuleFilesSettings.getInstance(project)

    override fun createPanel(): DialogPanel = panel {
        for ((title, options) in SETTING_GROUPS) {
            group(title) {
                for (option in options) {
                    row {
                        checkBox(option.label).bindSelected(
                            { option.property.get(settings.state) },
                            { option.property.set(settings.state, it) }
                        )
                    }
                }
            }
        }
    }

    override fun apply() {
        super.apply()
        ModuleFilesSettings.notifyChanged(project)
    }
}
