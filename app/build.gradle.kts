plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.kapt")
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// Opt-in web player. Only the HTTPS issuer URL belongs in the APK, never a private key or token.
val endpoint = providers.gradleProperty("musicKitTokenUrl").orNull
if (endpoint != null) require(endpoint.matches(Regex("https://[A-Za-z0-9.-]+(:[0-9]+)?/[A-Za-z0-9_./-]+"))) {
    "musicKitTokenUrl requires HTTPS without credentials, query or fragment"
}

val beta = providers.gradleProperty("nightwaveTabletQa").orNull == "1"
val trial = providers.gradleProperty("nightwaveFormalTrial").orNull == "1"
require(!trial || !beta)

android {
    defaultConfig.buildConfigField("String", "MUSIC_TOKEN_ENDPOINT", "\"${endpoint.orEmpty()}\"")
    namespace = "io.github.lizhongpin167.nightwave"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.lizhongpin167.nightwave"
        minSdk = 26
        targetSdk = 36
        versionCode = 133
        buildConfigField("boolean", "PUBLIC_BETA", "false")
        versionName = "1.2.0"
        buildConfigField("boolean", "FORMAL_TRIAL", trial.toString())
        if (trial) applicationIdSuffix = ".trial"
        if (beta) applicationIdSuffix = ".qa85" // keep the existing tester data
        buildConfigField("boolean", "BETA", beta.toString())
        manifestPlaceholders["nightwaveLabel"] = if (trial) "夜航 · 正式版测试" else if (beta) "夜航 Beta" else "@string/app_name"
        manifestPlaceholders["nightwaveIcon"] = if (beta) "@mipmap/nightwave_beta" else "@mipmap/nightwave"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildTypes {
        debug {
            if (!trial && !beta) applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (!trial && !beta) proguardFiles("production.pro")
        }
    }
    buildTypes.create("preview") {
        initWith(buildTypes.getByName("release"))
        if (!trial && !beta) applicationIdSuffix = ".preview"
        signingConfig = signingConfigs.getByName("debug")
        matchingFallbacks += "release"
    }
    packaging { resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/INDEX.LIST") }
    testOptions { unitTests.isReturnDefaultValues = true }
}
dependencies {
    implementation(files("kg05/source-sdk.jar", "kg05/kgdata.jar", "kg05/zxing-core-3.5.3.jar"))
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("io.github.kyant0:taglib:1.0.5")
    implementation("androidx.javascriptengine:javascriptengine:1.0.0")
    implementation("androidx.media3:media3-datasource-okhttp:1.8.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.compose.ui:ui:1.7.8")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    debugImplementation("androidx.compose.ui:ui-tooling:1.7.8")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-session:1.8.0")
    implementation("androidx.media3:media3-datasource:1.8.0")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    kapt("androidx.room:room-compiler:2.7.2")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.hierynomus:smbj:0.14.0")
    implementation("com.hierynomus:sshj:0.40.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    implementation("org.slf4j:slf4j-android:1.7.36")
    implementation("commons-net:commons-net:3.11.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.7.8")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.7.8")
}
