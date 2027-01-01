import javax.inject.Inject
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.fahadali.onemusic.engine"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        // Our own native code is built for phones; the app's builds carry no other processor's either.
        ndk { abiFilters += "arm64-v8a" }
    }

    ndkVersion = "27.0.12077973"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_24
        targetCompatibility = JavaVersion.VERSION_24
    }

    lint {
        lintConfig = rootProject.file("lint.xml")
        // What ships is checked; the tests have their own way of being wrong.
        ignoreTestSources = true
    }

    testOptions {
        // Plain JVM tests: android.* calls (Log and the like) return defaults instead of throwing.
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_24)
    }
}

/*
 * NewPipeExtractor ships org.schabi.newpipe.extractor.utils.Utils, and src/main/java carries a patched copy at the
 * same path (see that file for why). A release build merges every input into one dex set, where two definitions of
 * one class fail ("defined multiple times"), so the library's copy is taken out of its jar before dexing.
 *
 * The artifact is resolved on its own and non-transitively, only to re-jar it. The dependencies its module would
 * have brought are declared by hand below (libs.bundles.newpipe.runtime). When the version changes, re-derive that
 * list from the runtime variant of the module's metadata.
 */
val newPipeExtractorJar: Configuration by configurations.creating {
    isTransitive = false
    isCanBeConsumed = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}
dependencies {
    newPipeExtractorJar(libs.newpipe.extractor)
}
// The jar is read through the configuration's lazy elements (resolved when the task runs, not while the build is
// configured) and an injected ArchiveOperations instead of Project.zipTree.
interface InjectedArchives {
    @get:Inject val archives: ArchiveOperations
}
val stripNewPipeExtractorUtils = tasks.register<org.gradle.api.tasks.bundling.Jar>("stripNewPipeExtractorUtils") {
    val archives = objects.newInstance<InjectedArchives>().archives
    archiveFileName.set("NewPipeExtractor-${libs.versions.newpipe.get()}-noutils.jar")
    destinationDirectory.set(layout.buildDirectory.dir("stripped-libs"))
    from(newPipeExtractorJar.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) {
        // The class and any nested or synthetic siblings, so nothing of the jar's Utils survives.
        exclude("org/schabi/newpipe/extractor/utils/Utils.class")
        exclude("org/schabi/newpipe/extractor/utils/Utils\$*.class")
    }
}

dependencies {
    // The engine publishes its state as StateFlows, which are part of its API.
    api(libs.kotlinx.coroutines.core)
    // The queue is made of Media3 items and the session player is a Media3 player: both are part of the engine's API.
    api(libs.media3.exoplayer)
    api(libs.media3.session)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.kotlinx.serialization.json)
    // The root build leaves out stock androidx.core everywhere, so the engine needs the One UI build on its own classpath.
    implementation(libs.sesl.core)

    // YouTube: the innertube client (Ktor on OkHttp), innertubex for stream extraction, and NewPipe's extractor as the
    // fallback (stripped of its Utils, see above) with its runtime dependencies. Streams are read through OkHttp.
    implementation(libs.bundles.ktor)
    implementation(libs.innertubex.android)
    implementation(files(stripNewPipeExtractorUtils))
    implementation(libs.bundles.newpipe.runtime)
    implementation(libs.media3.datasource.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
