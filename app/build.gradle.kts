plugins {
    alias(libs.plugins.agp.app)
}

val verName = providers.gradleProperty("downroute.versionName").get()
val verCode = providers.gradleProperty("downroute.versionCode").get().toInt()

// Release signing comes from the environment (CI secrets). Without it the debug key is used,
// so a local build still installs, but cannot update a build signed with the real key.
val ksPath: String? = System.getenv("DOWNROUTE_KEYSTORE")

// libxposed API level this build is made for ("102.0.0" -> "102"). It names the build: the APK is
// DownRoute-<version>-api102.apk, and the number follows the library version automatically.
val xposedApi = libs.versions.xposed.api.get().substringBefore(".")

android {
    namespace = "io.github.najip.downroute"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.najip.downroute"
        minSdk = 26
        targetSdk = 36
        versionCode = verCode
        versionName = verName
    }

    // One module, two builds. Inside the project they are the "modern" flavor (libxposed API,
    // current LSPosed) and the "legacy" flavor (classic XposedBridge API, older LSPosed).
    // Users see them as "api<number>" and "legacy".
    flavorDimensions += "api"
    productFlavors {
        create("modern") {
            dimension = "api"
            versionNameSuffix = "-api$xposedApi"
            buildConfigField("int", "XPOSED_API", xposedApi)
        }
        create("legacy") {
            dimension = "api"
            versionNameSuffix = "-legacy"
        }
    }

    signingConfigs {
        if (ksPath != null) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("DOWNROUTE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("DOWNROUTE_KEY_ALIAS")
                keyPassword = System.getenv("DOWNROUTE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs["debug"]
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            // Keep only the libxposed module descriptors; nothing else in the jars is needed.
            merges += "META-INF/xposed/*"
            excludes += "**"
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    "modernCompileOnly"(libs.libxposed.api)
    "modernImplementation"(libs.libxposed.service)
    "legacyCompileOnly"(libs.xposed.legacy)

    implementation(libs.material)
    implementation(libs.appcompat)
    implementation(libs.hiddenapibypass)

    testImplementation(libs.junit)
}
