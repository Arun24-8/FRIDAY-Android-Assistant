plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val releaseSigningPropertyNames = listOf(
    "FRIDAY_RELEASE_STORE_FILE",
    "FRIDAY_RELEASE_STORE_PASSWORD",
    "FRIDAY_RELEASE_KEY_ALIAS",
    "FRIDAY_RELEASE_KEY_PASSWORD",
)
val releaseSigningProperties = releaseSigningPropertyNames.associateWith {
    providers.gradleProperty(it).orNull
}
val hasReleaseSigningProperties = releaseSigningProperties.values.all { !it.isNullOrBlank() }

android {
    namespace = "com.jarvis.assistant"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    if (hasReleaseSigningProperties) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseSigningProperties.getValue("FRIDAY_RELEASE_STORE_FILE")!!)
                storePassword = releaseSigningProperties.getValue("FRIDAY_RELEASE_STORE_PASSWORD")
                keyAlias = releaseSigningProperties.getValue("FRIDAY_RELEASE_KEY_ALIAS")
                keyPassword = releaseSigningProperties.getValue("FRIDAY_RELEASE_KEY_PASSWORD")
            }
        }
    }

    defaultConfig {
        applicationId = "com.jarvis.assistant"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "2.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        noCompress += "onnx"
    }

    buildTypes {
        getByName("release") {
            if (hasReleaseSigningProperties) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}

kotlin {
    jvmToolchain(21)
}

val validateReleaseSigning = tasks.register("validateReleaseSigning") {
    doLast {
        val missingProperties = releaseSigningProperties
            .filterValues { it.isNullOrBlank() }
            .keys
        if (missingProperties.isNotEmpty()) {
            throw GradleException(
                "Release signing is not configured. Add ${missingProperties.joinToString()} " +
                    "to your user-level Gradle gradle.properties file."
            )
        }

        val storeFile = file(releaseSigningProperties.getValue("FRIDAY_RELEASE_STORE_FILE")!!)
        if (!storeFile.isFile) {
            throw GradleException("Release keystore does not exist: $storeFile")
        }
    }
}

tasks.configureEach {
    if (name == "assembleRelease" || name == "bundleRelease" || name == "packageRelease") {
        dependsOn(validateReleaseSigning)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.10.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.room:room-runtime:2.8.3")
    implementation("androidx.room:room-ktx:2.8.3")
    ksp("androidx.room:room-compiler:2.8.3")
    implementation("org.jsoup:jsoup:1.18.3")

    implementation(files("libs/sherpa-onnx-2.0.3.aar"))

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
