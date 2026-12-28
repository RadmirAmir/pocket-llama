import groovy.json.JsonSlurper
plugins { id("com.android.application") }
val channel = providers.gradleProperty("pocket.channel").orElse("community").get()
require(channel in listOf("personal", "community", "play"))
val releaseInfo = JsonSlurper().parse(rootProject.file("distribution/release.json")) as Map<*, *>
val versionInfo = if (channel == "play") JsonSlurper().parse(rootProject.file("distribution/play/profile.json")) as Map<*, *> else releaseInfo
val communitySurya = releaseInfo["communitySurya"] as? Map<*, *>
val defaultSurya = channel == "personal" || (channel == "community" && communitySurya?.get("enabled") == true)
val withSurya = providers.gradleProperty("pocket.withSurya").orElse(defaultSurya.toString()).get().toBoolean()
// The public GitHub edition has a durable signing lineage of its own. Leave both
// historic package IDs intact for their original signers and existing vaults.
val githubEdition = providers.gradleProperty("pocket.githubRelease").orNull == "true"
require(!githubEdition || channel == "community")
val signingFile = providers.environmentVariable("POCKET_KEYSTORE").orNull
android {
    namespace = "dev.pocketllama"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        val identity = when {
            githubEdition -> "githubApplicationId"
            channel == "personal" -> "legacyApplicationId"
            else -> "applicationId"
        }
        applicationId = releaseInfo[identity] as String
        minSdk = 29
        targetSdk = 36
        versionCode = (versionInfo["versionCode"] as Number).toInt()
        versionName = versionInfo["versionName"] as String
        ndk { abiFilters += "arm64-v8a" }
    }
    if (signingFile != null) {
        signingConfigs.create("publisher") {
            storeFile = file(signingFile)
            storePassword = providers.environmentVariable("POCKET_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("POCKET_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("POCKET_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        // Preview APKs install beside a signed vault, including on the same device.
        debug { applicationIdSuffix = ".preview" }
        release { isMinifyEnabled = false; if (signingFile != null) signingConfig = signingConfigs.getByName("publisher") }
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview.ci410"
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    sourceSets.getByName("main").assets.setSrcDirs(listOf(rootProject.file("build/distribution/$channel/assets")))
    androidResources { noCompress += "gguf" }
    packaging.jniLibs {
        useLegacyPackaging = true
        excludes += "**/libmoonshine*.so"
        keepDebugSymbols += "**/libllama_*.so"
        keepDebugSymbols += "**/libpocket_vulkan.so"
    }
    if (channel == "community" || channel == "play") {
        packaging.jniLibs.keepDebugSymbols += "**/libtinyasr_cli.so"
        sourceSets.getByName("main").jniLibs.srcDir(rootProject.file("build/next/tinyasr/jniLibs"))
    }
    // The in-app language picker must keep working when Play and the network are unavailable.
    bundle { language { enableSplit = false } }
    if (channel == "play") {
        require(!withSurya)
        sourceSets.getByName("main").manifest.srcFile("src/play/AndroidManifest.xml")
        packaging.jniLibs.excludes += setOf("**/libqjs.so")
        packaging.jniLibs.keepDebugSymbols += "**/libpython.so"
        assetPacks += listOf(":speech_pack", ":ocr_pack", ":zonos_pack")
    }
}
val prepareDistribution by tasks.registering(Exec::class) {
    workingDir = rootProject.projectDir
    commandLine("python3", "scripts/prepare-distribution.py", "--channel", channel, if (withSurya) "--with-surya" else "--without-surya")
}
tasks.named("preBuild") { dependsOn(prepareDistribution) }
dependencies {
    implementation(files("libs/opencv-4.12.0.jar", "libs/jsoup-1.21.2.jar", "libs/onnxruntime-android-1.32.0.jar", "libs/sqlcipher-android-4.19.1.jar", "libs/androidx-sqlite-2.7.0.jar", "libs/kotlin-stdlib-2.2.10.jar"))
}
