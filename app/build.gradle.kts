import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("google-services-mock")
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.gms.google.services)
    alias(libs.plugins.google.firebase.crashlytics)
    alias(libs.plugins.google.firebase.perf)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.jacoco)
    alias(libs.plugins.sonarqube)
}

android {
    namespace = "net.dotevolve.benchmark"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    val properties = Properties()
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        properties.load(localPropertiesFile.inputStream())
    }

    val ciVersionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull()
        ?: System.getenv("VERSION_CODE")?.toIntOrNull()
    val resolvedVersionCode = ciVersionCode ?: 28
    val resolvedVersionName = (project.findProperty("versionName") as String?)
        ?.takeIf { it.isNotBlank() }
        ?: System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() }
        ?: resolvedVersionCode.toString()

    defaultConfig {
        applicationId = "net.dotevolve.benchmark"
        minSdk = 24
        targetSdk = 37
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        
        // Generate native debug symbols for Play Console
        ndk {
            debugSymbolLevel = "FULL"
        }
    }

    val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
        ?: properties.getProperty("signing.keystorePath")
    val keystorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
        ?: properties.getProperty("signing.keystorePassword")
    val keyAlias = System.getenv("ANDROID_KEY_ALIAS")
        ?: properties.getProperty("signing.keyAlias")
    val keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
        ?: properties.getProperty("signing.keyPassword")
    val keystoreFile = keystorePath?.takeIf { it.isNotBlank() }?.let { rootProject.file(it) }
    val hasReleaseSigning = (keystoreFile?.exists() == true) &&
        !keystorePassword.isNullOrBlank() &&
        !keyAlias.isNullOrBlank() &&
        !keyPassword.isNullOrBlank()

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = keystoreFile
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
    }

    val defaultReleaseApiBaseUrl = "https://benchmark.dotevolve.net"
    val defaultDebugApiBaseUrl = "https://benchmark-dev.dotevolve.net"

    val apiBaseUrlRelease = System.getenv("BENCHMARK_API_BASE_URL")
        ?: properties.getProperty("benchmark.apiBaseUrl")
        ?: defaultReleaseApiBaseUrl

    val apiBaseUrlDebug = System.getenv("BENCHMARK_API_BASE_URL")
        ?: properties.getProperty("benchmark.apiBaseUrl")
        ?: defaultDebugApiBaseUrl

    buildTypes {
        release {
            versionNameSuffix = "-RELEASE"

            // Enables code-related app optimization.
            isMinifyEnabled = true

            // Enables resource shrinking.
            isShrinkResources = true

            buildConfigField("String", "BENCHMARK_API_BASE_URL", "\"$apiBaseUrlRelease\"")

            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"

            isMinifyEnabled = false

            enableUnitTestCoverage = true
            enableAndroidTestCoverage = true

            buildConfigField("String", "BENCHMARK_API_BASE_URL", "\"$apiBaseUrlDebug\"")

            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")

            val admobAppId = System.getenv("ADMOB_APP_ID")
                ?: properties.getProperty("admob.appId")
                ?: "ca-app-pub-3940256099942544~3347511713"

            val admobBannerAdUnitId = System.getenv("ADMOB_BANNER_AD_UNIT_ID")
                ?: properties.getProperty("admob.bannerAdUnitId")
                ?: "ca-app-pub-3940256099942544/9214589741"

            val admobInterstitialAdUnitId = System.getenv("ADMOB_INTERSTITIAL_AD_UNIT_ID")
                ?: properties.getProperty("admob.interstitialAdUnitId")
                ?: "ca-app-pub-3940256099942544/1033173712"

            resValue("string", "app_name", "Benchmark.DEBUG")
            resValue("string", "admob_app_id", admobAppId)
            resValue("string", "admob_banner_ad_unit_id", admobBannerAdUnitId)
            resValue("string", "admob_interstitial_ad_unit_id", admobInterstitialAdUnitId)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        buildConfig = true
        compose = true
        resValues = true
    }
}

// Ensure Gradle runs Lint with JDK 21 even if the Gradle daemon is on JDK 17 (e.g. CodeQL autobuild)
android.lint.toolchain.languageVersion.set(JavaLanguageVersion.of(21))

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-Xlint:deprecation")
}

dependencies {

    implementation(libs.admob.ads)
    implementation(libs.admob.banners)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.crashlytics)
    implementation(libs.firebase.crashlytics.ndk)
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.appcheck)
    implementation(libs.firebase.appcheck.playintegrity)
    implementation(libs.firebase.perf)
    implementation(libs.play.services.ads)
    implementation(libs.user.messaging.platform)
    implementation(libs.play.app.update)
    implementation(libs.profileinstaller)
    implementation(libs.activity.ktx)

    implementation(libs.leanback)
    implementation(libs.firebase.messaging)
    implementation(libs.core.ktx)
    implementation(libs.work.runtime)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.viewmodel.ktx)

    // Jetpack Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.material.icons.extended)
    implementation(libs.material)
    implementation(libs.activity.compose)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.compose.ui.tooling.preview)

    testImplementation(libs.junit)
    testImplementation(libs.json)

    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}

tasks.withType<Test>().configureEach {
    configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}

tasks.register<JacocoReport>("jacocoTestReportDebug") {
    description = "Generates Jacoco code coverage reports for the debug build."
    group = "verification"

    dependsOn("testDebugUnitTest", "createDebugCoverageReport")

    sourceDirectories.setFrom(files("$projectDir/src/main/java"))
    classDirectories.setFrom(
        fileTree("$layout.buildDir/tmp/kotlin-classes/debug") {
            exclude(
                "**/R.class",
                "**/R$*.class",
                "**/BuildConfig.*",
                "**/Manifest*.*",
                $$"**/*$ViewBinder*.*", // For ViewBinding
                $$"**/*$ViewBinding*.*", // For ViewBinding
                "**/*Module*.*", // Exclude Hilt/Dagger modules if any
                "**/*Factory*.*", // Exclude Hilt/Dagger factories if any
                "**/*_MembersInjector*.*" // Exclude Hilt/Dagger injectors if any
            )
        }
    )
    executionData.setFrom(
        files(
            layout.buildDirectory.file("outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec").get().asFile,
            layout.buildDirectory.file("outputs/code_coverage/debugAndroidTest/connected/*coverage.ec").get().asFile
        )
    )

    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(false)
    }
}

tasks.register<Exec>("publishToAptoide") {
    dependsOn("assembleRelease")
    group = "publishing"
    description = "Uploads the release APK to Aptoide."

    val properties = Properties()
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        properties.load(localPropertiesFile.inputStream())
    }

    val apiKey = properties.getProperty("aptoide.apiKey")
    if (apiKey.isNullOrEmpty()) {
        throw GradleException("Aptoide API key not found. Please add 'aptoide.apiKey=YOUR_KEY' to your local.properties file.")
    }

    val apkPath = "${project.layout.buildDirectory.get()}/outputs/apk/release/app-release.apk"
    val apkFile = project.file(apkPath)
    if (!apkFile.exists()) {
        throw GradleException("Release APK not found at $apkPath. Please run the assembleRelease task first.")
    }
    println("Uploading $apkPath to Aptoide...")

    commandLine(
        "curl",
        "-X", "POST",
        "https://uploader.catappult.io/api",
        "-H", "Api-Key: $apiKey",
        "-F", "apk=@$apkPath"
    )

    doLast {
        println("Upload command finished.")
    }
}

afterEvaluate {
    val zipReleaseNativeDebugSymbols = tasks.register<Zip>("zipReleaseNativeDebugSymbols") {
        description = ""
        val symbolDir = layout.buildDirectory.dir("intermediates/native_debug_metadata/release/extractReleaseNativeDebugMetadata/out")
        from(symbolDir)
        destinationDirectory.set(layout.buildDirectory.dir("outputs/native-debug-symbols/release"))
        archiveFileName.set("native-debug-symbols.zip")
        dependsOn(tasks.named("extractReleaseNativeDebugMetadata"))
    }

    tasks.findByName("bundleRelease")?.finalizedBy(zipReleaseNativeDebugSymbols)
    tasks.findByName("assembleRelease")?.finalizedBy(zipReleaseNativeDebugSymbols)
}
