plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.backseatbuddy"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    // A fixed signing key so new builds install over old ones.
    signingConfigs {
        create("shared") {
            storeFile = file("backseat-buddy.keystore")
            storePassword = "backseatbuddy"
            keyAlias = "bb"
            keyPassword = "backseatbuddy"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    flavorDimensions += "role"
    productFlavors {
        create("tablet") {
            dimension = "role"
            applicationId = "com.backseatbuddy.tablet"
            resValue("string", "app_name", "Backseat Buddy")
        }
        create("phone") {
            dimension = "role"
            applicationId = "com.backseatbuddy.remote"
            resValue("string", "app_name", "Backseat Buddy Remote")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    "tabletImplementation"("androidx.media3:media3-exoplayer:1.5.1")
    "tabletImplementation"("androidx.media3:media3-ui:1.5.1")
}
