import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

fun loadKeystoreProps(fileName: String): Properties = Properties().apply {
    val propsFile = rootProject.file(fileName)
    if (propsFile.isFile) {
        propsFile.inputStream().use { load(it) }
    }
}

fun signingValue(props: Properties, propKey: String, envKey: String): String? =
    props.getProperty(propKey)?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable(envKey).orNull?.takeIf { it.isNotBlank() }

// Independent release signing configurations per edition (ADR-0011 / Owner Decision 2026-12-30).
val bleOnlyProps = loadKeystoreProps("keystore.properties")
val bleOnlyStorePath = signingValue(bleOnlyProps, "storeFile", "NEARO_KEYSTORE_PATH")
val bleOnlyStorePassword = signingValue(bleOnlyProps, "storePassword", "NEARO_KEYSTORE_PASSWORD")
val bleOnlyKeyAlias = signingValue(bleOnlyProps, "keyAlias", "NEARO_KEY_ALIAS")
val bleOnlyKeyPassword = signingValue(bleOnlyProps, "keyPassword", "NEARO_KEY_PASSWORD")
val bleOnlyStoreFile = bleOnlyStorePath?.let { rootProject.file(it) }?.takeIf { it.isFile }
val hasBleOnlySigning = bleOnlyStoreFile != null
        && bleOnlyStorePassword != null
        && bleOnlyKeyAlias != null
        && bleOnlyKeyPassword != null

val connectedProps = loadKeystoreProps("keystore.connected.properties")
val connectedStorePath = signingValue(connectedProps, "storeFile", "NEARO_CONNECTED_KEYSTORE_PATH")
val connectedStorePassword = signingValue(connectedProps, "storePassword", "NEARO_CONNECTED_KEYSTORE_PASSWORD")
val connectedKeyAlias = signingValue(connectedProps, "keyAlias", "NEARO_CONNECTED_KEY_ALIAS")
val connectedKeyPassword = signingValue(connectedProps, "keyPassword", "NEARO_CONNECTED_KEY_PASSWORD")
val connectedStoreFile = connectedStorePath?.let { rootProject.file(it) }?.takeIf { it.isFile }
val hasConnectedSigning = connectedStoreFile != null
        && connectedStorePassword != null
        && connectedKeyAlias != null
        && connectedKeyPassword != null

android {
    namespace = "com.nearo.app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.nearo.app"
        minSdk = 31
        targetSdk = 37
        versionCode = 9
        versionName = "0.9.0-alpha"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        javaCompileOptions {
            annotationProcessorOptions {
                arguments["room.schemaLocation"] = "$projectDir/schemas"
                arguments["room.incremental"] = "true"
            }
        }
    }

    signingConfigs {
        if (hasBleOnlySigning) {
            create("bleOnlyRelease") {
                storeFile = bleOnlyStoreFile
                storePassword = bleOnlyStorePassword
                keyAlias = bleOnlyKeyAlias
                keyPassword = bleOnlyKeyPassword
            }
        }
        if (hasConnectedSigning) {
            create("connectedRelease") {
                storeFile = connectedStoreFile
                storePassword = connectedStorePassword
                keyAlias = connectedKeyAlias
                keyPassword = connectedKeyPassword
            }
        }
    }

    flavorDimensions += "edition"
    productFlavors {
        create("bleOnly") {
            dimension = "edition"
            applicationId = "com.nearo.app"
            if (hasBleOnlySigning) {
                signingConfig = signingConfigs.getByName("bleOnlyRelease")
            }
        }
        create("connected") {
            dimension = "edition"
            applicationId = "com.nearo.app.connect"
            if (hasConnectedSigning) {
                signingConfig = signingConfigs.getByName("connectedRelease")
            }
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
        }
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.core)
    implementation(libs.appcompat)
    implementation(libs.activity)
    implementation(libs.constraintlayout)
    implementation(libs.material)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.livedata)
    implementation(libs.navigation.fragment)
    implementation(libs.navigation.ui)
    implementation(libs.room.runtime)
    annotationProcessor(libs.room.compiler)
    implementation(libs.sqlcipher.android)
    implementation(libs.sqlite)
    implementation(libs.noise.java)
    implementation(libs.zxing.core)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    testImplementation(libs.junit)
    testImplementation(libs.room.testing)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.room.testing)
}
