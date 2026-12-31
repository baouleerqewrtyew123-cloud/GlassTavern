plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "app.glasstavern"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.glasstavern"
        minSdk = 26
        targetSdk = 35
        versionCode = 25
        versionName = "1.13.1"
        // Встроенная ссылка на манифест обновлений: пользователю вводить ничего не нужно. Задаётся при сборке: -PupdateFeed=https://… или переменной UPDATE_FEED
        val feed = (project.findProperty("updateFeed") as String?) ?: System.getenv("UPDATE_FEED") ?: ""
        buildConfigField("String", "UPDATE_FEED", "\"" + feed.replace("\"", "") + "\"")
        resourceConfigurations += listOf("en", "ru")   // без десятков чужих переводов из библиотек: APK меньше
    }

    // Общий ключ подписи для debug и release: иначе APK, собранный на другой машине (CI), не ставится поверх прежнего и обновление «по воздуху» невозможно.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // подпись debug-ключом, чтобы release APK сразу ставился
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // меньше служебных проверок в рантайме (быстрее и компактнее; поведение не меняется)
        freeCompilerArgs += listOf("-Xno-param-assertions", "-Xno-call-assertions", "-Xno-receiver-assertions")
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin-tooling-metadata.json") }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    testImplementation("junit:junit:4.13.2")
}
