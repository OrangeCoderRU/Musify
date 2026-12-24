plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val defaultServerUrl = providers.environmentVariable("MUSIFY_DEFAULT_SERVER_URL")
    .orElse(providers.gradleProperty("MUSIFY_DEFAULT_SERVER_URL"))
    .orElse("")
val releaseKeystoreFile = providers.environmentVariable("MUSIFY_KEYSTORE_FILE")
    .orElse(providers.gradleProperty("MUSIFY_KEYSTORE_FILE"))
val releaseKeystorePassword = providers.environmentVariable("MUSIFY_KEYSTORE_PASSWORD")
    .orElse(providers.gradleProperty("MUSIFY_KEYSTORE_PASSWORD"))
val releaseKeyAlias = providers.environmentVariable("MUSIFY_KEY_ALIAS")
    .orElse(providers.gradleProperty("MUSIFY_KEY_ALIAS"))
val releaseKeyPassword = providers.environmentVariable("MUSIFY_KEY_PASSWORD")
    .orElse(providers.gradleProperty("MUSIFY_KEY_PASSWORD"))

android {
    namespace = "max.sab.musify"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "max.sab.musify"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val url = defaultServerUrl.get().replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"$url\"")
    }

    signingConfigs {
        if (releaseKeystoreFile.isPresent && releaseKeystorePassword.isPresent &&
            releaseKeyAlias.isPresent && releaseKeyPassword.isPresent
        ) {
            create("release") {
                storeFile = file(releaseKeystoreFile.get())
                storePassword = releaseKeystorePassword.get()
                keyAlias = releaseKeyAlias.get()
                keyPassword = releaseKeyPassword.get()
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.runtime.livedata)
    implementation(libs.androidx.compose.icons)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.gson)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.coil.compose)
    implementation(libs.gson)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}