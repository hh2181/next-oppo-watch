import com.android.build.api.dsl.ApplicationExtension

plugins {
    id("com.android.application") version "9.1.1" apply false
    id("com.android.library") version "9.1.1" apply false
}

subprojects {
    pluginManager.withPlugin("com.android.application") {
        val keystorePath = providers.environmentVariable("NEXTOPPO_RELEASE_KEYSTORE").orNull
            ?: return@withPlugin
        val keystore = file(keystorePath)
        val password = providers.environmentVariable("NEXTOPPO_RELEASE_STORE_PASSWORD").orNull
            ?: error("NEXTOPPO_RELEASE_STORE_PASSWORD is required for release signing")
        val alias = providers.environmentVariable("NEXTOPPO_RELEASE_KEY_ALIAS")
            .getOrElse("nextoppo-watch")

        extensions.configure<ApplicationExtension> {
            val releaseSigning = signingConfigs.create("release") {
                storeFile = keystore
                storeType = "PKCS12"
                storePassword = password
                keyAlias = alias
                keyPassword = password
            }
            buildTypes.named("release") {
                signingConfig = releaseSigning
            }
        }
    }
}
