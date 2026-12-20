// Root build script — version catalog + plugin declarations (applied per-module).
buildscript {
    // Dependabot alerts #11/#12/#6 (BouncyCastle), #5 (jose4j), #4 (jdom2),
    // #3 (commons-lang3), #1 (httpclient), #10/#8/#7/#2 (Wire): all are
    // transitive build/plugin-classpath deps (not packaged in the APK).
    // Force patched versions on the buildscript classpath; verification
    // metadata updated in gradle/verification-metadata.xml. Verified by CI.
    // Intentionally NOT forced here: guava (#13, android/jre flavor ambiguity)
    // and kotlin-gradle-plugin (#9, patched only in a beta).
    configurations.configureEach {
        resolutionStrategy {
            force("org.bouncycastle:bcprov-jdk18on:1.85")
            force("org.bouncycastle:bcpkix-jdk18on:1.85")
            force("org.bitbucket.b_c:jose4j:0.9.6")
            force("org.jdom:jdom2:2.0.6.1")
            force("org.apache.commons:commons-lang3:3.18.0")
            force("org.apache.httpcomponents:httpclient:4.5.14")
            force("com.squareup.wire:wire-runtime:6.4.5")
            force("com.squareup.wire:wire-runtime-jvm:6.4.5")
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
