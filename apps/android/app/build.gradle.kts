import javax.inject.Inject

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  // The third-party libraries and their licences, read from their POMs at build time and checked against the list
  // below: a licence that is not on it fails the build. The report goes into the APK for the credits in Acerca de.
  alias(libs.plugins.licensee)
}

// The version comes from git, so every build of a newer commit installs over the last one and the phone can tell it is
// newer: versionCode is the commit count, versionName the commit's date and short hash. -PmedraVersionCode and
// -PmedraVersionName override them (for a test build that must look newer).
fun git(vararg args: String): Provider<String> =
    providers.exec { commandLine("git", *args); isIgnoreExitValue = true }.standardOutput.asText.map { it.trim() }
val medraVersionCode = providers.gradleProperty("medraVersionCode").orElse(git("rev-list", "--count", "HEAD")).map { it.toIntOrNull() ?: 1 }.get()
val medraVersionName = providers.gradleProperty("medraVersionName")
    .orElse(git("log", "-1", "--format=%cd-%h", "--date=format:%Y.%m.%d")).map { it.ifBlank { "dev" } }.get()

android {
    namespace = "dev.medra.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.medra.app"
        minSdk = 24
        targetSdk = 36
        versionCode = medraVersionCode
        versionName = medraVersionName
        buildConfigField("String", "MEDRA_BACKEND", "\"\"")
        // Phones (arm64) and the emulator (x86_64) only: each other ABI adds about 7 MB of ML Kit's translator.
        // -PmedraAbis=armeabi-v7a,arm64-v8a,x86,x86_64 builds for every one.
        ndk {
            abiFilters += providers.gradleProperty("medraAbis").getOrElse("arm64-v8a,x86_64").split(",")
        }
    }

    buildTypes {
        // Parallel work on one emulator: -PmedraSuffix=.a installs next to the other copies instead of over them.
        debug {
            providers.gradleProperty("medraSuffix").orNull?.let { applicationIdSuffix = it }
            // A debug build may start from a server address before any pairing: -PmedraBackend=http://10.0.2.2:8010.
            // Without it the emulator uses the development backend on the computer and a real phone has none.
            buildConfigField("String", "MEDRA_BACKEND", "\"${providers.gradleProperty("medraBackend").getOrElse("")}\"")
            // Every debug build is signed with the same key, so an update installs over the last one: the computer's
            // ~/.android/debug.keystore unless -PmedraDebugKeystore names another (with the usual debug passwords).
            providers.gradleProperty("medraDebugKeystore").orNull?.let { signingConfigs.getByName("debug").storeFile = file(it) }
        }
        // What goes to the phone (docs/DECISIONS.md, "Open"): not debuggable, so ART compiles it
        // and uses the libraries' baseline profiles, which a debug build ignores. It is signed with the same key as the
        // debug builds, so it installs over one, and takes -PmedraBackend like them.
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "MEDRA_BACKEND", "\"${providers.gradleProperty("medraBackend").getOrElse("")}\"")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      // The screen service Shizuku runs for Medra (phone/screen/IScreenHost.aidl).
      aidl = true
      buildConfig = true
      shaders = false
    }

    testOptions {
      // Robolectric reads the app's resources and manifest, so a UI test sees the real strings in every language.
      unitTests.isIncludeAndroidResources = true
    }

    // -PmedraAvatarGallery adds a screen with every agent avatar at the sizes of assets/identity/agents-logo.html, to
    // compare them on a device. It is never in a build without the flag.
    if (providers.gradleProperty("medraAvatarGallery").isPresent) {
      sourceSets.getByName("debug") {
        kotlin.directories.add("src/gallery/java")
        manifest.srcFile("src/gallery/AndroidManifest.xml")
      }
    }

    packaging {
      resources {
        excludes += "/META-INF/{AL2.0,LGPL2.1}"
      }
      // Native libraries go compressed: ML Kit's translator brings about 16 MB per ABI that compresses to about 7, and the
      // APK is downloaded whole on every update (docs/DECISIONS.md, "Translating with ML Kit, packs on demand").
      jniLibs {
        useLegacyPackaging = true
      }
    }
}

kotlin {
    jvmToolchain(17)
}

// The licences a dependency may have (docs/DECISIONS.md, "Credits and privacy in Acerca de"). A new dependency with
// another licence fails the build until it is looked at and added here.
licensee {
    allow("Apache-2.0")
    allow("BSD-3-Clause")
    // Shizuku's API (phone/screen/) is MIT, named by the URL of its licence file.
    allowUrl("https://github.com/RikkaApps/Shizuku-API/blob/master/LICENSE")
    // Google's Play services libraries name their terms by URL instead of an SPDX id.
    allowUrl("https://developer.android.com/studio/terms.html")
    allowUrl("https://developers.google.com/ml-kit/terms")
    // The OpenUI Lang reader is Medra's own module, built with the app (packages/openui-kotlin).
    ignoreDependencies("dev.openui")
    bundleAndroidAsset.set(true)
}

// The scenarios, photos and maps are the shared ones: one copy lives in packages/contract and apps/web,
// and the build copies them into the app's assets, so Android plays exactly what the web demo plays.
abstract class SyncContractAssets : DefaultTask() {
    @get:Inject abstract val fs: FileSystemOperations
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val scenarios: DirectoryProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val photos: DirectoryProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val maps: DirectoryProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val library: DirectoryProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val samples: DirectoryProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sandbox: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun sync() {
        fs.sync {
            into(outputDir)
            from(scenarios) { include("*.json"); into("scenarios") }
            // The photos keep their credits beside them, shown in Acerca de.
            from(photos) { include("*.jpg", "CREDITS.md"); into("photos") }
            from(maps) { include("*.jpg"); into("maps") }
            from(library) { include("library.json"); into("openui") }
            from(samples) { include("*.openui"); into("openui/samples") }
            // The shell, stylesheet and bridge a free-form part runs in (docs/SANDBOX.md).
            from(sandbox) { include("*.html", "*.css", "*.js"); into("sandbox") }
        }
    }
}

val syncContractAssets = tasks.register<SyncContractAssets>("syncContractAssets") {
    scenarios.set(rootProject.file("../../packages/contract/scenarios"))
    photos.set(rootProject.file("../web/public/photos"))
    maps.set(rootProject.file("../web/public/maps"))
    library.set(rootProject.file("../../packages/library/generated"))
    samples.set(rootProject.file("../../packages/library/samples"))
    sandbox.set(rootProject.file("../../packages/contract/sandbox"))
    outputDir.set(layout.buildDirectory.dir("generated/contract-assets"))
}
androidComponents {
    onVariants { variant -> variant.sources.assets?.addGeneratedSourceDirectory(syncContractAssets, SyncContractAssets::outputDir) }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  // Compose UI tests on the JVM: Robolectric gives them an Android to run in, with the app's resources
  testImplementation(composeBom)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.test.core)
  testImplementation(libs.androidx.test.ext.junit)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)


  // Reads the screens a model writes in OpenUI Lang
  implementation("dev.openui:openui-kotlin")

  // Pictures from the web (an `image` link on a piece): Coil 3 draws them in Compose, over OkHttp, with a disk cache
  implementation(libs.coil.compose)
  implementation(libs.coil.network.okhttp)

  // The shared contract is JSON
  implementation(libs.kotlinx.serialization.json)

  // Home screen widgets, drawn by Glance, and the periodic refresh that keeps their snapshot fresh
  implementation(libs.androidx.glance.appwidget)
  implementation(libs.androidx.work.runtime.ktx)

  // Scanning the pairing QR: Google's code scanner draws its own camera screen, so Medra needs no camera permission
  implementation(libs.play.services.code.scanner)

  // Location visits for learning routines: Google's fused provider at balanced power when Play services is there; the
  // platform's own provider otherwise (learning/Readers.kt)
  implementation(libs.play.services.location)

  // Reading the text in a photo (medra.ocr, phone_ocr): ML Kit's Latin recognizer through Play services, so its model is
  // not in the APK; Play services gets it the first time a reading is asked for (phone/PhoneOcr.kt)
  implementation(libs.play.services.mlkit.text.recognition)

  // Translating on the phone (medra.translate, phone_translate): ML Kit's translator has no Play services variant, but its
  // language packs are not in the APK; each is downloaded the first time it is needed (phone/PhoneTranslate.kt). Finding a
  // text's language goes through Play services, so that model is not in the APK either.
  implementation(libs.mlkit.translate)
  implementation(libs.play.services.mlkit.language.id)

  // Optional instant notifications through the person's own UnifiedPush distributor (ntfy). No Google service involved.
  implementation(libs.unifiedpush.connector)

  // Shizuku: the phone reads and acts on its own screen with ADB's rights, for an agent the person allowed (phone/screen/,
  // docs/plans/phone-control.md). The provider hands Medra Shizuku's binder.
  implementation(libs.shizuku.api)
  implementation(libs.shizuku.provider)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}
