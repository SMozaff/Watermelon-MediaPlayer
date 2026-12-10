plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.watermelon.app"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.watermelon.mediaplayer"
        minSdk = 24
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // First version bump off the initial 1 / "1.0" placeholders (see remediation plan
        // item 2) -- still a debug-signed build until real release signing is provisioned.
        versionCode = 4
        versionName = "1.0.2"
        val revision = providers.environmentVariable("GITHUB_SHA").orElse("local").get()
            .takeIf { it.matches(Regex("[a-fA-F0-9]{7,64}|local")) } ?: "local"
        buildConfigField("String", "DIAGNOSTICS_REVISION", "\"$revision\"")
        
        // BuildConfig field for OpenSubtitles API key
        val openSubtitlesApiKey = project.providers.gradleProperty("OPEN_SUBTITLES_API_KEY")
            .orElse(project.providers.environmentVariable("OPEN_SUBTITLES_API_KEY"))
            .orElse("")
        val apiKeyValue = openSubtitlesApiKey.get().replace("\"", "\\\"")
        buildConfigField("String", "OPEN_SUBTITLES_API_KEY", "\"$apiKeyValue\"")
        // Rust is the only core. The former -Pwatermelon.* cutover flags were removed with the
        // Kotlin fallback (owner decisions D-7/D-8); rollback is a release/Git decision.
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Reads from Gradle properties (gradle.properties, -P flags, or ~/.gradle/gradle.properties)
    // rather than hardcoding any credential in source control. None of these properties are
    // defined in this repo -- a human must supply them locally or as CI secrets before a real
    // signed release APK can be produced.
    //
    // The signingConfigs.release block itself is created only when all four properties are
    // present (rather than always creating it with possibly-null fields): AGP treats a
    // signingConfig with a missing storeFile as a hard error at package time, even for
    // `./gradlew build`'s ordinary "assemble every variant" pass -- not just a deliberate
    // `assembleRelease` invocation. Gating creation like this means CI (and any environment
    // without the properties set) still produces a normal *unsigned* release APK -- the
    // correct, standard AGP behavior when no signingConfig is attached -- rather than failing
    // the whole build.
    val hasReleaseSigningProps = listOf(
        "RELEASE_STORE_FILE", "RELEASE_STORE_PASSWORD", "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD"
    ).all { project.hasProperty(it) }
    if (hasReleaseSigningProps) {
        signingConfigs {
            create("release") {
                storeFile = file(project.property("RELEASE_STORE_FILE") as String)
                storePassword = project.property("RELEASE_STORE_PASSWORD") as String
                keyAlias = project.property("RELEASE_KEY_ALIAS") as String
                keyPassword = project.property("RELEASE_KEY_PASSWORD") as String
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigningProps) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}

// AGP 9 supplies Kotlin for Android modules. JVM target inherits the Java 17 target above.

dependencies {
    implementation(project(":ui-presentation"))
    implementation(project(":playback-engine"))
    implementation(project(":library-storage"))
    implementation(project(":subtitle-engine"))
    implementation(project(":media-tools"))
    implementation(project(":common-interfaces"))
    implementation(project(":diagnostics"))

    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // UniFFI-generated Kotlin bindings use JNA. The native libraries are committed under
    // src/main/jniLibs and are produced by the NDK job in migration-uniffi-spike.yml.
    // The Android artifact is selected with @aar here because Gradle version catalogs do not
    // accept an `ext` key (verified by CI run 45082203703); the plain jar lacks libjnidispatch.
    implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")

    // JVM coverage for the pure permission logic (requiredMediaPermissions /
    // hasUsableMediaAccess in MediaPermissions.kt); the Android-dependent gate itself is
    // covered by instrumented tests.
    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
