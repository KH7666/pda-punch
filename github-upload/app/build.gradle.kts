plugins {
    id("com.android.application")
}

val releaseStorePath = System.getenv("KEYSTORE_FILE")
val releaseStorePassword = System.getenv("KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: "pda"
val releaseKeyPassword = System.getenv("KEY_PASSWORD") ?: releaseStorePassword
val canSignRelease = !releaseStorePath.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "tw.spx.pdapunch"
    compileSdk = 36

    sourceSets {
        getByName("main") {
            assets.srcDir("../../shared")
        }
    }

    defaultConfig {
        applicationId = "tw.spx.pdapunch"
        minSdk = 26
        targetSdk = 34
        versionCode = providers.gradleProperty("storeVersionCode").orElse("1").get().toInt()
        versionName = providers.gradleProperty("storeVersionName").orElse("1.0.0").get()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        if (canSignRelease) {
            create("companyRelease") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = if (canSignRelease) signingConfigs.getByName("companyRelease") else null
        }
    }
}

dependencies {
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}
