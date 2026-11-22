// Ember Installer: what the Downloader code (and /app/ember.apk) installs.
// It downloads Ember and installs it through Android's session installer,
// the way app stores do. An app installed by opening a downloaded APK
// (Downloader's way) gets Android 13+'s "restricted settings", and on Android
// TV nothing can lift them: Ember's autopilot (an accessibility service)
// could never be switched on. Installed this way, it can. Plain Java and
// Android's own views: a few dozen KB.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "app.ember.installer"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.ember.installer"
        minSdk = 21
        targetSdk = 36
        versionCode = 2
        versionName = "1.1"
        val api = (project.findProperty("emberApi") as String?) ?: "https://watchonvseebox.com"
        buildConfigField("String", "API_BASE", "\"$api\"")
    }

    // The same release key as Ember (app/build.gradle.kts).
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
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
