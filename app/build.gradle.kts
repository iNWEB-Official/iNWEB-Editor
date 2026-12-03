import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val releaseMetadata = Properties().apply {
    rootProject.file("versioning.properties").inputStream().use { load(it) }
}
val major = releaseMetadata.getProperty("major", "1")
val minor = releaseMetadata.getProperty("minor", "0")
val patch = releaseMetadata.getProperty("patch", "0")
val stage = releaseMetadata.getProperty("stage", "alpha").lowercase()
val revision = releaseMetadata.getProperty("revision", "1")
val releaseVersionName = if (stage == "stable") "$major.$minor.$patch" else "$major.$minor.$patch-$stage.$revision"
val releaseVersionCode = releaseMetadata.getProperty("versionCode", "1").toInt()
val signingStoreFile = System.getenv("INWEB_RELEASE_KEYSTORE")
val signingStorePassword = System.getenv("INWEB_RELEASE_STORE_PASSWORD")
val signingKeyAlias = System.getenv("INWEB_RELEASE_KEY_ALIAS")
val signingKeyPassword = System.getenv("INWEB_RELEASE_KEY_PASSWORD")
val releaseSigningReady = listOf(signingStoreFile, signingStorePassword, signingKeyAlias, signingKeyPassword).all { !it.isNullOrBlank() }

android {
    namespace = "com.inweb.editor.pro"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.inweb.editor.pro"
        minSdk = 26
        targetSdk = 35
        versionCode = releaseVersionCode
        versionName = releaseVersionName
        buildConfigField("String", "UPDATE_API_URL", "\"https://api.github.com/repos/iNWEB-Official/iNWEB-Editor/releases?per_page=20\"")
        buildConfigField("String", "UPDATE_REPO_URL", "\"https://github.com/iNWEB-Official/iNWEB-Editor\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = file(signingStoreFile!!)
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (releaseSigningReady) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
