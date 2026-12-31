plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseSigningProperties = mapOf(
    "storeFile" to providers.gradleProperty("autocallReleaseStoreFile").orNull,
    "storePassword" to providers.gradleProperty("autocallReleaseStorePassword").orNull,
    "keyAlias" to providers.gradleProperty("autocallReleaseKeyAlias").orNull,
    "keyPassword" to providers.gradleProperty("autocallReleaseKeyPassword").orNull,
)
val hasReleaseSigning = releaseSigningProperties.values.all { !it.isNullOrBlank() }
val releaseTaskRequested = gradle.startParameter.taskNames.any {
    it.contains("release", ignoreCase = true)
}
val appVersion = "1.0.4"
val apiBaseUrl = providers.gradleProperty("autocallApiBaseUrl").orNull?.trimEnd('/')

if (releaseTaskRequested && !hasReleaseSigning) {
    throw GradleException(
        "Release signing is not configured. Add the autocallRelease signing properties " +
            "to ~/.gradle/gradle.properties."
    )
}
if (releaseTaskRequested && (apiBaseUrl.isNullOrBlank() || !apiBaseUrl.startsWith("https://"))) {
    throw GradleException(
        "Release builds require autocallApiBaseUrl to be set to the HTTPS API base URL."
    )
}

android {
    namespace = "com.autocall.app"
    compileSdk = 35

    buildFeatures {
        resValues = true
        buildConfig = true
        compose = true
    }

    defaultConfig {
        applicationId = "com.autocall.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 5
        versionName = appVersion
        resValue("string", "app_version", "版本：$appVersion")
        val configuredApiUrl = apiBaseUrl ?: "http://10.0.2.2:8080"
        buildConfigField(
            "String",
            "API_BASE_URL",
            "\"${configuredApiUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"",
        )
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(requireNotNull(releaseSigningProperties["storeFile"]))
                storePassword = requireNotNull(releaseSigningProperties["storePassword"])
                keyAlias = requireNotNull(releaseSigningProperties["keyAlias"])
                keyPassword = requireNotNull(releaseSigningProperties["keyPassword"])
            }
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
        }
        getByName("release") {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    dependencies {
        implementation("androidx.core:core:1.15.0")
        implementation(platform("androidx.compose:compose-bom:2025.10.00"))
        implementation("androidx.activity:activity-compose:1.10.1")
        implementation("androidx.compose.ui:ui")
        implementation("androidx.compose.ui:ui-tooling-preview")
        implementation("androidx.compose.material3:material3")
        implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
        implementation("com.squareup.okhttp3:okhttp:4.12.0")
        coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
        debugImplementation("androidx.compose.ui:ui-tooling")
        testImplementation("junit:junit:4.13.2")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
}
