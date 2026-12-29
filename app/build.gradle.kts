/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.agp.application)
    alias(libs.plugins.kotlin.plugin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.mikepenz.aboutlibraries)
    alias(libs.plugins.kotest)
    alias(libs.plugins.kotlinx.kover)
}

val projectMinSdk: String by project
val projectTargetSdk: String by project
val projectCompileSdk: String by project
val projectVersionCode: String by project
val projectVersionName: String by project
val projectVersionNameSuffix = projectVersionName.substringAfter("-", "").let { suffix ->
    if (suffix.isNotEmpty()) {
        "-$suffix"
    } else {
        suffix
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        freeCompilerArgs.set(listOf(
            "-opt-in=kotlin.contracts.ExperimentalContracts",
            "-jvm-default=enable",
            "-Xwhen-guards",
            "-Xexplicit-backing-fields",
            "-Xcontext-parameters",
            "-XXLanguage:+LocalTypeAliases",
        ))
    }
}

configure<ApplicationExtension> {
    namespace = "dev.patrickgold.florisboard"
    compileSdk = projectCompileSdk.toInt()
    buildToolsVersion = tools.versions.buildTools.get()
    ndkVersion = tools.versions.ndk.get()

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    defaultConfig {
        applicationId = "io.github.davnozdu.dictator"
        minSdk = projectMinSdk.toInt()
        targetSdk = projectTargetSdk.toInt()
        versionCode = projectVersionCode.toInt()
        versionName = projectVersionName.substringBefore("-")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Dictator runs on 64-bit ARM phones only, so nothing else is fetched, built or shipped.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        buildConfigField("String", "BUILD_COMMIT_HASH", "\"${getGitCommitHash().get()}\"")

        sourceSets {
            maybeCreate("main").apply {
                // Not src/main/assets itself: see TrimAssets at the end of this file.
                assets.directories.clear()
            }
        }
    }

    // The GigaAM engine, the only native code built here; sherpa-onnx comes ready-made.
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = tools.versions.cmake.get()
        }
    }

    bundle {
        language {
            // We disable language split because FlorisBoard does not use
            // runtime Google Play Service APIs and thus cannot dynamically
            // request to download the language resources for a specific locale.
            enableSplit = false
        }
    }

    // The interface languages. The other values-* folders stay in the source, where the author keeps changing
    // them, and are left out of the APK here; that way a merge from upstream has nothing to conflict with.
    androidResources {
        localeFilters += listOf("en", "ru", "cs")
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    // Release signing. Credentials live in a local, untracked `keystore.properties` at the repo root
    // (see keystore.properties.template) so the keystore/passwords never get committed. When the file
    // is absent (e.g. on CI without secrets, or a contributor's machine) the release build simply has
    // no signing config attached and falls back to an unsigned build, exactly as before.
    //
    // IMPORTANT: For uploads to Google Play this must be the *upload key* the existing
    // net.devemperor.dictate listing expects (the old Java app's key) — a fresh key gets rejected.
    val keystorePropsFile = rootProject.file("keystore.properties")
    val keystoreProps = if (keystorePropsFile.exists()) {
        Properties().apply { keystorePropsFile.inputStream().use { load(it) } }
    } else {
        null
    }
    signingConfigs {
        keystoreProps?.let { props ->
            create("release") {
                storeFile = rootProject.file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        named("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug+${getGitCommitHash(short = true).get()}"

            isDebuggable = true
            isJniDebuggable = false
        }

        create("beta") {
            applicationIdSuffix = ".beta"
            versionNameSuffix = projectVersionNameSuffix

            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            isMinifyEnabled = true
            isShrinkResources = true
        }

        named("release") {
            versionNameSuffix = projectVersionNameSuffix

            if (keystoreProps != null) {
                signingConfig = signingConfigs.getByName("release")
            }

            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            isMinifyEnabled = true
            isShrinkResources = true
        }

        create("benchmark") {
            initWith(getByName("release"))

            applicationIdSuffix = ".bench"
            versionNameSuffix = "-bench+${getGitCommitHash(short = true).get()}"

            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    // No `baseline` here on purpose: app/lint.xml is lint's *configuration* file, which lint picks up
    // from the module directory on its own. Naming it as a baseline made lint read the severity
    // overrides as recorded findings and left every real issue unbaselined, so any fatal one failed
    // the release build (issue #332).

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
        unitTests.all {
            it.useJUnitPlatform()
        }
    }
}

aboutLibraries {
    collect {
        configPath = file("src/main/config")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.expandProjection", "true")
}

tasks.withType<Test> {
    testLogging {
        events = setOf(TestLogEvent.FAILED, TestLogEvent.PASSED, TestLogEvent.SKIPPED)
    }
    // Gradle hands a test JVM 512 MB unless told otherwise, and the property tests in
    // ImeWindowControllerEditorMoveTest build a datastore and a controller per iteration — with the
    // coverage agent attached that runs out of heap partway through the suite. On a memory-tight
    // machine it surfaces as an OutOfMemoryError, on a roomier one as a test worker that never
    // finishes shutting down (issue #331).
    maxHeapSize = "2g"
    useJUnitPlatform()
}

kover {
    useJacoco()
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    // testImplementation(composeBom)
    // androidTestImplementation(composeBom)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.autofill)
    implementation(libs.androidx.collection.ktx)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.runtime.livedata)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.emoji2)
    implementation(libs.androidx.emoji2.views)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.profileinstaller)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.window.core)
    implementation(libs.cache4k)
    implementation(libs.kotlin.reflect)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.mikepenz.aboutlibraries.core)
    implementation(libs.mikepenz.aboutlibraries.compose)
    implementation(libs.okhttp)
    implementation(libs.patrickgold.compose.tooltip)
    implementation(libs.patrickgold.jetpref.datastore.model)
    ksp(libs.patrickgold.jetpref.datastore.model.processor)
    implementation(libs.patrickgold.jetpref.datastore.ui)
    implementation(libs.patrickgold.jetpref.material.ui)

    // sherpa-onnx on-device STT spike (issue #104). Vendored from the v1.13.3 GitHub release AAR:
    // the Kotlin/JNI API as a jar here; the matching native .so live in src/main/jniLibs/<abi>/.
    // Not on Maven Central, so consumed as a local file (see private/docs/research/sherpa-onnx-feasibility.md).
    implementation(files("libs/sherpa-onnx-1.13.3.jar"))
    // Generic ONNX Runtime Java/JNI bridge for Smart Turn v3. The matching 1.24.3 runtime is already
    // shipped by sherpa-onnx; tools/fetch-sherpa-onnx.sh extracts only the API jar + tiny JNI bridge,
    // avoiding a second ~20–27 MB copy of libonnxruntime per ABI.
    implementation(files("libs/onnxruntime-android-1.24.3.jar"))

    implementation(projects.lib.android)
    implementation(projects.lib.color)
    implementation(projects.lib.dictateCore)
    implementation(projects.lib.compose)

    implementation(projects.lib.kotlin)
    implementation(projects.lib.snygg)

    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.espresso.core)
}

// On-device STT (issue #104): the sherpa-onnx native libs are vendored, not committed (see
// .gitignore). Fail early with a clear instruction instead of a cryptic linker error if a fresh
// clone hasn't fetched them yet.
val verifySherpaOnnxLibs by tasks.registering {
    // Resolve paths at configuration time so the action captures only plain Files (configuration
    // cache cannot serialize references to Gradle script/Project objects).
    val projectDir = layout.projectDirectory
    val required = buildList {
        add(projectDir.file("libs/sherpa-onnx-1.13.3.jar").asFile)
        add(projectDir.file("libs/onnxruntime-android-1.24.3.jar").asFile)
        // Must match the abiFilters above. A missing ABI here would not fail the build — it would
        // produce a split for that architecture carrying no sherpa-onnx at all, which installs
        // happily and then dies the first time on-device transcription or the VAD is touched.
        for (abi in listOf("arm64-v8a")) {
            add(projectDir.file("src/main/jniLibs/$abi/libonnxruntime.so").asFile)
            add(projectDir.file("src/main/jniLibs/$abi/libonnxruntime4j_jni.so").asFile)
            add(projectDir.file("src/main/jniLibs/$abi/libsherpa-onnx-jni.so").asFile)
        }
    }
    doLast {
        val missing = required.filterNot { it.exists() }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Missing vendored sherpa-onnx native libs:\n" +
                    missing.joinToString("\n") { "  - ${it.name}" } +
                    "\n\nRun:  tools/fetch-sherpa-onnx.sh",
            )
        }
    }
}
tasks.named("preBuild").configure { dependsOn(verifySherpaOnnxLibs) }

fun getGitCommitHash(short: Boolean = false): Provider<String> {
    if (!File(".git").exists()) {
        return providers.provider { "null" }
    }

    val execProvider = providers.exec {
        if (short) {
            commandLine("git", "rev-parse", "--short", "HEAD")
        } else {
            commandLine("git", "rev-parse", "HEAD")
        }
    }
    return execProvider.standardOutput.asText.map { it.trim() }
}

/**
 * The assets without the languages Dictator has no use for.
 *
 * src/main/assets stays as Dictate ships it, some fifty languages, so that an update from there merges without
 * conflicts and the author's tests keep reading what they expect. What goes into the APK is this copy.
 */
abstract class TrimAssets : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty

    @get:Input
    abstract val languages: SetProperty<String>

    /** The layouts to keep, by kind. A kind that is not named keeps all of its layouts. */
    @get:Input
    abstract val layouts: MapProperty<String, Set<String>>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun trim() {
        val from = source.get().asFile
        val to = output.get().asFile
        val keptLanguages = languages.get()
        val keptLayouts = layouts.get()
        val keptPopups = keptLanguages + "default"
        to.deleteRecursively()

        val keyboard = "ime/keyboard"
        val popupFile = Regex("$keyboard/org\\.florisboard\\.localization/popupMappings/(.+)\\.json")
        val layoutFile = Regex("$keyboard/org\\.florisboard\\.layouts/layouts/([^/]+)/(.+)\\.json")
        val dictionaryFile = Regex("ime/dict/([a-z]+)[._].*")
        val emojiFile = Regex("ime/media/emoji/annotations/(.+)\\.txt")
        from.walkTopDown().filter { it.isFile }.forEach { file ->
            val path = file.relativeTo(from).invariantSeparatorsPath
            // Czech uses the statistical dictionary until a Latin network ships.
            if (path == "ime/glide/cs.words" && !from.resolve("ime/glide/latin.bin").isFile) return@forEach
            val keep = popupFile.matchEntire(path)?.let { it.groupValues[1] in keptPopups }
                ?: layoutFile.matchEntire(path)?.let { m ->
                    keptLayouts[m.groupValues[1]]?.contains(m.groupValues[2]) ?: true
                }
                ?: dictionaryFile.matchEntire(path)?.let { it.groupValues[1] in keptLanguages }
                ?: emojiFile.matchEntire(path)?.let { it.groupValues[1] in keptLanguages }
                ?: !path.startsWith("ime/languagepack/org.florisboard.hanshapebasedbasicpack/")
            if (keep) file.copyTo(to.resolve(path))
        }

        // The registries have to agree with the files, or the app offers what it cannot load.
        rewrite(to.resolve("$keyboard/org.florisboard.localization/extension.json")) { json ->
            json["popupMappings"] = json.list("popupMappings").filter { it["id"] in keptPopups }
            json["subtypePresets"] = json.list("subtypePresets")
                .filter { it["languageTag"].toString().substringBefore('-') in keptLanguages }
        }
        rewrite(to.resolve("$keyboard/org.florisboard.layouts/extension.json")) { json ->
            @Suppress("UNCHECKED_CAST")
            val kinds = json["layouts"] as MutableMap<String, Any?>
            for ((kind, kept) in keptLayouts) kinds[kind] = kinds.list(kind).filter { it["id"] in kept }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.list(key: String) = getValue(key) as List<Map<String, Any?>>

    @Suppress("UNCHECKED_CAST")
    private fun rewrite(file: File, edit: (MutableMap<String, Any?>) -> Unit) {
        val json = JsonSlurper().parse(file) as MutableMap<String, Any?>
        edit(json)
        file.writeText(JsonOutput.toJson(json))
    }
}

val trimAssets by tasks.registering(TrimAssets::class) {
    source = layout.projectDirectory.dir("src/main/assets")
    languages = setOf("en", "ru", "cs")
    layouts = mapOf(
        "characters" to setOf(
            "qwerty", "qwertz", "jcuken_russian", "russian_phonetic", "diktor",
            "colemak", "colemak_dh", "colemak_dhm", "dvorak", "workman",
        ),
        "charactersMod" to setOf("default", "diktor", "dvorak"),
        "numericAdvanced" to setOf("western_arabic", "western_arabic_pc"),
        "numericRow" to setOf("western_arabic", "czech"),
        "symbols" to setOf("western", "western_additional_symbols", "western_samsung"),
        "symbolsMod" to setOf("default"),
        "symbols2" to setOf("western", "western_samsung"),
        "symbols2Mod" to setOf("default"),
    )
}

extensions.configure<ApplicationAndroidComponentsExtension> {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(trimAssets, TrimAssets::output)
    }
}
