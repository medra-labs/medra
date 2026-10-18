import javax.inject.Inject

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.medra.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.medra.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        // Parallel work on one emulator: -PmedraSuffix=.a installs next to the other copies instead of over them.
        debug {
            providers.gradleProperty("medraSuffix").orNull?.let { applicationIdSuffix = it }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      aidl = false
      buildConfig = false
      shaders = false
    }

    packaging {
      resources {
        excludes += "/META-INF/{AL2.0,LGPL2.1}"
      }
    }
}

kotlin {
    jvmToolchain(17)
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
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun sync() {
        fs.sync {
            into(outputDir)
            from(scenarios) { include("*.json"); into("scenarios") }
            from(photos) { include("*.jpg"); into("photos") }
            from(maps) { include("*.jpg"); into("maps") }
            from(library) { include("library.json"); into("openui") }
            from(samples) { include("*.openui"); into("openui/samples") }
        }
    }
}

val syncContractAssets = tasks.register<SyncContractAssets>("syncContractAssets") {
    scenarios.set(rootProject.file("../../packages/contract/scenarios"))
    photos.set(rootProject.file("../web/public/photos"))
    maps.set(rootProject.file("../web/public/maps"))
    library.set(rootProject.file("../../packages/library/generated"))
    samples.set(rootProject.file("../../packages/library/samples"))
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

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Icons: the same Lucide set as the web demo
  implementation(libs.lucide.icons)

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

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}
