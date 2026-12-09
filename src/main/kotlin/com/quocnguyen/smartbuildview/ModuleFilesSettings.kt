package com.quocnguyen.smartbuildview

import com.intellij.ide.projectView.ProjectView
import com.intellij.openapi.components.*
import com.intellij.openapi.project.Project
import com.intellij.util.messages.Topic
import kotlin.reflect.KMutableProperty1

/**
 * Persistent settings for the "Android + Build" view.
 * Stores which file types should be shown or hidden.
 */
@Service(Service.Level.PROJECT)
@State(
    name = "ModuleFilesSettings",
    storages = [Storage("moduleFilesSettings.xml")]
)
class ModuleFilesSettings : PersistentStateComponent<ModuleFilesSettings.State> {

    data class State(
        // Source folders
        var showKotlinJava: Boolean = true,
        var showRes: Boolean = true,
        var showAssets: Boolean = true,
        var showTestSources: Boolean = false,
        var showAndroidTestSources: Boolean = false,

        // Configuration files
        var showManifests: Boolean = true,
        var showBuildGradle: Boolean = true,
        var showProguardRules: Boolean = true,
        var showConsumerRules: Boolean = true,
        var showGitignore: Boolean = false,

        // Generated content
        var showBuildConfig: Boolean = true,
        var showGeneratedFolders: Boolean = false,

        // Other
        var showAllFolders: Boolean = false,
        var showOtherFiles: Boolean = false,
        var showExternalLibraries: Boolean = false
    )

    private var myState = State()

    override fun getState(): State = myState

    override fun loadState(state: State) {
        myState = state
    }

    companion object {
        /** Call after mutating the state: refreshes the project view and notifies every settings UI. */
        fun notifyChanged(project: Project) {
            project.messageBus.syncPublisher(TOPIC).run()
            ProjectView.getInstance(project).refresh()
        }

        /** Fired after any setting changes, so open settings UIs can re-sync their checkboxes. */
        val TOPIC: Topic<Runnable> = Topic.create("Android + Build settings changed", Runnable::class.java)

        fun getInstance(project: Project): ModuleFilesSettings = project.service()
    }
}

class SettingOption(val label: String, val property: KMutableProperty1<ModuleFilesSettings.State, Boolean>)

/** Single source of truth for every settings UI: tool window, Settings dialog and the Project view gear menu. */
val SETTING_GROUPS: List<Pair<String, List<SettingOption>>> = listOf(
    "Source Folders" to listOf(
        SettingOption("Show kotlin+java sources", ModuleFilesSettings.State::showKotlinJava),
        SettingOption("Show res folder", ModuleFilesSettings.State::showRes),
        SettingOption("Show assets folder", ModuleFilesSettings.State::showAssets),
        SettingOption("Show test sources", ModuleFilesSettings.State::showTestSources),
        SettingOption("Show androidTest sources", ModuleFilesSettings.State::showAndroidTestSources),
    ),
    "Configuration Files" to listOf(
        SettingOption("Show AndroidManifest.xml", ModuleFilesSettings.State::showManifests),
        SettingOption("Show build.gradle files", ModuleFilesSettings.State::showBuildGradle),
        SettingOption("Show proguard-rules.pro", ModuleFilesSettings.State::showProguardRules),
        SettingOption("Show consumer-rules.pro", ModuleFilesSettings.State::showConsumerRules),
        SettingOption("Show .gitignore", ModuleFilesSettings.State::showGitignore),
    ),
    "Generated Content" to listOf(
        SettingOption("Show BuildConfig.java", ModuleFilesSettings.State::showBuildConfig),
        SettingOption("Show build folder", ModuleFilesSettings.State::showGeneratedFolders),
    ),
    "Other" to listOf(
        SettingOption("Show all other folders", ModuleFilesSettings.State::showAllFolders),
        SettingOption("Show other files", ModuleFilesSettings.State::showOtherFiles),
        SettingOption("Show external libraries", ModuleFilesSettings.State::showExternalLibraries),
    ),
)
