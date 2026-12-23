import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    id("io.github.takahirom.roborazzi")
}

android {
    namespace = "dev.devin.tvscreensaver"
    compileSdk = 36

    defaultConfig {
        // Never change once installed on the TV.
        applicationId = "dev.devin.tvscreensaver"
        // The TV runs Android 10.
        minSdk = 29
        targetSdk = 35
        // Where the weather is for, from local.properties (gitignored): "weather.lat" and "weather.lon", rounded
        // to a tenth of a degree before use. Missing, the screensaver shows no weather.
        val local = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.reader()?.use { load(it) } }
        buildConfigField("String", "WEATHER_LAT", "\"${local.getProperty("weather.lat", "")}\"")
        buildConfigField("String", "WEATHER_LON", "\"${local.getProperty("weather.lon", "")}\"")
        buildConfigField("boolean", "FAHRENHEIT", "${local.getProperty("weather.unit", "fahrenheit") != "celsius"}")
        // Minutes since 2026-01-01 and the commit, set by .dev/droid, so every build installs as an update.
        versionCode = System.getenv("SAVER_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("SAVER_BUILD")?.substringBefore(' ') ?: "dev"
    }

    buildFeatures { buildConfig = true }

    // .dev/droid points ANDROID_USER_HOME at the repo's .android/ (gitignored), so its one debug key signs every build.
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Robolectric draws the screensaver on the JVM for screenshot tests (`.dev/droid shots`).
    testOptions.unitTests.isIncludeAndroidResources = true
}

kotlin.compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }

dependencies {
    // Picks an accent colour out of each image.
    implementation("androidx.palette:palette:1.0.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.44.0")
}
