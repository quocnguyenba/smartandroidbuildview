package com.quocnguyen.smartbuildview

import com.intellij.icons.AllIcons
import com.intellij.ide.projectView.PresentationData
import com.intellij.ide.projectView.ProjectViewNode
import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.ModuleGroup
import com.intellij.ide.projectView.impl.nodes.PsiFileNode
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.libraries.Library
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.ui.SimpleTextAttributes
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.swing.Icon

// === SHARED HELPERS ===

/** True if [file] is this directory itself or inside it. Unlike a raw path prefix check, `app` does not match `app-benchmark/...`. */
private fun VirtualFile.isAncestorOf(file: VirtualFile): Boolean = VfsUtilCore.isAncestor(this, file, false)

private val AbstractTreeNode<*>.sortKeyString: String
    get() = (this as? ProjectViewNode<*>)?.sortKey?.toString() ?: "ZZ"

private fun moduleDirOf(module: Module): VirtualFile? = ModuleRootManager.getInstance(module).contentRoots.firstOrNull()

/** Folders first (sort key "0_name"), then files ("1_name"). Packages are compacted for source/library trees. */
private fun dirChildren(
    project: Project,
    dir: PsiDirectory,
    settings: ViewSettings?,
    compactPackages: Boolean
): List<AbstractTreeNode<*>> {
    val dirs = dir.subdirectories.sortedBy { it.name }.map {
        if (compactPackages) SortedCompactPackageNode(project, it, settings, "0_${it.name}")
        else SortedDirNode(project, it, settings, "0_${it.name}")
    }
    val files = dir.files.sortedBy { it.name }.map { SortedPsiFileNode(project, it, settings, "1_${it.name}") }
    return dirs + files
}

// === ANDROID PLUGIN DETECTION ===

// Matches the plugin kind in "com.android.<kind>", catalog alias "libs.plugins.android.<kind>" and
// camelCase accessor "libs.plugins.android<Kind>". \b stops at the token end so "android.testOptions",
// "android.libraryVariants" and "androidTestImplementation" don't match.
// Group 3 is the KMP Android library plugin ("com.android.kotlin.multiplatform.library",
// alias "android.kotlin.multiplatform.library" / "androidKotlinMultiplatformLibrary"), reported as "library".
private val ANDROID_PLUGIN_REGEX = Regex(
    """android(?:\.(application|library|test)\b|(Application|Library|Test)\b|(\.kotlin\.multiplatform\.library|KotlinMultiplatformLibrary)\b)"""
)

/** Returns the Android plugin kinds ("application", "library", "test") declared in a build script. */
internal fun androidPluginKinds(buildScript: String): Set<String> =
    ANDROID_PLUGIN_REGEX.findAll(buildScript)
        .map {
            when {
                it.groupValues[3].isNotEmpty() -> "library"
                it.groupValues[1].isNotEmpty() -> it.groupValues[1]
                else -> it.groupValues[2].lowercase()
            }
        }
        .toSet()

// KMP modules configure Android inside `kotlin { androidTarget() }` or `kotlin { androidLibrary { } }`.
private val KMP_ANDROID_TARGET_REGEX = Regex("""\bandroid(Target|Library)\s*[({]""")
private val ANDROID_BLOCK_REGEX = Regex("""(^|\s)android\s*\{""")

/**
 * True if a build script sets up an Android module: an Android Gradle plugin (ids, catalog aliases,
 * including the KMP Android library plugin), an `android { }` block, or a KMP Android target.
 */
internal fun isAndroidBuildScript(buildScript: String): Boolean =
    buildScript.contains("com.android") ||
        androidPluginKinds(buildScript).isNotEmpty() ||
        ANDROID_BLOCK_REGEX.containsMatchIn(buildScript) ||
        KMP_ANDROID_TARGET_REGEX.containsMatchIn(buildScript)

private object AndroidPluginCache {
    private class Entry(val stamp: Long, val kinds: Set<String>)

    // ponytail: one entry per build file, never evicted; fine for a project's worth of modules.
    private val cache = ConcurrentHashMap<String, Entry>()

    /** Reads the build script only when it changed, so tree repaints don't hit the disk. */
    fun kinds(moduleDir: VirtualFile?): Set<String> {
        val buildFile = moduleDir?.findChild("build.gradle.kts") ?: moduleDir?.findChild("build.gradle") ?: return emptySet()
        val stamp = buildFile.modificationStamp
        cache[buildFile.path]?.takeIf { it.stamp == stamp }?.let { return it.kinds }
        val kinds = try {
            androidPluginKinds(VfsUtilCore.loadText(buildFile))
        } catch (_: Exception) {
            emptySet()
        }
        cache[buildFile.path] = Entry(stamp, kinds)
        return kinds
    }
}

private object ModuleIcons {
    // Loaded via reflection so the plugin works without the Android plugin dependency.
    private val app: Icon? by lazy { loadStudioIcon("ANDROID_MODULE") }
    private val library: Icon? by lazy { loadStudioIcon("LIBRARY_MODULE") }
    // `com.android.test` modules (e.g. macrobenchmark) use the Android test-root icon in the Android view.
    private val test: Icon? by lazy { loadStudioIcon("ANDROID_TEST_ROOT") }

    /** icons.StudioIcons.Shell.Filetree.$iconName, or null if unavailable. */
    private fun loadStudioIcon(iconName: String): Icon? = try {
        val shell = Class.forName("icons.StudioIcons").classes.find { it.simpleName == "Shell" }
        val filetree = shell?.classes?.find { it.simpleName == "Filetree" }
        filetree?.getField(iconName)?.get(null) as? Icon
    } catch (_: Exception) {
        null
    }

    fun forModule(moduleDir: VirtualFile?): Icon {
        val kinds = AndroidPluginCache.kinds(moduleDir)
        return when {
            "application" in kinds -> app
            "test" in kinds -> test
            "library" in kinds -> library
            else -> null
        } ?: AllIcons.Nodes.Module
    }
}

// === SOURCE SETS ===

internal enum class SourceSetKind(val primaryName: String) { MAIN("main"), TEST("test"), ANDROID_TEST("androidTest") }

/**
 * Classifies a `src/<name>` source set. Covers Android variants (debug, release, flavors, testDebug,
 * androidTestDebug) and KMP sets (commonMain, androidMain, commonTest, androidUnitTest,
 * androidInstrumentedTest).
 */
internal fun sourceSetKind(name: String): SourceSetKind = when {
    name.startsWith("androidTest") || name.startsWith("androidInstrumentedTest") -> SourceSetKind.ANDROID_TEST
    name.startsWith("test") || name.endsWith("Test") -> SourceSetKind.TEST
    else -> SourceSetKind.MAIN
}

private class SourceGroupSpec(
    val label: String,
    val icon: Icon,
    val kind: SourceSetKind,
    val folders: List<String>,
    val enabled: (ModuleFilesSettings.State) -> Boolean,
    val sortKey: String
)

private val SOURCE_GROUPS = listOf(
    SourceGroupSpec("kotlin+java", AllIcons.Modules.SourceRoot, SourceSetKind.MAIN, listOf("java", "kotlin"), { it.showKotlinJava }, "00"),
    // composeResources = Compose Multiplatform resources (e.g. src/commonMain/composeResources)
    SourceGroupSpec("res", AllIcons.Modules.ResourcesRoot, SourceSetKind.MAIN, listOf("res", "composeResources"), { it.showRes }, "01"),
    SourceGroupSpec("assets", AllIcons.Modules.ResourcesRoot, SourceSetKind.MAIN, listOf("assets"), { it.showAssets }, "02"),
    SourceGroupSpec("test", AllIcons.Modules.TestRoot, SourceSetKind.TEST, listOf("java", "kotlin"), { it.showTestSources }, "03"),
    SourceGroupSpec("androidTest", AllIcons.Modules.TestRoot, SourceSetKind.ANDROID_TEST, listOf("java", "kotlin"), { it.showAndroidTestSources }, "04"),
)

/**
 * Builds a source group (e.g. "kotlin+java"): the primary source set (`main`) is shown flat, other
 * source sets (debug, flavors, commonMain, ...) appear as nested sub-groups named after the set.
 */
private fun buildSourceGroup(
    project: Project,
    spec: SourceGroupSpec,
    sourceSets: List<VirtualFile>,
    settings: ViewSettings?
): SortedSourceFolderGroupNode? {
    fun foldersOf(set: VirtualFile) = spec.folders.mapNotNull { set.findChild(it) }.filter { it.isDirectory }

    val sets = sourceSets.filter { sourceSetKind(it.name) == spec.kind }
    val primaryDirs = sets.find { it.name == spec.kind.primaryName }?.let(::foldersOf).orEmpty()
    val nested = sets.filter { it.name != spec.kind.primaryName }.mapNotNull { set ->
        foldersOf(set).takeIf { it.isNotEmpty() }
            ?.let { SortedSourceFolderGroupNode(project, set.name, spec.icon, it, settings, "2_${set.name}") }
    }
    if (primaryDirs.isEmpty() && nested.isEmpty()) return null
    return SortedSourceFolderGroupNode(project, spec.label, spec.icon, primaryDirs, settings, spec.sortKey, nested)
}

private fun findBuildConfig(moduleDir: VirtualFile): VirtualFile? {
    val root = moduleDir.findFileByRelativePath("build/generated/source/buildConfig") ?: return null
    // Variant folders: debug, release, devDebug, ... Prefer debug variants.
    return root.children
        .filter { it.isDirectory }
        .sortedBy { if (it.name.endsWith("debug", ignoreCase = true)) "0_${it.name}" else "1_${it.name}" }
        .firstNotNullOfOrNull { findFileRecursively(it, "BuildConfig.java") }
}

private fun findFileRecursively(dir: VirtualFile, fileName: String): VirtualFile? {
    for (child in dir.children) {
        if (child.name == fileName) return child
        if (child.isDirectory) findFileRecursively(child, fileName)?.let { return it }
    }
    return null
}

private val KNOWN_CONFIG_FILES = setOf(
    "build.gradle.kts", "build.gradle",
    "proguard-rules.pro", "consumer-rules.pro",
    ".gitignore", "gradle.properties", "local.properties"
)

/**
 * Content shown under a Gradle module: source groups, build folder, other files, then config files.
 * Shared by [AndroidBuildModuleNode] and [AndroidBuildModuleWithChildrenNode] so both honour every setting.
 */
private fun buildModuleContent(project: Project, moduleDir: VirtualFile, settings: ViewSettings?): List<AbstractTreeNode<*>> {
    val psiManager = PsiManager.getInstance(project)
    val state = ModuleFilesSettings.getInstance(project).state
    val children = mutableListOf<AbstractTreeNode<*>>()

    fun addFile(file: VirtualFile?, sortKey: String, label: String? = null) {
        if (file == null || file.isDirectory) return
        psiManager.findFile(file)?.let { children.add(SortedFileNode(project, it, settings, label, sortKey)) }
    }

    // === SOURCE GROUPS (sortKey 00-04) ===
    val sourceSets = moduleDir.findChild("src")?.children?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
    for (spec in SOURCE_GROUPS) {
        if (spec.enabled(state)) buildSourceGroup(project, spec, sourceSets, settings)?.let(children::add)
    }

    // === BUILD FOLDER (sortKey 05) ===
    if (state.showGeneratedFolders) {
        moduleDir.findChild("build")?.takeIf { it.isDirectory }?.let(psiManager::findDirectory)?.let {
            children.add(SortedDirNode(project, it, settings, "05"))
        }
    }

    // === OTHER FILES (sortKey 55_*) ===
    if (state.showOtherFiles) {
        moduleDir.children
            .filter { !it.isDirectory && it.name !in KNOWN_CONFIG_FILES && !it.name.startsWith("BuildConfig") }
            .sortedBy { it.name }
            .forEach { addFile(it, "55_${it.name}") }
    }

    // === CONFIG FILES (sortKey 88-99, BuildConfig always last) ===
    if (state.showGitignore) addFile(moduleDir.findChild(".gitignore"), "88")
    if (state.showManifests) {
        addFile(
            moduleDir.findFileByRelativePath("src/main/AndroidManifest.xml")
                ?: moduleDir.findFileByRelativePath("src/androidMain/AndroidManifest.xml"), // KMP
            "90"
        )
    }
    if (state.showBuildGradle) addFile(moduleDir.findChild("build.gradle.kts") ?: moduleDir.findChild("build.gradle"), "91")
    if (state.showProguardRules) addFile(moduleDir.findChild("proguard-rules.pro"), "92")
    if (state.showConsumerRules) addFile(moduleDir.findChild("consumer-rules.pro"), "93")
    if (state.showBuildConfig) addFile(findBuildConfig(moduleDir), "99", label = "generated")

    return children.sortedBy { it.sortKeyString }
}

// === MODULE NODES ===

/** Common behaviour of module nodes: the module content root backs the node. */
abstract class ModuleNodeBase(
    project: Project,
    protected val module: Module,
    settings: ViewSettings?
) : ProjectViewNode<Module>(project, module, settings) {

    protected fun getModuleDir(): VirtualFile? = moduleDirOf(module)

    override fun getVirtualFile(): VirtualFile? = getModuleDir()

    /**
     * Exposes the module content-root directory so that the project view pane's
     * getElementsFromNode can convert it into a PsiDirectory. Without this, the
     * data-context has no PSI_ELEMENT and IDE actions (New Module, New Kotlin File,
     * etc.) are hidden for this node.
     */
    override fun getRoots(): Collection<VirtualFile> = listOfNotNull(getModuleDir())

    override fun contains(file: VirtualFile): Boolean = getModuleDir()?.isAncestorOf(file) == true
}

/**
 * Module node that shows Android-style source groupings with config files AT THE BOTTOM.
 */
class AndroidBuildModuleNode(
    project: Project,
    module: Module,
    settings: ViewSettings?
) : ModuleNodeBase(project, module, settings) {

    override fun update(presentation: PresentationData) {
        presentation.clearText()
        presentation.addText(module.name.substringAfterLast("."), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
        presentation.setIcon(ModuleIcons.forModule(getModuleDir()))
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val project = myProject ?: return emptyList()
        val moduleDir = getModuleDir() ?: return emptyList()
        return buildModuleContent(project, moduleDir, settings)
    }
}

/** A Gradle module that also contains child modules (e.g. `:feature` with `:feature:ui`). */
class AndroidBuildModuleWithChildrenNode(
    project: Project,
    module: Module,
    private val displayName: String,
    private val childHierarchyNodes: List<ModuleHierarchyNode>,
    settings: ViewSettings?
) : ModuleNodeBase(project, module, settings) {

    override fun update(presentation: PresentationData) {
        presentation.clearText()
        presentation.addText(displayName, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
        presentation.setIcon(ModuleIcons.forModule(getModuleDir()))
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val project = myProject ?: return emptyList()
        val content = getModuleDir()?.let { buildModuleContent(project, it, settings) }.orEmpty()
        return content + childHierarchyNodes.sortedBy { it.displayName }.map { it.toTreeNode() }
    }
}

/**
 * Pure grouping node for multi-layer module hierarchies (e.g. a `feature` directory
 * that contains child modules but has no `build.gradle` of its own).
 *
 * The value type is [ModuleGroup] so that IntelliJ's data-context extraction recognises
 * it for `ModuleGroup.ARRAY_DATA_KEY`. This makes the **New > Module** action visible
 * when the user right-clicks this node (see NewModuleInGroupAction).
 */
class ModuleGroupNode(
    project: Project,
    private val displayName: String,
    private val childHierarchyNodes: List<ModuleHierarchyNode>,
    settings: ViewSettings?,
    /** The filesystem directory this group node corresponds to (e.g. `feature/`). */
    private val groupVirtualFile: VirtualFile? = null,
    moduleGroup: ModuleGroup
) : ProjectViewNode<ModuleGroup>(project, moduleGroup, settings) {

    override fun update(presentation: PresentationData) {
        presentation.clearText()
        presentation.addText(displayName, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
        presentation.setIcon(AllIcons.Nodes.Module)
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> =
        childHierarchyNodes.sortedBy { it.displayName }.map { it.toTreeNode() }

    override fun getVirtualFile(): VirtualFile? = groupVirtualFile

    /** Exposes the group directory so IDE actions (New Kotlin File, etc.) work on this node. */
    override fun getRoots(): Collection<VirtualFile> = listOfNotNull(groupVirtualFile)

    override fun contains(file: VirtualFile): Boolean =
        children.any { (it as? ProjectViewNode<*>)?.contains(file) == true }
}

// === SORTED NODES WITH EXPLICIT SORT KEYS ===

/** A source group like "kotlin+java"; [nestedGroups] holds non-primary source sets (debug, commonMain, ...). */
class SortedSourceFolderGroupNode(
    project: Project,
    private val name: String,
    private val icon: Icon,
    private val sourceDirs: List<VirtualFile>,
    private val settings: ViewSettings?,
    val sortKey: String,
    private val nestedGroups: List<SortedSourceFolderGroupNode> = emptyList()
) : ProjectViewNode<String>(project, name, settings) {

    override fun update(presentation: PresentationData) {
        presentation.presentableText = name
        presentation.setIcon(icon)
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val project = myProject ?: return emptyList()
        val psiManager = PsiManager.getInstance(project)
        // java/ and kotlin/ roots are merged, so re-sort across both.
        val merged = sourceDirs
            .mapNotNull { psiManager.findDirectory(it) }
            .flatMap { dirChildren(project, it, settings, compactPackages = true) }
            .sortedBy { it.sortKeyString }
        return merged + nestedGroups
    }

    override fun contains(file: VirtualFile): Boolean =
        sourceDirs.any { it.isAncestorOf(file) } || nestedGroups.any { it.contains(file) }

    override fun getSortKey(): Comparable<*> = sortKey
}

class SortedFileNode(
    project: Project,
    psiFile: PsiFile,
    settings: ViewSettings?,
    private val label: String?,
    val sortKey: String
) : PsiFileNode(project, psiFile, settings) {

    override fun update(presentation: PresentationData) {
        super.update(presentation)
        if (label != null) {
            val file = value ?: return
            presentation.clearText()
            presentation.addText(file.name, SimpleTextAttributes.REGULAR_ATTRIBUTES)
            presentation.addText(" ($label)", SimpleTextAttributes.GRAYED_ATTRIBUTES)
        }
    }

    override fun getSortKey(): Comparable<*> = sortKey
}

/** Plain directory node with an explicit sort key; children are folders first, then files. */
open class SortedDirNode(
    project: Project,
    private val dir: PsiDirectory,
    private val settings: ViewSettings?,
    val sortKey: String,
    private val icon: Icon = AllIcons.Nodes.Folder
) : ProjectViewNode<PsiDirectory>(project, dir, settings) {

    override fun update(presentation: PresentationData) {
        presentation.presentableText = dir.name
        presentation.setIcon(icon)
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val project = myProject ?: return emptyList()
        return dirChildren(project, dir, settings, compactPackages = false)
    }

    override fun contains(file: VirtualFile): Boolean = dir.virtualFile.isAncestorOf(file)
    override fun getSortKey(): Comparable<*> = sortKey
    override fun getTypeSortWeight(sortByType: Boolean): Int = 10  // Directories have lower weight
}

class GithubFolderNode(
    project: Project,
    dir: PsiDirectory,
    settings: ViewSettings?,
    sortKey: String
) : SortedDirNode(project, dir, settings, sortKey, AllIcons.Vcs.Vendors.Github)

/**
 * Groups all project-root folders that aren't modules under a single collapsible
 * "Other Folders" section. Shown when "Show all other folders" is enabled.
 */
class OtherFoldersGroupNode(
    project: Project,
    private val dirs: List<PsiDirectory>,
    private val settings: ViewSettings?,
    val sortKey: String
) : ProjectViewNode<String>(project, "Other Folders", settings) {

    override fun update(presentation: PresentationData) {
        presentation.presentableText = "Other Folders"
        presentation.setIcon(AllIcons.Nodes.Folder)
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val project = myProject ?: return emptyList()
        return dirs.sortedBy { it.name }.map { SortedDirNode(project, it, settings, "0_${it.name}") }
    }

    override fun contains(file: VirtualFile): Boolean = dirs.any { it.virtualFile.isAncestorOf(file) }

    override fun getSortKey(): Comparable<*> = sortKey

    // Weight lower than the default node weight (30) so this group floats to the
    // very top of the tree, above module nodes which use the default weight.
    override fun getWeight(): Int = 0
}

/**
 * "Gradle Scripts": root build files, every root `.md` file, version catalogs, the Gradle wrapper
 * properties and the global `~/.gradle/gradle.properties`.
 */
class RootProjectFilesNode(
    project: Project,
    private val settings: ViewSettings?
) : ProjectViewNode<String>(project, "Gradle Scripts", settings) {

    private fun baseDir(): VirtualFile? =
        myProject?.basePath?.let { LocalFileSystem.getInstance().findFileByPath(it) }

    private fun globalGradleProperties(): VirtualFile? =
        LocalFileSystem.getInstance().findFileByPath("${System.getProperty("user.home")}/.gradle/gradle.properties")

    private fun settingsFile(dir: VirtualFile): VirtualFile? =
        dir.findChild("settings.gradle.kts") ?: dir.findChild("settings.gradle")

    /**
     * The Gradle build root. Usually the IDE project root, but some repos keep the build in a
     * subfolder (e.g. `repo/What3words/settings.gradle`): then use the module folder holding a
     * settings file that contains the most modules.
     */
    private fun gradleRoot(baseDir: VirtualFile): VirtualFile {
        if (settingsFile(baseDir) != null) return baseDir
        val project = myProject ?: return baseDir
        val moduleDirs = ModuleManager.getInstance(project).modules.mapNotNull(::moduleDirOf)
        return moduleDirs.filter { settingsFile(it) != null }
            .maxByOrNull { candidate -> moduleDirs.count { candidate.isAncestorOf(it) } } ?: baseDir
    }

    /** The project files shown under this node, in display order. */
    private fun rootFiles(baseDir: VirtualFile): List<VirtualFile> {
        val root = gradleRoot(baseDir)
        fun file(dir: VirtualFile, vararg names: String) =
            names.firstNotNullOfOrNull { dir.findChild(it) }?.takeIf { !it.isDirectory }
        fun markdown(dir: VirtualFile) =
            dir.children.filter { !it.isDirectory && it.extension.equals("md", ignoreCase = true) }.sortedBy { it.name.lowercase() }
        val gradleDir = root.findChild("gradle")
        val buildFiles = listOfNotNull(
            file(root, ".gitignore"),
            file(root, "build.gradle.kts", "build.gradle"),
            file(root, "gradle.properties"),
            file(root, "local.properties"),
            settingsFile(root),
        ) +
            markdown(root) +
            gradleDir?.children.orEmpty().filter { !it.isDirectory && it.name.endsWith(".versions.toml") }
                .sortedBy { it.name } +
            listOfNotNull(gradleDir?.findFileByRelativePath("wrapper/gradle-wrapper.properties"))
        // Nested build: keep the repo-level .gitignore and docs (README.md, AGENTS.md, ...) too.
        val repoFiles = if (root != baseDir) listOfNotNull(file(baseDir, ".gitignore")) + markdown(baseDir) else emptyList()
        return buildFiles + repoFiles
    }

    override fun update(presentation: PresentationData) {
        presentation.presentableText = "Gradle Scripts"
        presentation.setIcon(AllIcons.Nodes.ConfigFolder)
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val project = myProject ?: return emptyList()
        val baseDir = baseDir() ?: return emptyList()
        val psiManager = PsiManager.getInstance(project)

        val children: MutableList<AbstractTreeNode<*>> = rootFiles(baseDir)
            .mapNotNull { psiManager.findFile(it) }
            .mapTo(mutableListOf()) { PsiFileNode(project, it, settings) }

        // Catalogs imported in settings.gradle(.kts), e.g. from("group:artifact:version")
        for (catalog in importedCatalogs(baseDir)) {
            psiManager.findFile(catalog.second)?.let {
                children.add(LabeledFileNode(project, it, settings, "Version Catalog \"${catalog.first}\""))
            }
        }

        globalGradleProperties()?.let(psiManager::findFile)?.let {
            children.add(LabeledFileNode(project, it, settings, "Global"))
        }
        return children
    }

    override fun contains(file: VirtualFile): Boolean {
        val baseDir = baseDir() ?: return false
        return file in rootFiles(baseDir) || file == globalGradleProperties() ||
            // Only .toml files pay for the settings parse + cache lookup.
            (file.extension == "toml" && importedCatalogs(baseDir).any { it.second == file })
    }

    /** (catalog name, resolved .toml) for every catalog declared in settings.gradle(.kts). */
    private fun importedCatalogs(baseDir: VirtualFile): List<Pair<String, VirtualFile>> {
        val root = gradleRoot(baseDir)
        val settingsFile = settingsFile(root) ?: return emptyList()
        val text = try {
            VfsUtilCore.loadText(settingsFile)
        } catch (_: Exception) {
            return emptyList()
        }
        return parseCatalogImports(text).mapNotNull { import ->
            val file = if (import.isFile) {
                root.findFileByRelativePath(import.source) ?: LocalFileSystem.getInstance().findFileByPath(import.source)
            } else {
                findCatalogArtifact(import.source)
            }
            file?.takeIf { it != root.findFileByRelativePath("gradle/libs.versions.toml") }?.let { import.name to it }
        }
    }

    /** Locates a downloaded catalog artifact ("group:artifact:version") in the Gradle cache or Maven local. */
    private fun findCatalogArtifact(coordinates: String): VirtualFile? {
        val (group, artifact, version) = coordinates.split(":").takeIf { it.size == 3 } ?: return null
        val home = System.getProperty("user.home")
        val gradleHome = System.getenv("GRADLE_USER_HOME") ?: "$home/.gradle"
        val gradleCache = File("$gradleHome/caches/modules-2/files-2.1/$group/$artifact/$version")
            .listFiles().orEmpty().flatMap { it.listFiles().orEmpty().toList() } // <sha1>/<file>
        val mavenLocal = File("$home/.m2/repository/${group.replace('.', '/')}/$artifact/$version").listFiles().orEmpty().toList()
        // ponytail: picks the newest copy; a SNAPSHOT re-downloaded several times keeps old copies around,
        // and we can't know Gradle's repository order. Ask Gradle's model if this ever picks the wrong one.
        val newest = (gradleCache + mavenLocal).filter { it.extension == "toml" }.maxByOrNull { it.lastModified() } ?: return null
        return LocalFileSystem.getInstance().findFileByPath(newest.path)
    }

    override fun getSortKey(): Comparable<*> = "ZZZZ"
    override fun getWeight(): Int = 2000
}

/** A catalog declared in settings: `source` is "group:artifact:version", or a path when [isFile]. */
internal data class CatalogImport(val name: String, val source: String, val isFile: Boolean)

// `from(files("path"))` (group 1) or `from("group:artifact:version")` (group 2)
private val CATALOG_FROM_REGEX = Regex(
    """from\(\s*(?:files\(\s*["']([^"']+)["']|["']([^"':\s]+:[^"':\s]+:[^"'\s]+)["'])"""
)
// Block opener naming the catalog: `create("libs") {` (group 1) or Groovy shorthand `libs {` (group 2)
private val CATALOG_NAME_REGEX = Regex("""(?:create\(\s*["']([\w-]+)["']\s*\)|\b([A-Za-z]\w*))\s*\{""")

/**
 * Parses version catalog imports from a settings script: `create("libs") { from(...) }` (Kotlin/Groovy)
 * and the Groovy shorthand `libs { from(...) }`. The catalog name is the nearest block opened before `from(`.
 */
internal fun parseCatalogImports(settingsScript: String): List<CatalogImport> =
    CATALOG_FROM_REGEX.findAll(settingsScript).mapNotNull { from ->
        val opener = CATALOG_NAME_REGEX.findAll(settingsScript.substring(0, from.range.first)).lastOrNull() ?: return@mapNotNull null
        val name = opener.groupValues[1].ifEmpty { opener.groupValues[2] }
        val path = from.groupValues[1]
        if (path.isNotEmpty()) CatalogImport(name, path, isFile = true)
        else CatalogImport(name, from.groupValues[2], isFile = false)
    }.toList()

/** File node shown as "name (label)", e.g. "gradle.properties (Global)". */
class LabeledFileNode(
    project: Project,
    psiFile: PsiFile,
    settings: ViewSettings?,
    private val label: String
) : PsiFileNode(project, psiFile, settings) {
    override fun update(presentation: PresentationData) {
        super.update(presentation)
        val file = value ?: return
        presentation.clearText()
        presentation.addText(file.name, SimpleTextAttributes.REGULAR_ATTRIBUTES)
        presentation.addText(" ($label)", SimpleTextAttributes.GRAYED_ATTRIBUTES)
    }
}

/**
 * Compact package node with explicit sort key for proper folder-first ordering.
 * Collapses single-child-directory chains into a dotted display name (e.g. "com.a.b.c").
 *
 * IMPORTANT: The superclass [ProjectViewNode] is constructed with [computeFinalDir] so that
 * [getValue] returns the deepest directory in the chain. This ensures "New File/Class" IDE
 * actions target the correct package directory (e.g. com/a/b/c) instead of the root (com).
 * [rootDir] is kept separately only for [contains] checks that must cover the whole chain.
 */
class SortedCompactPackageNode(
    project: Project,
    private val rootDir: PsiDirectory,
    private val settings: ViewSettings?,
    val sortKey: String
) : ProjectViewNode<PsiDirectory>(project, computeFinalDir(rootDir), settings) {

    // Eagerly compute the dotted display name (e.g. "com.a.b.c")
    private val compactedName: String = compactChain(rootDir).joinToString(".") { it.name }

    companion object {
        /** The directory chain com → a → b → c while each step has no files and exactly one subdirectory. */
        private fun compactChain(dir: PsiDirectory): List<PsiDirectory> {
            val chain = mutableListOf(dir)
            while (true) {
                val current = chain.last()
                val subdirs = current.subdirectories
                if (current.files.isNotEmpty() || subdirs.size != 1) break
                chain.add(subdirs.first())
            }
            return chain
        }

        /** The deepest directory of the compact chain (e.g. the "c" in com.a.b.c). */
        fun computeFinalDir(dir: PsiDirectory): PsiDirectory = compactChain(dir).last()
    }

    override fun update(presentation: PresentationData) {
        presentation.presentableText = compactedName
        presentation.setIcon(AllIcons.Nodes.Package)
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val project = myProject ?: return emptyList()
        // value == finalDir (the deepest directory passed to the superclass constructor)
        return dirChildren(project, value, settings, compactPackages = true)
    }

    // rootDir covers the entire compact chain, so contains() works for all files within it
    override fun contains(file: VirtualFile): Boolean = rootDir.virtualFile.isAncestorOf(file)

    override fun getSortKey(): Comparable<*> = sortKey
    override fun getTypeSortWeight(sortByType: Boolean): Int = 10  // Directories have lower weight
}

/**
 * File node with explicit sort key for proper folder-first ordering.
 */
class SortedPsiFileNode(
    project: Project,
    psiFile: PsiFile,
    settings: ViewSettings?,
    val sortKey: String
) : PsiFileNode(project, psiFile, settings) {
    override fun getSortKey(): Comparable<*> = sortKey
    override fun getTypeSortWeight(sortByType: Boolean): Int = 20  // Files have higher weight than directories
}

/**
 * External Libraries node that shows project dependencies.
 */
class ExternalLibrariesNode(
    project: Project,
    private val settings: ViewSettings?
) : ProjectViewNode<String>(project, "External Libraries", settings) {

    override fun update(presentation: PresentationData) {
        presentation.presentableText = "External Libraries"
        presentation.setIcon(AllIcons.Nodes.PpLibFolder)
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val project = myProject ?: return emptyList()

        // Collect unique libraries, keyed by name, preserving the Library object
        val uniqueLibraries = mutableMapOf<String, Library>()
        for (module in ModuleManager.getInstance(project).modules) {
            for (orderEntry in ModuleRootManager.getInstance(module).orderEntries) {
                if (orderEntry !is LibraryOrderEntry) continue
                val library = orderEntry.library ?: continue
                val libraryName = orderEntry.libraryName ?: continue
                uniqueLibraries[libraryName] = library
            }
        }

        return uniqueLibraries.entries
            .sortedBy { it.key }
            .map { (name, library) -> LibraryNode(project, name, library, settings) }
    }

    override fun contains(file: VirtualFile): Boolean {
        val project = myProject ?: return false
        return ProjectFileIndex.getInstance(project).isInLibrary(file)
    }

    override fun getSortKey(): Comparable<*> = "ZZZZZ"  // After Gradle Scripts
    override fun getWeight(): Int = 3000  // Heavy weight to ensure it's last
}

/**
 * Node representing a named library (e.g. a Gradle/Maven dependency).
 *
 * When expanded it shows one child [LibraryClassRootNode] per JAR/class-root that belongs to
 * the library. If the library has exactly one root its packages are surfaced directly as
 * children, skipping the intermediate JAR node for a cleaner tree.
 */
class LibraryNode(
    project: Project,
    private val libraryName: String,
    private val library: Library,
    private val settings: ViewSettings?
) : ProjectViewNode<String>(project, libraryName, settings) {

    override fun update(presentation: PresentationData) {
        presentation.presentableText = libraryName
        presentation.setIcon(AllIcons.Nodes.PpLib)
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val project = myProject ?: return emptyList()
        val psiManager = PsiManager.getInstance(project)
        val classRoots = library.getFiles(OrderRootType.CLASSES)
        val sourceRoots = library.getFiles(OrderRootType.SOURCES).filterNot { sourceRoot ->
            classRoots.any { classRoot -> sourceRoot.path == classRoot.path }
        }
        val roots = classRoots + sourceRoots

        return when (roots.size) {
            0 -> emptyList()
            // Single root – inline the package tree directly under the library node
            1 -> psiManager.findDirectory(roots[0])
                ?.let { dirChildren(project, it, settings, compactPackages = true) }
                .orEmpty()
            // Multiple roots – one LibraryClassRootNode per JAR/source root, named after the JAR file
            else -> roots.mapNotNull { root ->
                psiManager.findDirectory(root)?.let { LibraryClassRootNode(project, root.parent?.name ?: root.name, it, settings) }
            }
        }
    }

    override fun contains(file: VirtualFile): Boolean =
        (library.getFiles(OrderRootType.CLASSES) + library.getFiles(OrderRootType.SOURCES)).any { it.isAncestorOf(file) }
}

/**
 * Represents a single JAR / class-root belonging to a library.
 * Its children are the top-level packages and classes inside that root.
 */
class LibraryClassRootNode(
    project: Project,
    private val rootName: String,
    private val rootDir: PsiDirectory,
    private val settings: ViewSettings?
) : ProjectViewNode<PsiDirectory>(project, rootDir, settings) {

    override fun update(presentation: PresentationData) {
        presentation.presentableText = rootName
        presentation.setIcon(AllIcons.Nodes.PpJar)
    }

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val project = myProject ?: return emptyList()
        return dirChildren(project, rootDir, settings, compactPackages = true)
    }

    override fun contains(file: VirtualFile): Boolean = rootDir.virtualFile.isAncestorOf(file)

    override fun getSortKey(): Comparable<*> = rootName
}
