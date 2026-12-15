import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins { id("com.android.application") }

android {
    namespace = "io.github.nextoppowatch.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.nextoppowatch.app"
        minSdk = 27
        targetSdk = 28
        versionCode = 10
        versionName = "0.3.0"
        ndk { abiFilters += "armeabi-v7a" }
    }
    flavorDimensions += "distribution"
    productFlavors { create("foss") { dimension = "distribution" } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
    }
    lint {
        // This sideload build keeps the target level of both A.142 tools.
        disable += "ExpiredTargetSdkVersion"
    }
}

dependencies {
    implementation(project(":root-backend"))
    implementation(project(":root-activator"))
}

abstract class StageBridge : DefaultTask() {
    @get:InputDirectory abstract val apkDirectory: DirectoryProperty
    @get:OutputDirectory abstract val assetsDirectory: DirectoryProperty

    @TaskAction
    fun stage() {
        val apk = apkDirectory.get().asFile.listFiles()
            .orEmpty().single { it.isFile && it.extension == "apk" }
        val output = assetsDirectory.file("companion/next-watch4-bridge.apk").get().asFile
        apk.copyTo(output, overwrite = true)
    }
}

androidComponents {
    onVariants { variant ->
        val buildType = checkNotNull(variant.buildType)
        val bridgeAssemble = "assemble${buildType.replaceFirstChar(Char::uppercaseChar)}"
        val stageBridge = tasks.register<StageBridge>("stageBridgeFor${variant.name.replaceFirstChar(Char::uppercaseChar)}") {
            dependsOn(":bridge-xposed:$bridgeAssemble")
            apkDirectory.set(project(":bridge-xposed").layout.buildDirectory.dir("outputs/apk/$buildType"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(stageBridge, StageBridge::assetsDirectory)
    }
}
