plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.ember.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.ember.tv"
        // TV boxes in the wild run old Android; Compose supports 21+.
        minSdk = 21
        targetSdk = 36
        versionCode = 42
        versionName = "0.1.41"

        // Where the app's API lives. Override per build with
        // ./gradlew assembleDebug -PemberApi=http://10.0.2.2:8080
        val api = (project.findProperty("emberApi") as String?) ?: "https://watchonvseebox.com"
        buildConfigField("String", "API_BASE", "\"$api\"")
        // Heat VOD's splash, without the autopilot to watch it: how long we
        // wait before opening the title (ms), so its home screen doesn't land
        // on top (2 s, with "nudges" to undo that, made the movie jump).
        // Override only for testing.
        val splashWait = (project.findProperty("emberSplashWaitMs") as String?) ?: "4500"
        buildConfigField("long", "HEAT_SPLASH_WAIT_MS", "${splashWait}L")
        // Plain HTTP only for a build pointed at an http:// server (the local
        // dev one); every other build is HTTPS-only.
        manifestPlaceholders["cleartext"] = api.startsWith("http://").toString()
        // Added to this TV's name ("Ember TV (model, Play)"): a second copy
        // on the same box needs its own, or signing it in replaces the
        // first one's key.
        buildConfigField("String", "DEVICE_SUFFIX", "\"\"")
        resValue("string", "app_name", "Ember")
    }

    // The release key lives outside the repo: ~/.gradle/gradle.properties
    // has emberKeystore (path), emberKeystorePassword, emberKeyAlias and
    // emberKeyPassword (tv/README.md, "Releasing"). Without them, release
    // builds are signed with the debug key, as before: fine for testing, but
    // only builds signed with the release key can update the published app.
    val releaseKey = project.findProperty("emberKeystore") as String?
    signingConfigs {
        if (releaseKey != null) create("release") {
            storeFile = file(releaseKey)
            storePassword = project.findProperty("emberKeystorePassword") as String?
            keyAlias = project.findProperty("emberKeyAlias") as String?
            keyPassword = project.findProperty("emberKeyPassword") as String?
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // Two ways out: "sideload", from the website (/app/), which updates
    // itself and has the accessibility service (the VOD Ultra autopilot);
    // "play", for the Play Store, whose policies allow neither: no install
    // permission or update check, no accessibility service.
    val sideBySide = project.hasProperty("emberSideBySide")
    flavorDimensions += "store"
    productFlavors {
        create("sideload") {
            dimension = "store"
            isDefault = true
            buildConfigField("boolean", "SELF_UPDATE", "true")
            buildConfigField("boolean", "AUTOPILOT", "true")
            buildConfigField("String", "STORE", "\"sideload\"")
            // The name people see: the website build is the site's own app.
            buildConfigField("String", "APP_NAME", "\"Watch on vSeeBox\"")
            resValue("string", "app_name", "Watch on vSeeBox")
            buildConfigField("String", "TAGLINE", "\"Works with Heat VOD and VOD Ultra\"")
            // None under the name: "Watch on vSeeBox" says it.
            buildConfigField("String", "SIDEBAR_TAGLINE", "\"\"")
            // A test copy beside the real one (-PemberTestCopy): its own
            // package, name, TV name and autopilot, and no updates, so trying
            // a build on a box in use never touches the family's app or
            // signs it out.
            if (project.hasProperty("emberTestCopy")) {
                applicationIdSuffix = ".test"
                resValue("string", "app_name", "Watch on vSeeBox (test)")
                buildConfigField("String", "APP_NAME", "\"Watch on vSeeBox (test)\"")
                buildConfigField("boolean", "SELF_UPDATE", "false")
                buildConfigField("String", "DEVICE_SUFFIX", "\", test\"")
            }
        }
        create("play") {
            dimension = "store"
            // Play's automatic protection (its installer check) needs 24+.
            minSdk = 24
            buildConfigField("boolean", "SELF_UPDATE", "false")
            buildConfigField("boolean", "AUTOPILOT", "false")
            buildConfigField("String", "STORE", "\"play\"")
            // Play keeps "Ember": a store listing named after vSeeBox would
            // likely be rejected.
            buildConfigField("String", "APP_NAME", "\"Ember\"")
            // Under the logo: neutral in the store build (reviewers see it first).
            buildConfigField("String", "TAGLINE", "\"Your movie & TV guide\"")
            buildConfigField("String", "SIDEBAR_TAGLINE", "\"Your movie & TV guide\"")
            // For comparing the two on one box (testing only):
            // ./gradlew assemblePlayRelease -PemberSideBySide installs as
            // its own app, "Ember (Play)", beside the website one.
            if (sideBySide) {
                applicationIdSuffix = ".play"
                resValue("string", "app_name", "Ember (Play)")
                buildConfigField("String", "DEVICE_SUFFIX", "\", Play\"")
            }
        }
    }
    // The side-by-side test build: an amber icon and banner instead of cyan,
    // so it's easy to tell from the real Ember on the home screen.
    if (sideBySide) {
        sourceSets.getByName("play") {
            res.srcDir("src/sideBySide/res")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.tv.material)
    implementation(libs.compose.icons)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.zxing.core)
}
