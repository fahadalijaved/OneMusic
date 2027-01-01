package com.fahadali.onemusic.ui.settings

import androidx.annotation.StringRes
import com.fahadali.onemusic.R

/**
 * The third-party libraries in the app, as Settings > About OneMusic > Third-party licences lists them, each with its licence. A unit
 * test (OpenSourceLibrariesTest) checks this list against the libraries the build really packs into the APK: every one of them must be
 * covered by an entry here, and every entry must cover at least one of them. The same libraries are listed in NOTICE.
 */
object OpenSourceLibraries {

    enum class Licence(@param:StringRes val nameRes: Int) {
        APACHE_2(R.string.licence_apache),
        MIT(R.string.licence_mit),
        BSD_3(R.string.licence_bsd3),
        ISC(R.string.licence_isc),
        UNLICENSE(R.string.licence_unlicense),
        MPL_2(R.string.licence_mpl2),
        BSL_1(R.string.licence_bsl1),
        LGPL_2_1(R.string.licence_lgpl21),
        GPL_3(R.string.licence_gpl3),
        ONE_MUSIC_PERMISSION(R.string.licence_one_music_permission),
    }

    /**
     * One library as the list shows it. [modules] are the Maven modules it covers, as "group:name"; a "*" at the end of either part
     * matches any rest. [files] are files of its in the app's own source (app/src/main), for a part the app carries itself rather than
     * through a Maven module (a font). [text] is its licence text in assets/legal/licenses.
     */
    class Library(
        val name: String,
        val by: String,
        val licence: Licence,
        val text: String,
        val modules: List<String>,
        val files: List<String> = emptyList(),
    ) {
        fun covers(group: String, module: String): Boolean = modules.any { pattern ->
            val (g, m) = pattern.split(':', limit = 2)
            matches(g, group) && matches(m, module)
        }

        private fun matches(pattern: String, value: String) =
            if (pattern.endsWith("*")) value.startsWith(pattern.dropLast(1)) else value == pattern
    }

    private const val APACHE_TEXT = "Apache-2.0.txt"

    private fun apache(name: String, by: String, vararg modules: String) = Library(name, by, Licence.APACHE_2, APACHE_TEXT, modules.toList())

    val all: List<Library> = listOf(
        apache("AndroidX", "The Android Open Source Project", "androidx.*:*"),
        // Named on its own: ExoPlayer plays the songs, Transformer and its effects make the lyrics videos.
        apache("AndroidX Media3", "The Android Open Source Project", "androidx.media3:*"),
        Library(
            "One UI Sans Flex", "Josh Skinner, based on One UI Sans by Dalton Maag for Samsung",
            Licence.ONE_MUSIC_PERMISSION, "OneUISansFlex.txt", emptyList(), listOf("assets/one_ui_sans_flex.ttf"),
        ),
        Library("Roboto", "Christian Robertson for Google", Licence.APACHE_2, APACHE_TEXT, emptyList(), listOf("res/font/roboto_bold_latin.ttf")),
        apache("SESL AndroidX", "tribalfs, based on AndroidX", "sesl.androidx.*:*"),
        apache("SESL Material Components", "tribalfs, based on Material Components for Android", "sesl.com.google.android.material:*"),
        Library("oneui-design", "Tribalfs, Yanndroid and BlackMesa123", Licence.MIT, "MIT-oneui-design.txt", listOf("io.github.tribalfs:oneui-design")),
        Library(
            "One UI icons", "Yanndroid and BlackMesa123", Licence.MIT, "MIT-oneui-icons.txt", listOf("io.github.oneuiproject:icons"),
            // The index scroller's group mark: one glyph drawn from the pack's group icon.
            listOf("assets/sesl_indexscroll_group_font.ttf"),
        ),
        Library(
            "@thatjoshguy/oneui-icons", "OneUI Icons", Licence.MIT, "MIT-oneui-galaxy-audio.txt", emptyList(),
            files = listOf(
                "res/drawable/ic_output_buds4.xml",
                "res/drawable/ic_output_buds3.xml",
                "res/drawable/ic_output_buds2.xml",
                "res/drawable/ic_output_buds2_pro.xml",
                "res/drawable/ic_output_buds_pro.xml",
                "res/drawable/ic_output_buds.xml",
                "res/drawable/ic_output_buds_live.xml",
                "res/drawable/ic_output_buds_on.xml",
                "res/drawable/ic_output_gear_iconx.xml",
            ),
        ),
        apache("Kotlin", "JetBrains s.r.o. and Kotlin contributors", "org.jetbrains.kotlin:*"),
        apache("kotlinx.coroutines", "JetBrains s.r.o. and contributors", "org.jetbrains.kotlinx:kotlinx-coroutines-*"),
        apache("kotlinx.serialization", "JetBrains s.r.o. and contributors", "org.jetbrains.kotlinx:kotlinx-serialization-*"),
        apache("atomicfu", "JetBrains s.r.o. and contributors", "org.jetbrains.kotlinx:atomicfu*"),
        apache("JetBrains Java Annotations", "JetBrains s.r.o.", "org.jetbrains:annotations"),
        apache("Lottie", "Airbnb, Inc.", "com.airbnb.android:lottie"),
        apache("Coil", "Coil Contributors", "io.coil-kt.coil3:*"),
        apache("Okio", "Square, Inc.", "com.squareup.okio:*"),
        apache("OkHttp", "Square, Inc.", "com.squareup.okhttp3:*"),
        Library("Public Suffix List", "Mozilla Foundation and contributors, inside OkHttp", Licence.MPL_2, "MPL-2.0.txt", listOf("com.squareup.okhttp3:*")),
        apache("Ktor", "JetBrains s.r.o. and contributors", "io.ktor:*"),
        apache("kotlinx-io", "JetBrains s.r.o. and contributors", "org.jetbrains.kotlinx:kotlinx-io-*"),
        apache("quickjs-kt", "dokar3", "io.github.dokar3:*"),
        Library("QuickJS", "Fabrice Bellard and Charlie Gordon, inside quickjs-kt", Licence.MIT, "MIT-quickjs.txt", listOf("io.github.dokar3:quickjs-kt-android")),
        // Dual-licensed, Apache License 2.0 or MIT; listed under the first.
        apache("nanojson", "Matt Mastracci and contributors", "com.github.TeamNewPipe:nanojson"),
        Library("jsoup", "Jonathan Hedley", Licence.MIT, "MIT-jsoup.txt", listOf("org.jsoup:*")),
        // Not a module: the PoToken page follows its BotGuard flow (the page itself sits in the engine; this is where the app hosts it).
        Library(
            "BgUtils", "LuanRT", Licence.MIT, "MIT-bgutils.txt", emptyList(),
            listOf("java/com/fahadali/onemusic/youtube/PoTokenWebView.kt"),
        ),
        Library("SLF4J API", "QOS.ch Sarl", Licence.MIT, "MIT-slf4j.txt", listOf("org.slf4j:*")),
        Library("Rhino", "Mozilla Foundation and contributors", Licence.MPL_2, "MPL-2.0.txt", listOf("org.mozilla:*")),
        Library("innertubex", "MetrolistGroup and contributors", Licence.GPL_3, GPL_TEXT, listOf("com.github.MetrolistGroup.innertubex:*")),
        // Scripts innertubex carries, made by yt-dlp's EJS with two parsers in them.
        Library("EJS", "yt-dlp and contributors, inside innertubex", Licence.UNLICENSE, "Unlicense.txt", listOf("com.github.MetrolistGroup.innertubex:*")),
        Library("meriyah", "KFlash and others, inside EJS", Licence.ISC, "ISC-meriyah.txt", listOf("com.github.MetrolistGroup.innertubex:*")),
        Library("astring", "David Bonnet, inside EJS", Licence.MIT, "MIT-astring.txt", listOf("com.github.MetrolistGroup.innertubex:*")),
        // GPL-3.0-or-later. A stripped copy of the jar, plus one class carried in source (engine: org/schabi/newpipe/extractor/utils).
        Library("NewPipe Extractor", "Team NewPipe and contributors", Licence.GPL_3, GPL_TEXT, listOf("com.github.TeamNewPipe:NewPipeExtractor")),
        apache("TagLib for Android", "Kyant", "io.github.kyant0:taglib"),
        // Dual-licensed, LGPL 2.1 or MPL 1.1; listed under the first, which goes with the app's own licence.
        Library("TagLib", "Scott Wheeler, Urs Fleisch and contributors, inside TagLib for Android", Licence.LGPL_2_1, "LGPL-2.1.txt", listOf("io.github.kyant0:taglib")),
        // Native code the engine carries itself: DSD's compressed kind, and the decoders for what a phone may not play.
        Library(
            "DST decoder", "Peter Ross for FFmpeg, through DSD-Nexus", Licence.LGPL_2_1, "LGPL-2.1.txt", emptyList(),
            listOf("../../../engine/src/main/cpp/dsd/dst/decoder.c"),
        ),
        Library("Oboe", "The Android Open Source Project", Licence.APACHE_2, APACHE_TEXT, emptyList(), listOf("../../../engine/src/main/cpp/direct/exclusive_output.cpp")),
        // Under the LGPL 3, which lets it be used under the GPL 3 as the app is.
        Library("Mornye's DAC output", "zarzet", Licence.GPL_3, GPL_TEXT, emptyList(), listOf("../../../engine/src/main/java/com/fahadali/onemusic/engine/direct/usb/UsbDirectTransport.kt")),
        Library("libusb", "The libusb authors", Licence.LGPL_2_1, "LGPL-2.1.txt", emptyList(), listOf("../../../engine/src/main/cpp/direct/usb_transport.cpp")),
        Library(
            "librempeg", "Paul B Mahol and the FFmpeg developers", Licence.GPL_3, GPL_TEXT, emptyList(),
            listOf("../../../engine/native/ffmpeg/build.sh"),
        ),
        Library("UTF8-CPP", "Nemanja Trifunovic, inside TagLib", Licence.BSL_1, "BSL-1.0.txt", listOf("io.github.kyant0:taglib")),
        apache("ZXing", "ZXing authors", "com.google.zxing:*"),
        apache("Guava", "Google LLC", "com.google.guava:*"),
        apache("Dagger", "Google LLC", "com.google.dagger:*"),
        apache("Error Prone annotations", "Google LLC", "com.google.errorprone:*"),
        apache("J2ObjC annotations", "Google LLC", "com.google.j2objc:*"),
        apache("AutoValue annotations", "Google LLC", "com.google.auto.value:*"),
        apache("JSR 305 annotations", "FindBugs", "com.google.code.findbugs:jsr305"),
        apache("JSpecify", "The JSpecify Authors", "org.jspecify:*"),
        apache("javax.inject", "The JSR-330 Expert Group", "javax.inject:*"),
        apache("Jakarta Dependency Injection", "Eclipse Foundation", "jakarta.inject:*"),
        Library("HiddenApiRefinePlugin", "Kr328 and RikkaW", Licence.MIT, "MIT-refine.txt", listOf("dev.rikka.tools.refine:*")),
        Library(
            "Checker Framework qualifiers", "The Checker Framework developers", Licence.MIT, "MIT-checker-qual.txt",
            listOf("org.checkerframework:checker-qual"),
        ),
        Library(
            "Protocol Buffers", "Google Inc. (protobuf-javalite, and inside AndroidX DataStore)", Licence.BSD_3, "BSD-3-Clause-protobuf.txt",
            listOf("androidx.datastore:datastore-preferences-external-protobuf", "com.google.protobuf:*"),
        ),
        Library(
            "libyuv", "The LibYuv Project Authors, inside AndroidX CameraX", Licence.BSD_3, "BSD-3-Clause-libyuv.txt",
            listOf("androidx.camera:camera-core"),
        ),
    )

    /** The app's own licence, shown from About. */
    const val GPL_TEXT = "GPL-3.0.txt"
}
