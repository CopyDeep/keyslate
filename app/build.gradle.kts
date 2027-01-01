import java.io.File
import java.util.Properties
import org.gradle.api.tasks.Copy

plugins {
    id("com.android.application")
}

val appVersionName = "1.0.0"

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}

fun resolveProjectOrAbsoluteFile(rawPath: String): File {
    val candidate = File(rawPath)
    return if (candidate.isAbsolute) candidate else File(rootProject.projectDir, rawPath)
}

val releaseSigningPropsFile: File? = listOfNotNull(
    System.getenv("KEYSLATE_SIGNING_PROPS")?.trim()?.takeIf { it.isNotEmpty() }?.let(::resolveProjectOrAbsoluteFile),
    localProps.getProperty("keyslate.signingProps")?.trim()?.takeIf { it.isNotEmpty() }?.let(::resolveProjectOrAbsoluteFile),
    rootProject.file("keyslate-keystore.properties"),
).firstOrNull { it.isFile }

val releaseSigningProps = Properties().apply {
    releaseSigningPropsFile?.inputStream()?.use(::load)
}

fun signingProp(propKey: String, envKey: String): String? =
    System.getenv(envKey)?.trim()?.takeIf { it.isNotEmpty() }
        ?: releaseSigningProps.getProperty(propKey)?.trim()?.takeIf { it.isNotEmpty() }

val resolvedStoreFile: File? = signingProp("storeFile", "KEYSLATE_STORE_FILE")?.let { raw ->
    val direct = File(raw)
    if (direct.isAbsolute) {
        direct
    } else {
        val baseDir = releaseSigningPropsFile?.parentFile ?: rootProject.projectDir
        File(baseDir, raw)
    }
}
val resolvedStorePassword = signingProp("storePassword", "KEYSLATE_STORE_PASSWORD")
val resolvedKeyAlias = signingProp("keyAlias", "KEYSLATE_KEY_ALIAS")
val resolvedKeyPassword = signingProp("keyPassword", "KEYSLATE_KEY_PASSWORD")

val hasReleaseSigning = resolvedStoreFile?.isFile == true &&
    !resolvedStorePassword.isNullOrEmpty() &&
    !resolvedKeyAlias.isNullOrEmpty() &&
    !resolvedKeyPassword.isNullOrEmpty()

android {
    namespace = "com.copydeep.keyslate"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.copydeep.keyslate"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = resolvedStoreFile
                storePassword = resolvedStorePassword
                keyAlias = resolvedKeyAlias
                keyPassword = resolvedKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val distDir = rootProject.layout.projectDirectory.dir("dist")

val exportDebugApkToDist = tasks.register<Copy>("exportDebugApkToDist") {
    mustRunAfter("packageDebug", "createDebugApkListingFileRedirect", "assembleDebug")
    from(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk")) {
        rename { "keyslate-v$appVersionName-arm64-debug.apk" }
    }
    into(distDir)
}

val exportReleaseArtifactsToDist = tasks.register<Copy>("exportReleaseArtifactsToDist") {
    mustRunAfter("packageRelease", "minifyReleaseWithR8", "createReleaseApkListingFileRedirect", "assembleRelease")
    val expectedApk = if (hasReleaseSigning) "app-release.apk" else "app-release-unsigned.apk"
    val targetApk = if (hasReleaseSigning) {
        "keyslate-v$appVersionName-arm64-release.apk"
    } else {
        "keyslate-v$appVersionName-arm64-release-unsigned.apk"
    }
    from(layout.buildDirectory.file("outputs/apk/release/$expectedApk")) {
        rename { targetApk }
    }
    from(layout.buildDirectory.file("outputs/mapping/release/mapping.txt")) {
        rename { "keyslate-v$appVersionName-arm64-release-mapping.txt" }
    }
    into(distDir)
}

tasks.matching { it.name == "assembleDebug" }.configureEach {
    finalizedBy(exportDebugApkToDist)
}

tasks.matching { it.name == "assembleRelease" }.configureEach {
    finalizedBy(exportReleaseArtifactsToDist)
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
