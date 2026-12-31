import java.io.StringWriter
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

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
    sourceSets.test { kotlin.srcDir("host/src/testSupport/kotlin") }
}

sourceSets.main {
    resources.srcDir(generateAlo.map { it.outputDir.dir("resources") })
    // The page script both versions run on Instagram and Threads.
    resources.srcDir(rootProject.file("app/src/main/assets"))
}

// TDLib's jar has its library for six systems, 80 MB that would only make ALO's download bigger.
val oneSystem: Attribute<Boolean> = Attribute.of("alo.oneSystem", Boolean::class.javaObjectType)
configurations.runtimeClasspath { attributes.attribute(oneSystem, true) }

dependencies {
    attributesSchema { attribute(oneSystem) }
    artifactTypes.maybeCreate("jar").attributes.attribute(oneSystem, false)
    registerTransform(KeepOneSystem::class) {
        val type = ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE
        from.attribute(oneSystem, false).attribute(type, "jar")
        to.attribute(oneSystem, true).attribute(type, "jar")
    }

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
    // Makes Material 3 colours from Windows' accent colour, as Android does from the wallpaper.
    implementation(libs.material.kolor)
    implementation(libs.jna)
    implementation(libs.jna.platform)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.desktop.uiTestJUnit4)
}

// Everything the engines need besides ALO itself, from tools/desktop-bundle.py.
val bundle = layout.projectDirectory.dir("bundle")

// MSI only counts three numbers, and an update must be higher than what it replaces.
val msiVersion: String = versionParts.let { (major, minor, patch, beta) -> "$major.$minor.${patch * 1000 + beta}" }

/** The parts of Java ALO ships, half of all. The tests run with the same ones and no others. */
val runtimeModules = arrayOf(
    "java.base", "java.desktop", "java.instrument", "java.logging", "java.management", "java.naming", "java.net.http", "java.prefs",
    "java.scripting", "java.security.jgss", "java.sql", "java.xml", "jdk.accessibility", "jdk.unsupported",
    // Connections: elliptic curves, Windows' certificates, a proxy with a Windows login.
    "jdk.crypto.ec", "jdk.crypto.cryptoki", "jdk.crypto.mscapi", "jdk.security.auth", "jdk.security.jgss",
    // Texts and dates in other languages than English.
    "jdk.charsets", "jdk.localedata", "jdk.zipfs",
)

compose.desktop {
    application {
        mainClass = "com.alo.downloader.MainKt"
        // Java's notes for its own tools, written into Windows' Temp folder at every start.
        jvmArgs("-XX:-UsePerfData")
        nativeDistributions {
            // Only so that Compose fetches WiX; the task below makes the installer.
            targetFormats(TargetFormat.Msi)
            packageName = "ALO"
            packageVersion = msiVersion
            // Windows shows it above ALO's messages and in the task manager.
            description = "ALO"
            vendor = "ALO"
            modules(*runtimeModules)
            appResourcesRootDir.set(bundle)
            windows { iconFile.set(layout.projectDirectory.file("icons/alo.ico")) }
        }
    }
}

tasks.processResources {
    // Not as a page of the installer: one more click for everybody.
    from(rootProject.file("LICENSE")) { into("META-INF") }
}

tasks.matching { it.name == "createDistributable" }.configureEach {
    val script = layout.projectDirectory.file("installer/utf8.ps1").asFile
    val exe = layout.buildDirectory.file("compose/binaries/main/app/ALO/ALO.exe").get().asFile
    inputs.file(script)
    doFirst {
        val missing = listOf("python/python.exe", "tools/ffmpeg.exe", "bridge/alo_host.py").filterNot { bundle.file("windows-x64/$it").asFile.exists() }
        check(releaseTag == null || missing.isEmpty()) { "A release needs Python and the tools: run tools/desktop-bundle.py first ($missing)" }
    }
    val jars = layout.buildDirectory.dir("compose/binaries/main/app/ALO/app").get().asFile
    doLast {
        if (!exe.exists()) return@doLast
        keepUsedIcons(jars)
        val process = ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.path, "-Exe", exe.path)
            .redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { output }
    }
}

/** Material's icon library has 10,000 icons, 36 MB. A class that uses one has the icon's name in it. */
fun keepUsedIcons(folder: File) {
    val all = folder.listFiles()!!.filter { it.extension == "jar" }
    val icons = all.single { it.name.startsWith("material-icons-extended") }
    val name = Regex("""androidx/compose/material/icons/\w+(?:/\w+)?/\w+Kt""")
    val used = mutableSetOf<String>()
    for (jar in all - icons) ZipFile(jar).use { zip ->
        for (entry in zip.entries()) {
            if (!entry.name.endsWith(".class")) continue
            val text = zip.getInputStream(entry).use { it.readBytes() }.toString(Charsets.ISO_8859_1)
            if ("material/icons/" in text) name.findAll(text).forEach { used += it.value + ".class" }
        }
    }
    val small = File(folder, "icons.tmp")
    ZipFile(icons).use { zip ->
        ZipOutputStream(small.outputStream().buffered()).use { out ->
            for (entry in zip.entries()) {
                if (entry.name.endsWith("Kt.class") && entry.name !in used) continue
                out.putNextEntry(ZipEntry(entry.name))
                zip.getInputStream(entry).use { it.copyTo(out) }
            }
        }
    }
    logger.lifecycle("Icons: ${used.size} used, ${icons.length() / 1024} KB -> ${small.length() / 1024} KB")
    icons.delete()
    check(small.renameTo(icons)) { "cannot replace $icons" }
}

// Not Compose's packageMsi: that one cannot add what ALO's installer does besides copying files.
// jpackage takes another main.wxs, here its own one out of this JDK with installer/actions.wxi in it.
val installer by tasks.registering(Exec::class) {
    val actions = layout.projectDirectory.file("installer/actions.wxi").asFile
    val resources = layout.buildDirectory.dir("installer-resources").get().asFile
    val target = layout.buildDirectory.dir("installer").get().asFile
    val app = layout.buildDirectory.dir("compose/binaries/main/app/ALO")
    val quick = providers.gradleProperty("alo.quickInstaller").isPresent
    inputs.property("quick", quick)
    dependsOn("createDistributable", rootProject.tasks.matching { it.name == "unzipWix" })
    inputs.file(actions)
    inputs.dir(app)
    outputs.dir(target)
    environment("PATH", rootProject.layout.buildDirectory.dir("wix311").get().asFile.path + File.pathSeparator + System.getenv("PATH"))
    commandLine(
        File(System.getProperty("java.home"), "bin/jpackage").path,
        "--type", "msi", "--app-image", app.get().asFile.path, "--dest", target.path, "--resource-dir", resources.path,
        "--name", "ALO", "--app-version", msiVersion, "--vendor", "ALO", "--description", "ALO",
        // In the user's AppData\Local. Not the default, "ALO": there are the logins and the library,
        // and uninstalling deletes the whole install folder. WiX refuses "Programs\ALO".
        "--win-per-user-install", "--install-dir", "ALO Downloader",
        "--win-menu", "--win-menu-group", "ALO", "--win-shortcut",
        // Never change it: Windows finds the installed ALO by it.
        "--win-upgrade-uuid", "983a6ad1-2e96-433b-94fd-61a0ab1b523e",
    )
    doFirst {
        val original = Files.readString(Path.of(URI("jrt:/jdk.jpackage/jdk/jpackage/internal/resources/main.wxs")))
        check("</Product>" in original) { "jpackage's main.wxs has changed" }
        resources.mkdirs()
        val media = Regex("""<Media [^>]*(?=/>)""")
        check(media.containsMatchIn(original)) { "jpackage's main.wxs has changed" }
        // An eighth smaller than WiX' usual packing, for a minute and a half more.
        val small = if (quick) original else media.replace(original) { it.value + " CompressionLevel=\"high\" " }
        File(resources, "main.wxs").writeText(small.replace("</Product>", actions.readText() + "</Product>"))
        target.deleteRecursively()
    }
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
    // The made-up websites and the player's CPU measurement need two parts more.
    jvmArgs("--limit-modules", (runtimeModules + "jdk.httpserver" + "jdk.management").joinToString(","))
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = providers.gradleProperty("alo.showOutput").isPresent
    }
}

abstract class KeepOneSystem : TransformAction<TransformParameters.None> {
    @get:InputArtifact abstract val jar: Provider<FileSystemLocation>

    override fun transform(outputs: TransformOutputs) {
        val source = jar.get().asFile
        if (!source.name.startsWith("tdl-coroutines")) return outputs.file(source).let { }
        val system = if (System.getProperty("os.name").startsWith("Windows")) "windows-x64" else "linux-x64"
        ZipFile(source).use { zip ->
            ZipOutputStream(outputs.file(source.name).outputStream().buffered()).use { out ->
                for (entry in zip.entries()) {
                    if (entry.name.startsWith("libs/") && !entry.name.startsWith("libs/$system")) continue
                    out.putNextEntry(ZipEntry(entry.name))
                    zip.getInputStream(entry).use { it.copyTo(out) }
                }
            }
        }
    }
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
