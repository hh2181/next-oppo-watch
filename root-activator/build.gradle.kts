plugins { id("com.android.library") }

android {
    namespace = "io.github.nextoppowatch.activator"
    compileSdk = 36
    defaultConfig {
        minSdk = 27
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    lint {
        // Sideloaded app targets API 28 on OWW211 Android 11 (API 30).
        disable += "ForegroundServiceType"
    }
}

dependencies {
    api(project(":shared-protocol"))
    testImplementation("junit:junit:4.13.2")
}
