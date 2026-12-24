plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "studio.gezat.dante"
    compileSdk = 36
    defaultConfig {
        applicationId = "studio.gezat.dante"
        minSdk = 26
        targetSdk = 36
        versionCode = 1101
        versionName = "0.11.1"
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { buildConfig = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation("androidx.media3:media3-exoplayer:1.9.2")
    implementation("androidx.media3:media3-session:1.9.2")
    implementation("io.github.kyant0:taglib:1.0.5")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-ktx:1.11.0")
}
