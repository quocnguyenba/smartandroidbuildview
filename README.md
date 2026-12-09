# Android + Build Files View Plugin

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![Build](https://github.com/quocnguyenba/smartandroidbuildview/actions/workflows/build.yml/badge.svg)](https://github.com/quocnguyenba/smartandroidbuildview/actions/workflows/build.yml)
[![JetBrains Marketplace](https://img.shields.io/badge/JetBrains%20Marketplace-30136-blue.svg)](https://plugins.jetbrains.com/plugin/30136-android--build-files-view)

An Android Studio / IntelliJ IDEA plugin that adds an **"Android + Build"** project view: it shows each module's Gradle build files (`build.gradle` / `build.gradle.kts`, `proguard-rules.pro`, `consumer-rules.pro`) right next to its sources and `AndroidManifest.xml`. It has the same structure as the built-in Android view, so you don't have to scroll down to Gradle Scripts.

## Features

- **Custom Project View**: A new "Android + Build" option in the project view dropdown
- **Android-Style Structure**: Shows modules hierarchically with familiar Android folders (kotlin+java, res, assets, manifests)
- **Build Files Visible**: Display `build.gradle.kts`, `proguard-rules.pro`, and `consumer-rules.pro` directly under each module
- **No More Scrolling**: Access module build files without navigating to the separate "Gradle Scripts" section
- **Smart Module Detection**: Automatically detects Android app and library modules with appropriate icons
- **Customizable Visibility**: Settings to show/hide different file types (manifests, build config, etc.)
- **No Restart Required**: Install and update without restarting your IDE (dynamic plugin support)

## Installation

### From Source

1. Clone this repository
2. Open the project in IntelliJ IDEA
3. Run `./gradlew buildPlugin`
4. Install the plugin from `build/distributions/smart-android-build-files-view-x.x.x.zip`

### From JetBrains Marketplace

<a href="https://plugins.jetbrains.com/plugin/30136-android--build-files-view">
  <img src="https://img.shields.io/badge/Get%20it%20on-JetBrains%20Marketplace-blue?style=for-the-badge&logo=jetbrains" alt="Get it on JetBrains Marketplace">
</a>

Or install directly from the IDE:
1. Open **Settings** → **Plugins** → **Marketplace**
2. Search for "Android + Build Files View"
3. Click **Install**

## Usage

### Switching to the Android + Build view

1. Open the Project tool window (usually on the left side)
2. Click the dropdown at the top (where it shows "Android", "Project", etc.)
3. Select **"Android + Build"**
4. Your project structure will now show build files under each module

### What You'll See

Each module displays:
- **kotlin+java** - Source folders containing Kotlin and Java code
- **res** - Android resource directories
- **assets** - Android asset directories (if present)
- **AndroidManifest.xml** - Module manifest file
- **build.gradle.kts** (or `build.gradle`) - Build configuration
- **proguard-rules.pro** - ProGuard rules (if present)
- **consumer-rules.pro** - Consumer rules for libraries (if present)
- **BuildConfig.java** - Generated build configuration (if enabled)

At the bottom of the view, you'll find a **Gradle Scripts** section with root project files like `settings.gradle.kts` and project-level `build.gradle.kts`.

## Development

### Building

```bash
# Build the plugin
./gradlew buildPlugin

# Run the plugin in a sandbox IDE
./gradlew runIde

# Verify plugin compatibility
./gradlew verifyPlugin
```

### Project Structure

- `AndroidBuildViewPane.kt` - Custom project view pane implementation
- `AndroidBuildTreeStructureProvider.kt` - Tree structure provider for organizing modules hierarchically
- `AndroidBuildTreeNodes.kt` - Custom tree nodes for modules, files, and folders with smart sorting
- `ModuleFilesSettings.kt` - Persistent settings for file visibility customization

## Requirements

- IntelliJ IDEA 2024.1 or later (build 241+)
- Android Studio Jellyfish or later (for Android development)
- Java 17 or later

## Why This Plugin?

In standard Android Studio, build configuration files are separated from modules in the "Gradle Scripts" section, requiring constant scrolling and context switching. The Android view hides these files for a cleaner look, but makes them harder to access.

This plugin solves that by:
- Keeping the clean Android view structure you love
- Making build files immediately accessible under each module
- Eliminating the need to scroll to "Gradle Scripts"
- Maintaining proper hierarchical organization for multi-module projects

## Contributing

Contributions are welcome! Please feel free to submit a Pull Request. For major changes, please open an issue first to discuss what you would like to change.

### Branching and releases

This repo uses [GitHub Flow](https://docs.github.com/en/get-started/using-github/github-flow): `main` is the only long-lived branch and is always releasable.

1. **Branch** from `main`: `feature/<name>` for features, `fix/<name>` for bug fixes.
2. **Open a PR into `main`.** CI (`Build Plugin`) runs on the PR; merge once it's green, using **Rebase and merge** or **Squash and merge**.
3. **Release** with a small PR that only bumps `version` in `build.gradle.kts` (for example "Release 1.2.2"). After it merges, tag that commit on `main` and push the tag:
   ```bash
   git checkout main && git pull
   git tag v1.2.2 && git push origin v1.2.2
   ```
   The `Release Plugin` workflow builds, verifies, creates the GitHub release and publishes to the JetBrains Marketplace. It refuses tags that aren't on `main` or don't match `version`.
4. **Hotfixes** follow the same steps: a `fix/*` branch, a PR into `main`, then tag.

Don't bump `version` in feature or fix branches; only the release PR changes it.

## License

```
Copyright 2026 Quoc Nguyen

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```

See the [LICENSE](LICENSE) file for details.
