plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// The SESL builds replace these stock artifacts (same package names), so a stock copy arriving transitively gives
// duplicate classes. Excluded in every configuration of every module: compile, runtime, unit and instrumented tests.
val stockArtifactsReplacedBySesl = listOf(
    "androidx.core" to "core",
    "androidx.core" to "core-ktx",
    "androidx.customview" to "customview",
    "androidx.coordinatorlayout" to "coordinatorlayout",
    "androidx.drawerlayout" to "drawerlayout",
    "androidx.viewpager2" to "viewpager2",
    "androidx.viewpager" to "viewpager",
    "androidx.appcompat" to "appcompat",
    "androidx.fragment" to "fragment",
    "androidx.fragment" to "fragment-ktx",
    "androidx.preference" to "preference",
    "androidx.recyclerview" to "recyclerview",
    "androidx.slidingpanelayout" to "slidingpanelayout",
    "androidx.swiperefreshlayout" to "swiperefreshlayout",
    "com.google.android.material" to "material",
    // All SESL picker artifacts declare the manifest namespace androidx.picker, which the manifest merger rejects as a
    // duplicate. picker-basic stays (SESL appcompat's themes reference its date and time picker dialogs).
    "sesl.androidx.picker" to "picker-color",
    "sesl.androidx.picker" to "picker-app",
)

// SESL material rev13 declares fragment rev2, which was never published; rev1 links fine.
val seslFragment = libs.sesl.fragment.get().let { "${it.module}:${it.versionConstraint.requiredVersion}" }

subprojects {
    configurations.configureEach {
        stockArtifactsReplacedBySesl.forEach { (group, module) -> exclude(group = group, module = module) }
        resolutionStrategy.force(seslFragment)
    }
}
