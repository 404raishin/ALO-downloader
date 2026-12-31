import java.util.Properties
import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.chaquopy)
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? =
    keystoreProps.getProperty(key) ?: System.getenv(env)?.takeIf { it.isNotBlank() }

// The release job passes its tag. Code: v0.1.0-beta.18 is 100018 and v0.1.0 is 100999, so a
// final release is newer than its betas; builds without a tag keep a code below all of them.
val releaseTag: String? = System.getenv("ALO_RELEASE_TAG")?.trim()?.takeIf { it.isNotEmpty() }
val releaseVersionCode: Int? = releaseTag?.let { tag ->
    val match = Regex("""v(\d+)\.(\d+)\.(\d+)(?:-beta\.(\d+))?""").matchEntire(tag)
    val (major, minor, patch) = match?.destructured
        ?: throw GradleException("Release tag '$tag' must look like v1.2.3 or v1.2.3-beta.4")
    val beta = match.groupValues[4].ifEmpty { "999" }.toInt()
    if (major.toInt() > 200 || minor.toInt() > 99 || patch.toInt() > 99 || beta > 999 || (beta == 999 && "-" in tag)) {
        throw GradleException("Release tag '$tag' has a number too big for a version code")
    }
    ((major.toInt() * 100 + minor.toInt()) * 100 + patch.toInt()) * 1000 + beta
}

// ABIs to build, e.g. `./gradlew assembleDebug -Palo.abis=x86_64` for the x86_64 emulator.
// Published APKs are 64-bit ARM only: Chaquopy's Python 3.15 has no 32-bit ARM build, and
// curl_cffi (browser impersonation) ships an Android wheel for arm64-v8a only.
val supportedAbis = setOf("arm64-v8a", "x86_64")
val abis: List<String> = (findProperty("alo.abis") as String? ?: "arm64-v8a")
    .split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
require(abis.isNotEmpty() && abis.all { it in supportedAbis }) {
    "alo.abis must be a comma-separated subset of $supportedAbis, got '${findProperty("alo.abis")}'"
}

// curl_cffi 0.17.1 only has an Android wheel for cp315 arm64-v8a, and it needs cffi>=2.1.1,
// which is not on PyPI for Android: we build it ourselves and keep the wheel in app/wheels/.
// Chaquopy installs the same requirements for every ABI in a build, so curl_cffi is only
// added when the build is arm64-v8a alone and the cffi wheel is present.
val wheelsDir = file("wheels")
val cffiWheel: File? = wheelsDir.listFiles()
    ?.filter { it.name.startsWith("cffi-") && it.name.endsWith(".whl") && "cp315" in it.name && "arm64_v8a" in it.name }
    ?.maxByOrNull { it.name }
val installCurlCffi = abis == listOf("arm64-v8a") && cffiWheel != null
val cffiVersion: String? = cffiWheel?.name?.split("-")?.getOrNull(1)
if (!installCurlCffi) {
    logger.warn(
        "ALO: skipping curl_cffi (browser impersonation): " +
            if (abis != listOf("arm64-v8a")) "ABIs are $abis, curl_cffi needs exactly [arm64-v8a]"
            else "no cp315 arm64_v8a cffi wheel in ${wheelsDir.path}",
    )
}

android {
    namespace = "com.alo.downloader"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.alo.downloader"
        minSdk = 24
        targetSdk = 36
        versionCode = releaseVersionCode ?: 2
        versionName = releaseTag?.removePrefix("v") ?: "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
        ndk { abiFilters += abis }
        // Whether this build bundles curl_cffi (browser impersonation); read by the tests.
        buildConfigField("boolean", "CURL_CFFI_BUNDLED", installCurlCffi.toString())
        // Where ALO looks for new versions of itself; the update test points it at the runner.
        val updateFeed = System.getenv("ALO_UPDATE_FEED")?.takeIf { it.isNotBlank() }
            // As many as GitHub gives: the Windows releases are in the same list and must not push the phone's out.
            ?: "https://api.github.com/repos/404raishin/ALO-downloader/releases?per_page=100"
        buildConfigField("String", "UPDATE_FEED", "\"$updateFeed\"")
    }

    signingConfigs {
        create("release") {
            val storePath = signingValue("storeFile", "ALO_KEYSTORE_FILE")
            if (storePath != null && file(storePath).exists()) {
                storeFile = file(storePath)
                storePassword = signingValue("storePassword", "ALO_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "ALO_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "ALO_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val release = signingConfigs.getByName("release")
            // Without a configured keystore the release APK is signed with the debug key so it
            // stays installable; real releases set ALO_KEYSTORE_* secrets in CI.
            signingConfig = if (release.storeFile != null) release else signingConfigs.getByName("debug")
        }
    }

    // Several ABIs: one APK per ABI plus a universal one. A single ABI (the default arm64-v8a)
    // needs no splits (AGP also refuses splits without a universal APK while ndk.abiFilters is
    // set, and Chaquopy reads abiFilters), so it builds one APK named like a split one below.
    splits {
        abi {
            isEnable = abis.size > 1
            reset()
            include(*abis.toTypedArray())
            isUniversalApk = true
        }
    }
    if (abis.size == 1) {
        applicationVariants.all {
            val buildTypeName = buildType.name
            outputs.all {
                (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                    "app-${abis.single()}-$buildTypeName.apk"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Code the Windows version uses too; see desktop/README.md.
    sourceSets.getByName("main").kotlin.srcDir(rootProject.file("shared/src/main/kotlin"))

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        // youtubedl-android executes python/ffmpeg from nativeLibraryDir, so they must be extracted.
        jniLibs { useLegacyPackaging = true }
        resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*") }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

chaquopy {
    defaultConfig {
        // Python 3.15 (Chaquopy 17.2): 64-bit only (arm64-v8a, x86_64); the build machine needs a
        // matching Python 3.15 on PATH.
        version = "3.15"
        pip {
            install("gallery-dl==1.32.22")
            // SOCKS proxy support for gallery-dl's requests session.
            install("PySocks==1.7.1")
            // yt-dlp runs in this Python too (alo_ytdlp.py). Its [default] extra is not used
            // because brotli, pycryptodomex and websockets need native Android wheels; yt-dlp
            // works without them. The pure-Python parts of [default] are listed here; requests,
            // urllib3 and certifi already come with gallery-dl.
            install("yt-dlp==2026.12.12")
            // YouTube's JS challenge solver scripts, run in QuickJS.
            install("yt-dlp-ejs==0.9.0")
            // Embeds thumbnails into m4a/mp3/opus files.
            install("mutagen==1.48.1")
            if (installCurlCffi) {
                // Lets pip find our own cffi wheel next to the ones on PyPI.
                options("--find-links", wheelsDir.absolutePath)
                install("cffi==$cffiVersion")
                install("curl_cffi==0.17.1")
            }
        }
    }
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
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.webkit)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.security.crypto)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network)
    implementation(libs.coil.video)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)

    implementation(libs.youtubedl.library)
    implementation(libs.youtubedl.ffmpeg)
    implementation(libs.youtubedl.aria2c)
    implementation(libs.tdl.coroutines)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
