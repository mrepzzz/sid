plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.sidcon.sofie"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.sidcon.sofie"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }
    // The same key as SID, so SID knows this is the real Sofie and protects it.
    val keystore = System.getenv("SID_KEYSTORE")?.let(::file)?.takeIf { it.exists() }
    signingConfigs {
        if (keystore != null) {
            create("sid") {
                storeFile = keystore
                storeType = "pkcs12"
                storePassword = System.getenv("SID_KEY_PASSWORD")
                keyAlias = "sid"
                keyPassword = System.getenv("SID_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("sid") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    lint {
        abortOnError = true
        // Sofie has to stay connected, and it is not on Google Play.
        disable += "BatteryLife"
        disable += "QueryAllPackagesPermission"
    }
}

dependencies {
    implementation(project(":common"))
    implementation("androidx.activity:activity-compose:1.10.1")
    // For permission requests; the QR scanner would bring an older one.
    implementation("androidx.fragment:fragment:1.8.6")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
