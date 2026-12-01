plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "ai.sima.companion"
    compileSdk = 35
    defaultConfig {
        applicationId = "ai.sima.codriver"
        minSdk = 28
        targetSdk = 35
        // CI passes -PneatrideVersionName/-PneatrideVersionCode (tools/ci/compute-version.sh).
        versionCode = providers.gradleProperty("neatrideVersionCode").orNull?.toInt() ?: 2
        versionName = providers.gradleProperty("neatrideVersionName").orNull ?: "0.2.0-prototype"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isReturnDefaultValues = true }
    val signingValues =
        listOf(
                "NEATRIDE_KEYSTORE",
                "NEATRIDE_STORE_PASSWORD",
                "NEATRIDE_KEY_ALIAS",
                "NEATRIDE_KEY_PASSWORD",
            )
            .associateWith { System.getenv(it) }
    require(
        signingValues.values.all { it.isNullOrBlank() } ||
            signingValues.values.all { !it.isNullOrBlank() }
    ) {
        "Release signing requires all four NEATRIDE_KEYSTORE/STORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD environment variables."
    }
    if (signingValues.values.all { !it.isNullOrBlank() }) {
        signingConfigs.create("customerRelease") {
            storeFile = file(signingValues.getValue("NEATRIDE_KEYSTORE")!!)
            storePassword = signingValues.getValue("NEATRIDE_STORE_PASSWORD")
            keyAlias = signingValues.getValue("NEATRIDE_KEY_ALIAS")
            keyPassword = signingValues.getValue("NEATRIDE_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("customerRelease")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.maplibre.gl:android-sdk:11.8.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.04.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
