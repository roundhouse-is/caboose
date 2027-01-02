import java.time.Duration
import java.util.Properties
import javax.inject.Inject
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.process.ExecOperations

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

/** Where "Report this answer" offers to write a mail to. Whoever makes a build can set another address, or an empty one: then the app only offers a share. */
val reportTo = (findProperty("caboose.reportTo") as String? ?: System.getenv("CABOOSE_REPORT_TO") ?: "hello@caboose.roundhouse.is").trim()
require(reportTo.isEmpty() || Regex("[A-Za-z0-9._+-]+@[A-Za-z0-9.-]+").matches(reportTo)) { "caboose.reportTo is not a mail address" }

/** The OAuth client of the app at Google, for backups to Google Drive. Google does not allow one in public sources. Without it the app does not offer what needs it. */
val googleClient = (findProperty("caboose.googleClient") as String? ?: System.getenv("CABOOSE_GOOGLE_CLIENT")).orEmpty().trim()
require(googleClient.isEmpty() || Regex("[A-Za-z0-9-]+\\.apps\\.googleusercontent\\.com").matches(googleClient)) { "caboose.googleClient is not a Google client id" }

/** The properties file of the release key: storeFile (next to it, or a full path), storePassword, keyAlias, keyPassword. Without it release builds are unsigned. */
val signing = (findProperty("caboose.signing") as String? ?: System.getenv("CABOOSE_SIGNING")).orEmpty().trim().ifEmpty { null }?.let { path ->
    val f = File(path)
    require(f.isFile) { "caboose.signing does not point to a file" }
    f to Properties().apply { f.inputStream().use(::load) }
}

/** Only the release pull request changes it. */
val version = "0.29.0" // x-release-please-version

android {
    namespace = "app.caboose"
    // Builds the line to a computer, for debug builds. This one lays its parts out for memory pages of 16 KB.
    ndkVersion = "28.2.13676358"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "is.roundhouse.caboose"
        minSdk = 29
        targetSdk = 36
        // 1.2.3 becomes 1002003: Android takes an update only when this number is higher.
        versionCode = version.split(".").fold(0) { sum, part -> sum * 1000 + part.toInt() }
        versionName = version
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "REPORT_TO", "\"$reportTo\"")
        buildConfigField("String", "GOOGLE_CLIENT", "\"$googleClient\"")
    }
    // play: store build, no screen automation. full: sideload build, carries the screen lane.
    flavorDimensions += "dist"
    productFlavors {
        create("play") { dimension = "dist" }
        create("full") { dimension = "dist" }
    }
    signing?.let { (file, p) ->
        signingConfigs.create("release") {
            storeFile = file.absoluteFile.parentFile.resolve(p.getProperty("storeFile"))
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            // Code and resources that nothing uses are left out. What is looked up by name is in shrink.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "shrink.pro")
        }
        // A debug build made like a release, to see that what is only looked up by name survives: ./gradlew :app:assembleFullDebug -Pshrunk
        // R8 takes out as much as in a release only when nobody can attach a debugger. The launch extras of a debug build still work.
        if (hasProperty("shrunk")) debug {
            isDebuggable = false; isMinifyEnabled = true; isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "shrink.pro")
            buildConfigField("boolean", "DEBUG", "true")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true; unitTests.isIncludeAndroidResources = true }
    // The stand-in server serves the unit tests and the tests on a phone.
    sourceSets {
        getByName("test").kotlin.directories += "src/sharedTest/java"
        getByName("androidTest").kotlin.directories += "src/sharedTest/java"
        // The invented mails of the unit tests, for the pages drawn on a phone.
        getByName("androidTest").resources.directories += "src/test/resources"
    }
    packaging {
        // Kept compressed in the APK: the speech runtime is 27 MB as it is and 10 MB packed.
        jniLibs.useLegacyPackaging = true
        // Phones with another chip are not offered it. The other libraries keep every ABI, or the app would not install there.
        jniLibs.excludes += listOf("armeabi-v7a", "x86", "x86_64").flatMap { listOf("lib/$it/libsherpa*.so", "lib/$it/libonnxruntime*.so") }
        // Nobody sells a phone with this chip any more. Without the reader a photo of a bill is read for its code only.
        jniLibs.excludes += listOf("tesseract", "leptonica", "jpeg", "pngx").map { "lib/x86/lib$it.so" }
        // JNA also brings libraries for three processors that Android no longer has.
        jniLibs.excludes += listOf("armeabi", "mips", "mips64").map { "lib/$it/**" }
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/INDEX.LIST")
    }
}

/** The file that the reader of printed words needs, as an asset. It is larger than a file in this repository may be. */
val tessdata = configurations.create("tessdata") { isTransitive = false }
abstract class CopyTessdata : DefaultTask() {
    @get:InputFiles abstract val from: ConfigurableFileCollection
    @get:OutputDirectory abstract val out: DirectoryProperty
    @TaskAction fun copy() = from.forEach { it.copyTo(out.get().file("tessdata/${it.name.replace(Regex("-[0-9.]+(?=\\.traineddata)"), "")}").asFile, overwrite = true) }
}
val copyTessdata = tasks.register<CopyTessdata>("copyTessdata") { from.from(tessdata) }
androidComponents { onVariants { it.sources.assets?.addGeneratedSourceDirectory(copyTessdata, CopyTessdata::out) } }

/** What changed in each version, from the root of the repository, where the iPhone app and the release take it from too. */
abstract class CopyNews : DefaultTask() {
    @get:InputFile abstract val from: RegularFileProperty
    @get:OutputDirectory abstract val out: DirectoryProperty
    @TaskAction fun copy() { from.get().asFile.let { it.copyTo(out.get().file(it.name).asFile, overwrite = true) } }
}
val copyNews = tasks.register<CopyNews>("copyNews") { from = rootDir.resolve("../WHATS-NEW.md") }
androidComponents { onVariants { it.sources.assets?.addGeneratedSourceDirectory(copyNews, CopyNews::out) } }

/**
 * The line to a computer, from `line/`, with the Rust version that `line/rust-toolchain.toml` names. Cargo knows what is built already.
 * Only what makes a debug APK runs this: a release, unit tests and lint need neither Rust nor the NDK.
 */
abstract class BuildLine @Inject constructor(private val run: ExecOperations) : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Input abstract val chips: ListProperty<String>
    @get:Input abstract val oldest: Property<Int>
    @get:Internal abstract val ndk: DirectoryProperty
    @get:Internal abstract val line: DirectoryProperty
    @get:Internal abstract val built: DirectoryProperty
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction fun build() {
        val home = System.getProperty("user.home")
        val cargoHome = System.getenv("CARGO_HOME") ?: "$home/.cargo"
        // A program that was not started from a shell may not look where rustup puts its programs.
        fun tool(name: String) = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, name) }.firstOrNull { it.canExecute() }?.path ?: "$cargoHome/bin/$name"
        val rust = mapOf("arm64-v8a" to "aarch64-linux-android", "armeabi-v7a" to "armv7-linux-androideabi", "x86" to "i686-linux-android", "x86_64" to "x86_64-linux-android")
        val bin = ndk.get().dir("toolchains/llvm/prebuilt").asFile.listFiles().orEmpty().single { it.isDirectory }.resolve("bin")
        run.exec { workingDir(line); commandLine(listOf(tool("rustup"), "target", "add") + chips.get().map(rust::getValue)) }
        out.get().asFile.deleteRecursively()
        for (chip in chips.get()) {
            val target = rust.getValue(chip)
            val name = target.replace('-', '_')
            val clang = "$bin/${target.replace("armv7-", "armv7a-")}${oldest.get()}-clang"
            run.exec {
                workingDir(line)
                environment("CARGO_TARGET_${name.uppercase()}_LINKER" to clang, "CC_$name" to clang, "AR_$name" to "$bin/llvm-ar", "CARGO_TARGET_DIR" to built.get().asFile.path)
                // Where a build ran is nobody's business, so no path of this machine gets into the library.
                environment("CARGO_ENCODED_RUSTFLAGS", listOf("-Clink-arg=-Wl,-z,max-page-size=16384", "--remap-path-prefix=$cargoHome=cargo", "--remap-path-prefix=${line.get().asFile.parent}=caboose").joinToString("\u001f"))
                commandLine(tool("cargo"), "build", "--locked", "--release", "--lib", "-p", "caboose-phone-line", "--target", target)
            }
            built.get().file("$target/release/libcaboose_phone_line.so").asFile.copyTo(out.get().file("$chip/libcaboose_phone_line.so").asFile, overwrite = true)
        }
    }
}
fun buildLine(name: String, on: List<String>) = tasks.register<BuildLine>(name) {
    line = rootDir.resolve("../line")
    sources.from(line.asFileTree.matching { include("Cargo.*", "rust-toolchain.toml", "layer/Cargo.toml", "layer/src/**", "layer/words/**", "phone/Cargo.toml", "phone/src/**") })
    chips = on
    oldest = android.defaultConfig.minSdk
    ndk = androidComponents.sdkComponents.ndkDirectory
    built = layout.buildDirectory.dir("line")
}
/** For every processor of a release. No release has it yet, so only `make line/android` runs this. */
buildLine("lineRelease", listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")).configure { out = layout.buildDirectory.dir("lineRelease") }
/** Phones and emulators that somebody develops with. */
val lineDebug = buildLine("lineDebug", listOf("arm64-v8a", "x86_64"))
androidComponents { onVariants(selector().withBuildType("debug")) { it.sources.jniLibs?.addGeneratedSourceDirectory(lineDebug, BuildLine::out) } }

/** Whose work the line is made of. */
val copyLicences = tasks.register<CopyNews>("copyLicences") { from = rootDir.resolve("../line/LICENCES.txt") }
androidComponents { onVariants(selector().withBuildType("debug")) { it.sources.assets?.addGeneratedSourceDirectory(copyLicences, CopyNews::out) } }

/**
 * With `-Pcaboose.oneCompile` the Kotlin compiles run one after the other. The machines of GitHub set it: two at once
 * need more memory than such a machine has. See docs/contribution/ci.md.
 */
abstract class OneCompile : BuildService<BuildServiceParameters.None>
if (providers.gradleProperty("caboose.oneCompile").isPresent) {
    val one = gradle.sharedServices.registerIfAbsent("oneCompile", OneCompile::class) { maxParallelUsages = 1 }
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach { usesService(one) }
}

/**
 * A test that waits for ever fails instead of holding the build. All tests of one flavor take 2 min 30 s in 8
 * processes, and on 23 Dec 2026 GitHub's slower runner was cut at 5 minutes. The job allows 45 minutes, so 15
 * minutes stops only a hang.
 */
tasks.withType<Test>().configureEach {
    timeout = Duration.ofMinutes(15)
    // RegexSetsTest reads the sources of the iPhone app too. Without this Gradle takes an old result after a change there.
    inputs.dir(rootDir.resolve("../ios/Caboose")).withPathSensitivity(PathSensitivity.RELATIVE)
    // Classes are shared out over several processes: half the processors, which is 2 on GitHub, and at most 8. Each has a heap of 512 MB.
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 8)
    // Only failed tests are printed. The next run writes over the report, so the log has to say why one was red.
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.core:core-splashscreen:1.2.0")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.browser:browser:1.10.0")
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.mozilla:rhino:1.9.2")
    // The runtime of the speech model on the phone, for arm64 only, see packaging above.
    implementation("com.k2fsa:sherpa-onnx-static-link-onnxruntime:2.0.4@aar")
    // Calls the line to a computer, which is written in Rust. A release is compiled against it and does not have it.
    debugImplementation("net.java.dev.jna:jna:5.19.1@aar")
    releaseCompileOnly("net.java.dev.jna:jna:5.19.1@aar")

    // Codes on bills: finding and drawing them.
    implementation("com.google.zxing:core:3.5.4")
    // Printed words on the photo of a bill. It has no network code and needs no Google services.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    tessdata("org.tesseract-ocr:deu:4.1.0@traineddata")
    // Document scanning UI hosted by Google Play services; falls back to TakePicture when off or unavailable.
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    // On-device form label translation (~30 MB per language model); never called when opted out or unavailable.
    implementation("com.google.mlkit:translate:17.0.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:5.5.1")
    // Android types on the JVM, for code that needs a Context but no screen.
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core-ktx:1.7.0")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("androidx.work:work-testing:2.12.0")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")

    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:5.5.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
