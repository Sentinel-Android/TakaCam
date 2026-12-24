import java.util.Properties

plugins {
    id("com.android.application")
    id("kotlin-android")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

// Keep release credentials out of source control. See SIGNING.md.
val releaseProperties = Properties().apply {
    val local = rootProject.file("key.properties")
    if (local.isFile) local.inputStream().use { load(it) }
}
fun signingValue(property: String, variable: String): String? =
    (System.getenv(variable) ?: releaseProperties.getProperty(property))?.takeIf { it.isNotBlank() }

val releaseStorePath = signingValue("storeFile", "ANDROID_SIGNING_STORE_FILE")
val releaseStorePassword = signingValue("storePassword", "ANDROID_SIGNING_STORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "ANDROID_SIGNING_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "ANDROID_SIGNING_KEY_PASSWORD")
val signingReady = listOf(releaseStorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { it != null }

if (!signingReady) {
    tasks.matching { it.name == "preReleaseBuild" }.configureEach {
        doFirst {
            throw GradleException(
                "Release signing is incomplete. Configure android/key.properties or " +
                    "ANDROID_SIGNING_* variables as described in SIGNING.md."
            )
        }
    }
}

android {
    namespace = "com.adityavarma.phonecam_link"
    compileSdk = flutter.compileSdkVersion
    buildToolsVersion = "36.0.0"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_11.toString()
    }

    defaultConfig {
        // TODO: Specify your own unique Application ID (https://developer.android.com/studio/build/application-id.html).
        applicationId = "com.adityavarma.phonecam_link"
        // You can update the following values to match your application needs.
        // For more information, see: https://flutter.dev/to/review-gradle-config.
        minSdk = flutter.minSdkVersion
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    signingConfigs {
        if (signingReady) {
            create("privateRelease") {
                storeFile = rootProject.file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.findByName("privateRelease")
        }
    }
}

flutter {
    source = "../.."
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
}
