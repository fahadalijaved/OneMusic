import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use(::load)
}

/** A setting from a Gradle property, local.properties or the environment, in that order. Blank counts as unset. */
fun setting(name: String): String? =
    (providers.gradleProperty(name).orNull ?: localProps.getProperty(name) ?: System.getenv(name))
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

// Every CI build installs over the one before it: the version code follows the workflow's run number.
// Local builds count as run 0.
val runNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull() ?: 0

// A release names its version (VERSION_NAME): "1.2.3", before it the public betas "1.2.3-beta", "1.2.3-beta2", and before each of those
// its alphas, the builds for testers: "1.2.3-alpha2.1", "1.2.3-alpha2.2" lead to beta 2. The code follows from it, so each installs over
// the one before: 1020399, the betas 1020310 and 1020320, the alphas between them 1020311, 1020312. It is above every CI build's.
val releaseVersion = setting("VERSION_NAME")?.let { name ->
    val parts = Regex("""(\d+)\.(\d{1,2})\.(\d{1,2})(?:-(?:(beta)([2-9])?|alpha([1-9])\.([1-9])))?""").matchEntire(name)?.groupValues
        ?: throw GradleException("VERSION_NAME is not like 1.2.3, 1.2.3-beta2 or 1.2.3-alpha2.1: $name")
    val step = when {
        parts[6].isNotEmpty() -> (parts[6].toInt() - 1) * 10 + parts[7].toInt()
        parts[4].isNotEmpty() -> (parts[5].toIntOrNull() ?: 1) * 10
        else -> 99
    }
    name to (parts[1].toInt() * 10_000 + parts[2].toInt() * 100 + parts[3].toInt()) * 100 + step
}

android {
    namespace = "com.fahadali.onemusic"
    // SESL9 and oneui-design 0.9.19+ declare a minimum compile SDK of 37.1 in their AAR metadata.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.fahadali.onemusic"
        minSdk = 26
        targetSdk = 36
        versionCode = releaseVersion?.second ?: (100 + runNumber)
        versionName = releaseVersion?.first ?: "0.1.$runNumber"

        // The app's own Last.fm key and secret (last.fm/api/account/create): from local.properties or the environment, never from the
        // source. Without them Last.fm is not offered in Settings.
        for (name in listOf("LASTFM_API_KEY", "LASTFM_SECRET")) {
            val value = setting(name).orEmpty().replace("\\", "\\\\").replace("\"", "\\\"")
            buildConfigField("String", name, "\"$value\"")
        }
    }

    signingConfigs {
        // CI signs debug builds with OneMusic's own debug key (DEBUG_KEYSTORE_FILE, set by the workflow), so each CI
        // build installs over the previous one. Without it the default debug key is used.
        val debugStore = setting("DEBUG_KEYSTORE_FILE")?.let { file(it) }
        if (debugStore != null) {
            if (!debugStore.isFile) throw GradleException("DEBUG_KEYSTORE_FILE points at a missing file: $debugStore")
            getByName("debug") {
                storeFile = debugStore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        // Releases are signed with OneMusic's own key: RELEASE_SIGNING names a properties file outside the repository with storeFile,
        // storePassword, keyAlias and keyPassword. Without it a release build stays unsigned.
        setting("RELEASE_SIGNING")?.let { path ->
            val key = Properties().apply { file(path).inputStream().use(::load) }
            create("release") {
                storeFile = file(key.getProperty("storeFile"))
                storePassword = key.getProperty("storePassword")
                keyAlias = key.getProperty("keyAlias")
                keyPassword = key.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Libraries bring native code for four ABIs; the test phone is arm64.
            ndk { abiFilters += "arm64-v8a" }
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            // 64-bit phones: what the app is tried on.
            ndk { abiFilters += "arm64-v8a" }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Release's optimised code (R8, not debuggable), signed with the debug key so it installs over the CI debug builds:
        // what the app feels like on the phone. Debug builds run noticeably slower.
        create("fast") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            matchingFallbacks += "release"
            ndk { abiFilters += "arm64-v8a" }
        }
    }

    // Personal ARM64 builds only. Never package Spotify's executable or a user's API key.
    if (providers.gradleProperty("soloist").orNull == "true") {
        val runtime = rootProject.layout.projectDirectory.dir(".gradle/soloist")
        val libs = runtime.dir("arm64-v8a").asFile
        val expected = rootProject.file("tools/soloist/runtime.sha256").readLines().associate {
            val (hash, name) = it.split("  ")
            name to hash
        }
        require(libs.list()?.toSet() == expected.keys && expected.all { (name, hash) ->
            val digest = MessageDigest.getInstance("SHA-256").digest(libs.resolve(name).readBytes())
            HexFormat.of().formatHex(digest) == hash
        }) { "Run python3 tools/soloist/prepare.py to install the pinned Square runtime." }
        buildTypes.create("soloist") {
            initWith(buildTypes.getByName("fast"))
            matchingFallbacks += "release"
        }
        // Exercise the same manifest, resources and receiver in the existing debug test suite.
        sourceSets.getByName("debug").apply {
            manifest.srcFile("src/soloist/AndroidManifest.xml")
            java.srcDir("src/soloist/java")
            res.srcDir("src/soloist/res")
            jniLibs.srcDir(runtime)
        }
        sourceSets.getByName("testDebug").java.srcDir("src/testSoloist/java")
        sourceSets.getByName("soloist").jniLibs.srcDir(runtime)
        packaging.jniLibs.useLegacyPackaging = true
        packaging.jniLibs.keepDebugSymbols += "**/libsq*.so"
    }

    buildFeatures {
        // BuildConfig.DEBUG (logcat and StrictMode in debug builds only) and the version name for OneMusic's own user agent.
        buildConfig = true
    }

    // The SESL and oneui-design inline functions are compiled for a newer JVM target than the old default.
    // D8/R8 still dex everything down to minSdk 26.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_24
        targetCompatibility = JavaVersion.VERSION_24
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        lintConfig = rootProject.file("lint.xml")
        // What ships is checked; the tests have their own way of being wrong.
        ignoreTestSources = true
        // The One UI library's own check for these breaks off on Kotlin's light classes, and the whole run with it.
        disable += listOf("UseTypeSafeOnNewValueKtx", "UseOnNewValueUnsafeKtx")
    }

    testOptions {
        // Robolectric tests (the fold test, the screen renders) inflate the app's real layouts and themes.
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_24)
    }
}

// oneui-design brings Google's ML Kit barcode scanner (closed source, with Play services and Firebase parts) for its QR
// scanner screen, which OneMusic never opens (it has its own, ScanInviteActivity). Left out, so no closed-source library code goes into the APK (Settings > About >
// Third-party licences lists what is in it). Libraries can also bring files with licences of their own: two fonts that may not be
// redistributed are replaced by open ones of the same name in the app (NOTICE, tools/fonts/build_fonts.py), and CI checks every
// font in the APK (tools/font-licence-check.py).
configurations.configureEach {
    exclude(group = "com.google.android.gms", module = "play-services-mlkit-barcode-scanning")
    exclude(group = "com.google.mlkit", module = "barcode-scanning-common")
}

dependencies {
    implementation(project(":engine"))

    implementation(libs.bundles.sesl)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil)
    // Covers on the network (YouTube Music artwork), fetched through the app's OkHttp.
    implementation(libs.coil.network.okhttp)
    // Lyrics videos: the card drawn over the cover, with the song's own sound, encoded on the phone.
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    // The QR code of a session to join, read from the camera's picture (CameraX comes with oneui-design).
    implementation(libs.zxing)
    // Song info edited inside the files themselves.
    implementation(libs.taglib)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.media3.test.utils)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.roborazzi)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.androidx.test.ext.junit.ktx)
}

// Robolectric's Android runtime, resolved by Gradle like any other dependency (so CI caches it with the rest) and handed to
// Robolectric in offline mode. Left to Robolectric it is downloaded at test time by a plain HTTP request, which Maven Central
// answered with 429 (too many requests) on a CI runner.
val robolectricRuntime: Configuration by configurations.creating {
    isTransitive = false
}
dependencies {
    robolectricRuntime(libs.robolectric.android.all)
}

// The third-party modules the debug APK is built from ("group:name", one per line), for OpenSourceLibrariesTest: Settings > About >
// Third-party licences must cover every one of them, and nothing else.
abstract class RuntimeModulesTask : DefaultTask() {
    @get:Input
    abstract val root: Property<ResolvedComponentResult>

    /** Modules packed as file dependencies, which the resolved graph does not show ("group:name"). */
    @get:Input
    abstract val fileModules: ListProperty<String>

    @get:OutputFile
    abstract val output: RegularFileProperty

    @TaskAction
    fun write() {
        val modules = sortedSetOf<String>()
        modules += fileModules.get()
        val seen = HashSet<ResolvedComponentResult>()
        fun walk(component: ResolvedComponentResult) {
            if (!seen.add(component)) return
            (component.id as? ModuleComponentIdentifier)?.let { modules += "${it.group}:${it.module}" }
            component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { walk(it.selected) }
        }
        walk(root.get())
        output.get().asFile.writeText(modules.joinToString("\n", postfix = "\n"))
    }
}

val runtimeModules = tasks.register<RuntimeModulesTask>("runtimeModules") {
    root.set(provider { configurations.getByName("debugRuntimeClasspath") }.flatMap { it.incoming.resolutionResult.rootComponent })
    // The engine packs NewPipe's extractor as a re-jarred file (engine/build.gradle.kts, stripNewPipeExtractorUtils).
    fileModules.set(listOf("com.github.TeamNewPipe:NewPipeExtractor"))
    output.set(layout.buildDirectory.file("licences/runtime-modules.txt"))
}

// Unit tests run on the JVM. The Robolectric ones (the fold test, the screen renders) start an Android runtime per test class.
//
// Screen renders (src/test/.../screens) are slow and memory-hungry, so they run only when asked:
//   ./gradlew --no-daemon :app:testDebugUnitTest -Pscreens --tests '*screens*'
// Pictures go to app/build/screens (<screen>[-w<width>]-<light|dark>.png). Without -Pscreens the screens package is left out.
val screens = project.hasProperty("screens")
tasks.withType<Test>().configureEach {
    // Robolectric reaches into JDK internals that recent JDKs close by default.
    jvmArgs(
        "--enable-native-access=ALL-UNNAMED",
        "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
        "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
        "--add-opens=java.base/java.io=ALL-UNNAMED",
        "--add-opens=java.base/java.lang=ALL-UNNAMED",
        "--add-opens=java.base/java.util=ALL-UNNAMED",
        "--add-opens=java.base/java.nio=ALL-UNNAMED",
        "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
        "--add-opens=java.base/java.net=ALL-UNNAMED",
    )
    // A build server short of memory runs one test JVM at a time, at most 2 GB; GitHub's own machines say how many they take.
    maxHeapSize = "2g"
    maxParallelForks = providers.environmentVariable("TEST_FORKS").orNull?.toIntOrNull() ?: 1
    // -PtestPart=2/3: only the second third of the test classes, for machines that share the work. A class keeps its inner ones.
    providers.gradleProperty("testPart").orNull?.split("/")?.map(String::toInt)?.let { (part, parts) ->
        require(part in 1..parts) { "testPart is n/m, from 1/m to m/m" }
        exclude { !it.isDirectory && Math.floorMod(it.name.removeSuffix(".class").substringBefore('$').hashCode(), parts) != part - 1 }
    }
    // A fresh JVM per test class, so the app's singletons and Robolectric's looper of one class never leak into the next.
    forkEvery = 1
    systemProperty("robolectric.graphicsMode", "NATIVE")
    val runtime: FileCollection = robolectricRuntime
    inputs.files(runtime).withPropertyName("robolectricRuntime").withPathSensitivity(PathSensitivity.NAME_ONLY)
    jvmArgumentProviders += CommandLineArgumentProvider {
        listOf("-Drobolectric.offline=true", "-Drobolectric.dependency.dir=${runtime.singleFile.parentFile.absolutePath}")
    }
    val modulesList = runtimeModules.flatMap { it.output }
    inputs.file(modulesList).withPropertyName("runtimeModules").withPathSensitivity(PathSensitivity.NONE)
    jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Donemusic.runtimeModules=${modulesList.get().asFile.absolutePath}") }
    if (screens) {
        systemProperty("roborazzi.test.record", "true")
        systemProperty("screens.out", "${layout.buildDirectory.get().asFile}/screens")
    } else {
        exclude("**/screens/**")
    }
}
