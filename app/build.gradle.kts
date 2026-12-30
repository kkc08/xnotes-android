import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Release signing is read from a gitignored keystore.properties when present.
// When building GitHub Releases without a private keystore configured yet, CI passes
// `-PusePublicSigning=true` to sign `com.nitepad` with the consistent public keystore
// under `app/signing/dev-public.p12` so updates install in place. Plain
// `./gradlew :app:assembleRelease` (used by F-Droid) stays unsigned and reproducible.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val hasReleaseSigning = keystorePropertiesFile.exists()
val keystoreProperties = Properties().apply {
    if (hasReleaseSigning) keystorePropertiesFile.inputStream().use { load(it) }
}

val publicKeystoreFile = file("signing/dev-public.p12")
val usePublicSigning = providers.gradleProperty("usePublicSigning").orNull.equals("true", ignoreCase = true)
val hasPublicSigning = publicKeystoreFile.exists()

// Pass `-PsplitApks=true` to emit per-ABI + universal APKs sharing the same versionCode
// (so users can switch between arm64-v8a and universal without downgrade errors).
val splitApks = providers.gradleProperty("splitApks").orNull.equals("true", ignoreCase = true)

// Pass `-PincludeArtProfile=true` to include AGP's merged ART baseline profile
// (assets/dexopt/baseline.prof) so Compose/AndroidX pre-compile ahead of time for smoother
// startup and scrolling. Default false keeps F-Droid from-source builds reproducible.
val includeArtProfile = providers.gradleProperty("includeArtProfile").orNull.equals("true", ignoreCase = true)

val supportedAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")

// Offset added only to `notepadZui` (`com.zui.notes`) so its versionCode stays above stock Lenovo
// Notepad (e.g. 66050139+) and avoids INSTALL_FAILED_VERSION_DOWNGRADE ("package appears to be
// invalid") when updating over it (on rooted devices with signature checks disabled). Stays below
// Google Play's 2,100,000,000 cap and Android's signed 32-bit Int.MAX_VALUE.
val zuiVersionCodeOffset = 2_000_000_000

android {
    namespace = "com.xnotes"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.nitepad"
        minSdk = 26
        targetSdk = 36
        versionCode = 89
        versionName = "2.0.0"
        if (!splitApks) {
            ndk {
                abiFilters += supportedAbis
            }
        }
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_static"
                abiFilters += supportedAbis
            }
        }
    }

    if (splitApks) {
        splits {
            abi {
                isEnable = true
                reset()
                include(*supportedAbis.toTypedArray())
                isUniversalApk = true
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        jniLibs {
            // The tree-sitter parser tables gzip ~6x: compressed packaging keeps the
            // APK significantly smaller, at the cost of extract-on-install.
            useLegacyPackaging = true
            // Keep universal split APK aligned with supportedAbis (no stray x86 .so from AARs).
            if (splitApks) excludes += "lib/x86/**"
        }
    }

    // F-Droid rejects the AGP dependency-metadata block in the APK signing block.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        if (hasPublicSigning) {
            create("public") {
                storeFile = publicKeystoreFile
                storeType = "PKCS12"
                storePassword = "android"
                keyAlias = "nitepad-dev"
                keyPassword = "android"
                // minSdk is 26 (Android 8.0), where v2+v3 is always supported (and required for
                // targetSdk >= 30); AGP omits legacy v1 JAR signing for minSdk >= 24.
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = false
            }
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = false
            }
        }
    }

    buildTypes {
        debug {
            versionNameSuffix = "-debug"
            if (hasPublicSigning) signingConfig = signingConfigs.getByName("public")
        }
        release {
            when {
                hasReleaseSigning -> signingConfig = signingConfigs.getByName("release")
                usePublicSigning && hasPublicSigning -> signingConfig = signingConfigs.getByName("public")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    flavorDimensions += listOf("brand", "edition")
    productFlavors {
        create("nitepad") {
            dimension = "brand"
            isDefault = true
        }
        create("notepad") {
            dimension = "brand"
            applicationIdSuffix = ".notepad"
        }
        create("notepadZui") {
            dimension = "brand"
            applicationId = "com.zui.notes"
            versionCode = requireNotNull(defaultConfig.versionCode) + zuiVersionCodeOffset
        }
        create("spotify") {
            dimension = "edition"
            isDefault = true
            buildConfigField("boolean", "ENABLE_SPOTIFY", "true")
        }
        create("nospotify") {
            dimension = "edition"
            buildConfigField("boolean", "ENABLE_SPOTIFY", "false")
        }
    }

    sourceSets {
        getByName("notepadZui") {
            res.srcDirs("src/notepad/res")
        }
    }

    // Lists every values-* translation in the manifest so Android 13+ offers a per-app language.
    androidResources {
        generateLocaleConfig = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
        xmlReport = true
        htmlReport = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// F-Droid runs verified builds where the auto-merged ART baseline profile can vary across build
// hosts. Omit it by default, and enable it via `-PincludeArtProfile=true` on GitHub Releases for
// smoother first-run Compose startup and scrolling.
tasks.configureEach {
    if (!includeArtProfile && name.contains("ArtProfile")) enabled = false
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.profileinstaller)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.pdfbox.android)
    implementation(libs.androidsvg)
    implementation(libs.latex.base)
    implementation(libs.latex.parser)
    implementation(libs.latex.renderer)
    implementation(libs.bundles.commonmark)
    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.json)
}
