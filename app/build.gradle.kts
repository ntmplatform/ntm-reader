plugins {
    id("com.google.devtools.ksp") version "2.3.6"
    id("com.android.application") version "9.5.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21"
}

android {
    namespace = "bg.krasimira.reader"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "bg.krasimira.reader"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "1.2"
        ndk.abiFilters += setOf("arm64-v8a", "x86_64")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs {
        create("upload") {
            val path = providers.gradleProperty("NTM_READER_STORE_FILE").orNull
            if (path != null) {
                storeFile = file(path)
                storePassword = providers.gradleProperty("NTM_READER_STORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("NTM_READER_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("NTM_READER_KEY_PASSWORD").get()
            }
        }
    }
    buildTypes {
        release {
            if (providers.gradleProperty("NTM_READER_STORE_FILE").isPresent) signingConfig = signingConfigs.getByName("upload")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.media3:media3-exoplayer:1.10.0")
    implementation("androidx.media3:media3-session:1.10.0")
    implementation("androidx.work:work-runtime-ktx:2.11.1")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.24.3")
    implementation("org.jsoup:jsoup:1.22.1")
    implementation("com.github.albfernandez:juniversalchardet:2.5.0")
    ksp("androidx.room:room-compiler:2.8.4")
    // Android supplies XmlPullParser; the JVM tests need their own parser implementation.
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("com.artifex.mupdf:fitz:1.28.5")
    implementation(files("libs/sherpa-onnx-1.12.23-isolated.aar"))
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("com.github.junrar:junrar:7.5.10")
    implementation("com.google.crypto.tink:tink-android:1.16.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    androidTestImplementation("androidx.test.ext:junit-ktx:1.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.24.3")
}

android.sourceSets.named("test") {
    resources.directories.add("src/main/assets")
}
android.sourceSets.named("androidTest") {
    resources.directories.add("src/test/resources/golden")
}
