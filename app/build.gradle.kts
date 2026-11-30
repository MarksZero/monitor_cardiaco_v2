plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
}

val hostFirebaseDemo = providers.gradleProperty("firebaseDemoHost").orElse("10.0.2.2")

fun hostPrivado(ip: String): Boolean {
    val partes = ip.split(".")
    if (partes.size != 4 || partes.any { !it.matches(Regex("0|[1-9][0-9]{0,2}")) }) return false
    val octetos = partes.map(String::toInt)
    if (octetos.any { it !in 0..255 }) return false
    return octetos[0] == 10 ||
        (octetos[0] == 172 && octetos[1] in 16..31) ||
        (octetos[0] == 192 && octetos[1] == 168)
}

android {
    namespace = "com.example.monitorcardiaco"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.monitorcardiaco"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "FIREBASE_DEMO_HOST", "\"\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        create("demo") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".demo"
            versionNameSuffix = "-demo.2"
            matchingFallbacks += "debug"
            val ip = hostFirebaseDemo.get()
            require(hostPrivado(ip)) { "firebaseDemoHost debe ser una dirección IPv4 privada." }
            buildConfigField("String", "FIREBASE_DEMO_HOST", "\"$ip\"")
        }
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
    implementation(libs.firebase.functions)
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
