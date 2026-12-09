plugins { id("com.android.application") }

android {
    namespace = "io.github.oww211.watch4bridge"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.nextoppowatch.bridge"
        minSdk = 27
        targetSdk = 30
        versionCode = 6
        versionName = "0.1.5"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies { compileOnly("de.robv.android.xposed:api:82") }
