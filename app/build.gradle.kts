import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) FileInputStream(f).use { load(it) }
}

android {
    namespace = "com.jiejie.hypertlovez"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.jiejie.hypertlovez"
        minSdk = 34
        targetSdk = 37
        versionCode = 62
        versionName = "1.5.10"
    }

    signingConfigs {
        create("release") {
            val store = keystoreProps.getProperty("storeFile")
            if (store != null) {
                storeFile = rootProject.file(store)
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // Phase 1 ships unobfuscated: the entry class name in
            // java_init.list must stay exact and field debugging via
            // LSPosed logs stays readable. The APK is tiny anyway.
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            merges += "META-INF/xposed/*"
        }
    }

    lint {
        disable += setOf("PrivateApi", "DiscouragedPrivateApi", "DiscouragedApi")
    }
}

dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("io.github.libxposed:service:102.0.0")
    // The Compose compiler plugin (used for its Kotlin 2.4.10 toolchain,
    // matching the verified HyperTweak build) requires the Compose
    // runtime on the compile classpath; no Compose code is shipped.
    compileOnly("androidx.compose.runtime:runtime:1.12.1")
}
