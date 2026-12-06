import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Keys come from GitHub Actions secrets (or local.properties for local builds).
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secret(name: String): String =
    System.getenv(name)?.takeIf { it.isNotBlank() } ?: localProps.getProperty(name, "")

android {
    namespace = "app.lightsmap"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.lightsmap"
        minSdk = 26
        targetSdk = 35
        // CI sets BUILD_NUMBER so each build installs as an update.
        versionCode = (System.getenv("BUILD_NUMBER") ?: "1").toInt()
        versionName = "0.2.${System.getenv("BUILD_NUMBER") ?: "0"}"

        val mapsKey = secret("MAPS_API_KEY")
        manifestPlaceholders["MAPS_API_KEY"] = mapsKey
        buildConfigField("String", "MAPS_API_KEY", "\"$mapsKey\"")
        buildConfigField("String", "SUPABASE_URL", "\"${secret("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${secret("SUPABASE_ANON_KEY")}\"")
        // Share page lives on GitHub Pages for this repo (set automatically in CI).
        val repo = System.getenv("GITHUB_REPOSITORY") ?: ""
        val shareBase = if ("/" in repo) {
            val (owner, name) = repo.split("/", limit = 2)
            "https://${owner.lowercase()}.github.io/$name/"
        } else secret("SHARE_BASE_URL")
        buildConfigField("String", "SHARE_BASE_URL", "\"$shareBase\"")
    }

    // CI signs every build with a private key kept in GitHub secrets (never in the repo), so builds
    // install over each other and the Maps key's SHA-1 restriction can't be reused by anyone else.
    // Local builds without the key fall back to your machine's own debug key.
    val keystorePath = System.getenv("SIGNING_KEYSTORE_PATH")?.takeIf { it.isNotBlank() && file(it).exists() }
    signingConfigs {
        if (keystorePath != null) {
            create("private") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            if (keystorePath != null) signingConfig = signingConfigs.getByName("private")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("androidx.compose.material:material-icons-core")
    implementation("com.google.android.gms:play-services-maps:19.0.0")
    implementation("com.google.maps.android:maps-compose:6.2.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
}
