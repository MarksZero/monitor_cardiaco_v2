plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
}

val hostFirebaseLocal = providers.gradleProperty("firebaseLocalHost").orElse("10.0.2.2").get()

fun hostPrivado(ip: String): Boolean {
    val partes = ip.split(".")
    if (partes.size != 4 || partes.any { !it.matches(Regex("0|[1-9][0-9]{0,2}")) }) return false
    val octetos = partes.map(String::toInt)
    if (octetos.any { it !in 0..255 }) return false
    return octetos[0] == 10 ||
        (octetos[0] == 172 && octetos[1] in 16..31) ||
        (octetos[0] == 192 && octetos[1] == 168)
}

require(hostPrivado(hostFirebaseLocal)) { "firebaseLocalHost debe ser una dirección IPv4 privada." }

android {
    namespace = "com.example.monitorcardiaco"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.monitorcardiaco"
        minSdk = 24
        targetSdk = 37
        versionCode = 2
        versionName = "1.1"
        buildConfigField("String", "FIREBASE_LOCAL_HOST", "\"$hostFirebaseLocal\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
}

dependencies {
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
