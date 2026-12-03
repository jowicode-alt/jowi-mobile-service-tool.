plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.jowi.mobileservicetool"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.jowi.mobileservicetool"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-alpha"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    dependencies {
        implementation("com.flyfishxu:kadb:2.1.5")
    }
}
