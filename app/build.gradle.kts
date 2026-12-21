import java.security.MessageDigest

plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }
val bundleExtractorPlugin by tasks.registering(Zip::class) {
    from(rootProject.file("plugins"))
    include("**/*.py")
    archiveFileName.set("pocket-plugin.zip")
    destinationDirectory.set(layout.buildDirectory.dir("generated/pluginAssets"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
android {
    namespace = "tw.eric.streampocket"
    compileSdk = 36
    defaultConfig {
        applicationId = "tw.eric.streampocket"
        minSdk = 29
        targetSdk = 36
        versionCode = 10
        versionName = "0.1.9"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testProguardFiles("test-proguard-rules.pro")
    }
    splits.abi {
        isEnable = true
        reset()
        include("arm64-v8a", "armeabi-v7a", "x86_64")
        isUniversalApk = providers.gradleProperty("universalApk").orNull == "true"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Personal-install build: retain the original certificate for in-place upgrades.
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    testBuildType = providers.gradleProperty("testBuildType").orElse("debug").get()
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { jniLibs.useLegacyPackaging = true; resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/INDEX.LIST") }
    lint { abortOnError = true }
}
tasks.named("preBuild") { dependsOn(bundleExtractorPlugin) }
androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(bundleExtractorPlugin) { it.destinationDirectory }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20251224")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
}
tasks.register("dependencyInventory") {
    doLast {
        val artifacts = configurations.getByName("debugRuntimeClasspath").resolvedConfiguration.resolvedArtifacts
        val text = artifacts.sortedBy { it.moduleVersion.id.toString() }.joinToString("\n") { artifact ->
            val digest = MessageDigest.getInstance("SHA-256").digest(artifact.file.readBytes()).joinToString("") { "%02x".format(it) }
            "${artifact.moduleVersion.id}\t${artifact.file.name}\t$digest"
        }
        rootProject.file("docs/DEPENDENCIES.tsv").writeText("coordinate\tartifact\tsha256\n$text\n")
    }
}
