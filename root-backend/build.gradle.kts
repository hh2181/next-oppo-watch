plugins { id("com.android.library") }

android {
    namespace = "io.github.nextoppowatch.backend"
    compileSdk = 36
    defaultConfig { minSdk = 27 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies {
    api(project(":shared-protocol"))
    testImplementation("junit:junit:4.13.2")
}
