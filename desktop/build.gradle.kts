import java.io.StringWriter
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.ksp)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// The release job passes windows-v1.2.3 or windows-v1.2.3-beta.4.
val releaseTag: String? = System.getenv("ALO_WINDOWS_TAG")?.trim()?.takeIf { it.isNotEmpty() }
val versionParts: List<Int> = releaseTag?.let { tag ->
    val match = Regex("""windows-v(\d+)\.(\d+)\.(\d+)(?:-beta\.(\d+))?""").matchEntire(tag)
        ?: throw GradleException("Release tag '$tag' must look like windows-v1.2.3 or windows-v1.2.3-beta.4")
    match.groupValues.drop(1).map { it.ifEmpty { "999" }.toInt() }
} ?: listOf(0, 0, 0, 1)
val versionLabel: String = releaseTag?.removePrefix("windows-v") ?: "0.1.0-dev"

val generated = layout.buildDirectory.dir("generated/alo")
val generateAlo by tasks.registering(GenerateAloSources::class) {
    androidRes.set(rootProject.file("app/src/main/res"))
    desktopRes.set(layout.projectDirectory.dir("src/main/res"))
    versionName.set(versionLabel)
    updateFeed.set(
        providers.environmentVariable("ALO_UPDATE_FEED")
            .orElse("https://api.github.com/repos/404raishin/ALO-downloader/releases?per_page=50"),
    )
    outputDir.set(generated)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "-Xannotation-default-target=param-property",
        )
    }
    sourceSets.main {
        kotlin.srcDir(rootProject.file("shared/src/main/kotlin"))
        kotlin.srcDir(generateAlo.map { it.outputDir.dir("kotlin") })
    }
}

sourceSets.main {
    resources.srcDir(generateAlo.map { it.outputDir.dir("resources") })
}

dependencies {
    implementation(project(":core"))
    implementation(project(":desktop:host"))

    implementation(compose.desktop.currentOs)
    implementation(libs.cmp.material3)
    implementation(libs.cmp.material.icons)
    implementation(libs.jb.lifecycle.runtime.compose)
    implementation(libs.jb.lifecycle.viewmodel.compose)
    implementation(libs.jb.navigation.compose)
    implementation(libs.androidx.annotation)

    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.androidx.datastore.preferences.core)

    implementation(libs.dagger)
    ksp(libs.dagger.compiler)

    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network)
    implementation(libs.tdl.coroutines.jvm)
    implementation(libs.jna)
    implementation(libs.jna.platform)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.desktop.uiTestJUnit4)
}

compose.desktop {
    application {
        mainClass = "com.alo.downloader.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "ALO"
            // MSI only counts three numbers, and an update must be higher than what it replaces.
            packageVersion = versionParts.let { (major, minor, patch, beta) -> "$major.$minor.${patch * 1000 + beta}" }
            // Windows shows it above ALO's messages and in the task manager.
            description = "ALO"
            vendor = "ALO"
            // No licenseFile: it would only add a page to click through. The text is in the jar.
            includeAllModules = true
            appResourcesRootDir.set(layout.projectDirectory.dir("bundle"))
            windows {
                menu = true
                menuGroup = "ALO"
                shortcut = true
                perUserInstall = true
                // In the user's AppData\Local. Not the default, "ALO": there are the logins and the
                // library, and uninstalling deletes the whole install folder. WiX refuses "Programs\ALO".
                installationPath = "ALO Downloader"
                iconFile.set(layout.projectDirectory.file("icons/alo.ico"))
                // Never change it: Windows finds the installed ALO by it.
                upgradeUuid = "983a6ad1-2e96-433b-94fd-61a0ab1b523e"
            }
        }
    }
}

tasks.processResources {
    from(rootProject.file("LICENSE")) { into("META-INF") }
    from("icons/alo.ico") { into("alo") }
}

// jpackage cannot be told what an installer does besides copying files, but it takes another main.wxs
// from its resource folder: its own one, out of this JDK, with ALO's actions in it.
tasks.withType<AbstractJPackageTask>().matching { it.name == "packageMsi" }.configureEach {
    val actions = layout.projectDirectory.file("installer/actions.wxi").asFile
    val resources = layout.buildDirectory.dir("compose/tmp/resources")
    inputs.file(actions)
    // The plugin empties the folder when the task starts and asks for these arguments after that.
    freeArgs.addAll(provider {
        val original = Files.readString(Path.of(URI("jrt:/jdk.jpackage/jdk/jpackage/internal/resources/main.wxs")))
        check("</Product>" in original) { "jpackage's main.wxs has changed" }
        resources.get().asFile.apply { mkdirs() }.resolve("main.wxs")
            .writeText(original.replace("</Product>", actions.readText() + "</Product>"))
        emptyList<String>()
    })
}

// The same app without an installer. The marker tells ALO that Windows' installer cannot update it.
val portableMarker by tasks.registering(WriteProperties::class) {
    destinationFile.set(layout.buildDirectory.file("portable/portable.txt"))
    comment = "This copy of ALO runs without being installed."
}
val portableZip by tasks.registering(Zip::class) {
    dependsOn("createDistributable")
    from(layout.buildDirectory.dir("compose/binaries/main/app"))
    from(portableMarker) { into("ALO") }
    archiveFileName.set("ALO-portable.zip")
    destinationDirectory.set(layout.buildDirectory.dir("portable-zip"))
    isZip64 = true
}

tasks.test {
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

/**
 * Gives the shared code what Android's build tools give the phone version: `R` and `BuildConfig`.
 * The texts are the phone's own strings.xml files; a string in desktop/src/main/res replaces the
 * phone's one of the same name.
 */
@CacheableTask
abstract class GenerateAloSources : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val androidRes: DirectoryProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val desktopRes: DirectoryProperty
    @get:Input abstract val versionName: Property<String>
    @get:Input abstract val updateFeed: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile.apply { deleteRecursively() }
        val texts = File(out, "resources/alo/strings").apply { mkdirs() }
        val names = mapOf("string" to sortedSetOf<String>(), "plurals" to sortedSetOf())
        for ((folder, language) in listOf("values" to "en", "values-zh-rCN" to "zh")) {
            val lines = sortedMapOf<String, String>()
            for (res in listOf(androidRes, desktopRes)) {
                val file = res.get().file("$folder/strings.xml").asFile.takeIf { it.exists() } ?: continue
                val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
                val nodes = root.childNodes
                for (i in 0 until nodes.length) {
                    val node = nodes.item(i) as? org.w3c.dom.Element ?: continue
                    val name = node.getAttribute("name")
                    when (node.tagName) {
                        "string" -> lines["string.$name"] = unescape(node.textContent)
                        "plurals" -> {
                            val items = node.getElementsByTagName("item")
                            for (n in 0 until items.length) {
                                val item = items.item(n) as org.w3c.dom.Element
                                lines["plurals.$name.${item.getAttribute("quantity")}"] = unescape(item.textContent)
                            }
                        }
                        else -> continue
                    }
                    names.getValue(node.tagName) += name
                }
            }
            val properties = Properties().apply { putAll(lines) }
            // Without the date Java writes on top, so the same texts give the same file.
            val stored = StringWriter().also { properties.store(it, null) }.toString().lines().filterNot { it.startsWith("#") }
            File(texts, "$language.properties").writeText(stored.sorted().joinToString("\n"))
        }
        val images = listOf("drawable" to "alo_logo")
        for ((type, name) in images) {
            androidRes.get().file("$type-nodpi/$name.png").asFile.copyTo(File(out, "resources/alo/$type/$name.png"))
        }
        val code = File(out, "kotlin/com/alo/downloader").apply { mkdirs() }
        var id = 1
        fun block(type: String, entries: Collection<String>) = buildString {
            appendLine("    object $type {")
            entries.forEach { appendLine("        const val $it = ${id++}") }
            appendLine("    }")
        }
        fun table(name: String, type: String, entries: Collection<String>) =
            "    internal val $name: Map<Int, String> = mapOf(\n" + entries.joinToString("") { "        R.$type.$it to \"$it\",\n" } + "    )\n"
        val drawables = images.filter { it.first == "drawable" }.map { it.second }
        File(code, "R.kt").writeText(
            "package com.alo.downloader\n\nobject R {\n" +
                block("string", names.getValue("string")) + block("plurals", names.getValue("plurals")) + block("drawable", drawables) + "}\n\n" +
                "/** The names behind the numbers in [R]. */\ninternal object RNames {\n" +
                table("strings", "string", names.getValue("string")) + table("plurals", "plurals", names.getValue("plurals")) +
                table("drawables", "drawable", drawables) + "}\n",
        )
        File(code, "BuildConfig.kt").writeText(
            """
            package com.alo.downloader

            object BuildConfig {
                const val VERSION_NAME = "${versionName.get()}"
                const val UPDATE_FEED = "${updateFeed.get()}"
                val DEBUG = VERSION_NAME.endsWith("-dev")
            }
            """.trimIndent() + "\n",
        )
    }

    /** Android's own rules for text in strings.xml. */
    private fun unescape(raw: String): String {
        val text = raw.trim()
        if (text.length >= 2 && text.startsWith('"') && text.endsWith('"')) return text.substring(1, text.length - 1)
        val out = StringBuilder()
        var i = 0
        val flat = text.replace(Regex("""\s+"""), " ")
        while (i < flat.length) {
            val c = flat[i]
            if (c == '\\' && i + 1 < flat.length) {
                when (val next = flat[i + 1]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'u' -> { out.append(flat.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 }
                    else -> out.append(next)
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
