package com.quocnguyen.smartbuildview

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DetectionTest {

    @Test
    fun androidPluginKinds() {
        assertEquals(setOf("application"), androidPluginKinds("""id("com.android.application")"""))
        assertEquals(setOf("library"), androidPluginKinds("alias(libs.plugins.android.library)"))
        assertEquals(setOf("test"), androidPluginKinds("alias(libs.plugins.androidTest)"))
        // KMP Android library plugin counts as a library (id, dotted alias, camelCase alias)
        assertEquals(setOf("library"), androidPluginKinds("""id("com.android.kotlin.multiplatform.library")"""))
        assertEquals(setOf("library"), androidPluginKinds("alias(libs.plugins.android.kotlin.multiplatform.library)"))
        assertEquals(setOf("library"), androidPluginKinds("alias(libs.plugins.androidKotlinMultiplatformLibrary)"))
        // Prefix-sharing identifiers must not count as plugins
        assertEquals(
            emptySet<String>(),
            androidPluginKinds("android.testOptions {}\nandroid.libraryVariants\nandroidTestImplementation(x)")
        )
    }

    @Test
    fun isAndroidBuildScript() {
        // Pure KMP module using the new plugin through a catalog alias: no "com.android", no android { }
        assertTrue(isAndroidBuildScript(
            """
            plugins { alias(libs.plugins.kotlinMultiplatform); alias(libs.plugins.android.kotlin.multiplatform.library) }
            kotlin { androidLibrary { namespace = "x" } }
            """.trimIndent()
        ))
        assertTrue(isAndroidBuildScript("kotlin {\n    androidTarget()\n}"))
        assertTrue(isAndroidBuildScript("""plugins { id("com.android.application") }"""))
        assertTrue(isAndroidBuildScript("android {\n    namespace = \"x\"\n}"))
        // Plain JVM / KMP-without-Android modules are not Android
        assertFalse(isAndroidBuildScript("plugins { kotlin(\"jvm\") }"))
        assertFalse(isAndroidBuildScript("kotlin {\n    jvm()\n    iosArm64()\n}\ndependencies { androidTestImplementation(x) }"))
    }

    @Test
    fun parseCatalogImports() {
        val kotlinDsl = """
            dependencyResolutionManagement {
                versionCatalogs {
                    // Consume the shared catalog instead of a local gradle/libs.versions.toml
                    create("libs") {
                        from("com.what3words:android-version-catalog:2026.11.01-SNAPSHOT")
                        version("minSdk", "29")
                    }
                    create("tools") { from(files("../shared/tools.versions.toml")) }
                }
            }
        """.trimIndent()
        assertEquals(
            listOf(
                CatalogImport("libs", "com.what3words:android-version-catalog:2026.11.01-SNAPSHOT", isFile = false),
                CatalogImport("tools", "../shared/tools.versions.toml", isFile = true),
            ),
            parseCatalogImports(kotlinDsl)
        )
        // Groovy DSL with single quotes
        assertEquals(
            listOf(CatalogImport("libs", "com.example:catalog:1.0", isFile = false)),
            parseCatalogImports("versionCatalogs {\n  create('libs') {\n    from('com.example:catalog:1.0')\n  }\n}")
        )
        // Groovy shorthand `libs { from(...) }` (android-app-main-v3/What3words/settings.gradle)
        val groovyShorthand = """
            dependencyResolutionManagement {
                repositories {
                    mavenLocal()
                    maven {
                        url "https://central.sonatype.com/repository/maven-snapshots/"
                    }
                }
                versionCatalogs {
                    libs {
                        from("com.what3words:android-version-catalog:2026.11.01-SNAPSHOT")
                        version("w3w-android-design-library", "2.2.0-SNAPSHOT")
                        library("google.ads.identifier", "com.google.android.gms:play-services-ads-identifier:18.2.0")
                    }
                }
            }
        """.trimIndent()
        assertEquals(
            listOf(CatalogImport("libs", "com.what3words:android-version-catalog:2026.11.01-SNAPSHOT", isFile = false)),
            parseCatalogImports(groovyShorthand)
        )
        assertEquals(emptyList<CatalogImport>(), parseCatalogImports("rootProject.name = \"app\"\ninclude(\":app\")"))
    }

    @Test
    fun sourceSetKind() {
        mapOf(
            "main" to SourceSetKind.MAIN,
            "debug" to SourceSetKind.MAIN,
            "devRelease" to SourceSetKind.MAIN,
            "commonMain" to SourceSetKind.MAIN,
            "androidMain" to SourceSetKind.MAIN,
            "test" to SourceSetKind.TEST,
            "testDebug" to SourceSetKind.TEST,
            "commonTest" to SourceSetKind.TEST,
            "androidUnitTest" to SourceSetKind.TEST,
            "androidTest" to SourceSetKind.ANDROID_TEST,
            "androidTestDebug" to SourceSetKind.ANDROID_TEST,
            "androidInstrumentedTest" to SourceSetKind.ANDROID_TEST,
        ).forEach { (name, kind) -> assertEquals(kind, sourceSetKind(name), name) }
    }
}
