plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.tristen.tunnel"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.tristen.tunnel"
        minSdk = 26
        targetSdk = 35
        versionCode = 12
        versionName = "0.3.3"
        // Tests point this at a stand-in server: -PusageEndpoint=http://10.0.2.2:8099/
        val usageEndpoint = providers.gradleProperty("usageEndpoint").getOrElse("https://vhflmbvjiajmhxxgxqpu.supabase.co/functions/v1/phone-usage")
        buildConfigField("String", "USAGE_ENDPOINT", "\"$usageEndpoint\"")
    }
    // 签名钥匙放在 GitHub Secrets 里，打包时才写到 te-release.keystore，不进仓库
    val keystore = file("te-release.keystore")
    if (keystore.exists()) {
        signingConfigs.create("release") {
            storeFile = keystore
            storePassword = System.getenv("TE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("TE_KEY_ALIAS") ?: "te"
            keyPassword = System.getenv("TE_KEYSTORE_PASSWORD")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}


tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
