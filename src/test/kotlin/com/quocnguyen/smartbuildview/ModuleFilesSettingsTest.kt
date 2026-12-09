package com.quocnguyen.smartbuildview

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/**
 * Tests for ModuleFilesSettings state management.
 */
class ModuleFilesSettingsTest {

    @Test
    fun `test default state values`() {
        val state = ModuleFilesSettings().state

        assertTrue(state.showBuildGradle, "Build gradle files should be shown by default")
        assertTrue(state.showProguardRules, "Proguard rules should be shown by default")
        assertTrue(state.showConsumerRules, "Consumer rules should be shown by default")
        assertTrue(state.showBuildConfig, "Build config should be shown by default")
        assertTrue(state.showManifests, "Manifests should be shown by default")
        assertTrue(state.showKotlinJava, "Kotlin/Java files should be shown by default")
        assertTrue(state.showRes, "Resources should be shown by default")
        assertTrue(state.showAssets, "Assets should be shown by default")
        assertFalse(state.showOtherFiles, "Other files should be hidden by default")
    }

    @Test
    fun `test loading custom state replaces default state`() {
        val settings = ModuleFilesSettings()
        settings.loadState(ModuleFilesSettings.State(showBuildGradle = false, showOtherFiles = true))

        assertFalse(settings.state.showBuildGradle)
        assertTrue(settings.state.showOtherFiles)
        assertTrue(settings.state.showManifests, "Unspecified values keep their defaults")
    }

    @Test
    fun `test loaded project state is marked initialized so it is always saved`() {
        // Settings saved by older versions have no marker; loading them must keep them (not re-apply app defaults).
        val settings = ModuleFilesSettings()
        settings.loadState(ModuleFilesSettings.State(showRes = false, initialized = false))

        assertTrue(settings.state.initialized)
        assertFalse(settings.state.showRes)
        assertFalse(ModuleFilesSettings.State().initialized, "Marker must differ from the default to be written")
    }

    @Test
    fun `test every setting appears exactly once in the shared UI option list`() {
        val listed = SETTING_GROUPS.flatMap { (_, options) -> options.map { it.property.name } }
        val stateProperties = ModuleFilesSettings.State::class.java.declaredFields.map { it.name } - "initialized"

        assertEquals(listed.size, listed.toSet().size, "Duplicate option")
        assertEquals(stateProperties.toSet(), listed.toSet(), "Every State flag needs a UI option")
    }

    @Test
    fun `test option properties read and write state`() {
        val state = ModuleFilesSettings.State()
        val option = SETTING_GROUPS.flatMap { it.second }.first { it.property == ModuleFilesSettings.State::showRes }

        option.property.set(state, false)
        assertFalse(state.showRes)
    }
}
