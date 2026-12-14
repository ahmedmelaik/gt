plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.gtin.search"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.gtin.search"
        minSdk = 26
        targetSdk = 35
        // رقم البناء من GitHub Actions عشان التطبيق يعرف لو فيه نسخة أحدث
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.2." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // للتجربة: التوقيع بمفتاح الـ debug عشان الـ APK يتسطب على طول
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // ماسح الباركود من Google (DataMatrix / QR / EAN) من غير صلاحية كاميرا
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
}
