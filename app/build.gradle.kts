plugins {
    id("com.android.application") version "9.5.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
}

android {
    namespace = "pub.mkm.denoise"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "29.0.14206865"
    defaultConfig {
        applicationId = "pub.mkm.denoise"
        minSdk = 37
        targetSdk = 37
        testInstrumentationRunner = "pub.mkm.denoise.ImagesCheck"
        // CI counts up, so Android can tell which build is newer.
        val build = System.getenv("BUILD_NUMBER")?.toInt() ?: 1
        versionCode = build
        versionName = "0.0.$build"
        // Phones that run Android 17 are all 64-bit ARM.
        ndk { abiFilters += "arm64-v8a" }
        // Also in debug builds: libghostty-vt is many times slower without it.
        externalNativeBuild { cmake { arguments += "-DCMAKE_BUILD_TYPE=Release" } }
    }
    // Without CI's key (your own machine, PRs from forks), sign with the debug key.
    val keystore = System.getenv("SIGNING_KEYSTORE")
    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("SIGNING_PASSWORD")
            keyAlias = "denoise"
            keyPassword = storePassword
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug") }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }
    buildFeatures { compose = true }
    packaging { resources.excludes += "META-INF/{LICENSE*,NOTICE*,DEPENDENCIES,versions/**}" }
}

/** Puts the history into the app, for the page "What's New". Changes.kt reads it. */
abstract class WriteChanges : DefaultTask() {
    @get:Input abstract val log: Property<String>
    @get:OutputDirectory abstract val folder: DirectoryProperty

    @TaskAction fun write() = folder.file("changes.txt").get().asFile.writeText(log.get())
}

val writeChanges = tasks.register<WriteChanges>("writeChanges") {
    log = providers.exec { commandLine("git", "log", "--no-merges", "--format=%H%n%B%x1e") }.standardOutput.asText
}
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(writeChanges, WriteChanges::folder) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("org.connectbot.sshlib:sshlib:0.6.16")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // Runs the speech model for dictation.
    implementation("com.k2fsa:sherpa-onnx-static-link-onnxruntime:2.0.4@aar")
    // Unpacks it.
    implementation("org.apache.commons:commons-compress:1.28.0")
    testImplementation("junit:junit:4.13.2")
    // Android has org.json, but unit tests on the JVM only get stubs of it.
    testImplementation("org.json:json:20261213")
}
