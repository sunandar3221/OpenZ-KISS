import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) keystorePropertiesFile.inputStream().use { load(it) }
}

fun secret(key: String): String? =
    System.getenv(key) ?: keystoreProperties.getProperty(key)

val releaseStore: String = secret("OPENZ_KEYSTORE_PATH").orEmpty()
val hasReleaseKey: Boolean = releaseStore.isNotEmpty()

android {
    namespace = "org.openz.kiss"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.openz.kiss"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "2.1.0-suckless"
    }

    sourceSets {
        getByName("main").jniLibs.srcDir("src/main/jniLibs")
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = secret("OPENZ_KEYSTORE_PASSWORD")
                keyAlias = secret("OPENZ_KEY_ALIAS")
                keyPassword = secret("OPENZ_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/*.kotlin_module"
            )
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
    testImplementation("junit:junit:4.13.2")
}
