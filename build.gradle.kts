import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.5.0"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "com.quocnguyen.smartbuildview"
version = "1.3.0"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        // Build against the minimum supported version (sinceBuild 241)
        intellijIdeaCommunity("2024.1")
        bundledPlugins("com.intellij.java", "org.jetbrains.kotlin")
        pluginVerifier()
        zipSigner()
    }

    // JUnit 5 for testing
    testImplementation("org.junit.jupiter:junit-jupiter-api:5.10.1")
    testImplementation("org.junit.jupiter:junit-jupiter-params:5.10.1")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:5.10.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.1") // required by Gradle 9
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        // Don't generate bridge overrides for platform interface default methods (e.g. every
        // ToolWindowFactory default). Those bridges call deprecated/experimental/internal APIs the
        // plugin never uses, which the Marketplace Plugin Verifier then reports as warnings.
        jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)
    }
}

intellijPlatform {
    pluginConfiguration {
        version = project.version.toString()
        ideaVersion {
            sinceBuild = "241"
            untilBuild = provider { null } // No upper limit - compatible with all future versions
        }
    }

    // `./gradlew verifyPlugin` checks against the IDE releases JetBrains currently recommends
    // for the sinceBuild..untilBuild range, so the list never goes stale.
    pluginVerification {
        ides {
            recommended()
        }
        failureLevel = listOf(
            VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS,
            VerifyPluginTask.FailureLevel.INVALID_PLUGIN
        )
    }

    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
    }
}

tasks.test {
    useJUnitPlatform()
}

// The IntelliJ Platform plugin always wires a `testUi` source set with Starter (UI test) dependencies pinned to
// the platform version. No Starter release exists for 241, so IDE sync fails resolving it. This project has no
// UI tests, so drop those dependencies. Remove this block if UI tests are added (and target a platform Starter supports).
configurations.named("testUiImplementation") {
    withDependencies { removeIf { it.group == "com.jetbrains.intellij.tools" } }
}
