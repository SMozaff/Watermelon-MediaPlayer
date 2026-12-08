plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)

    // This module is plain JVM Kotlin and holds model logic (selection state, VHS tier
    // selection) that callers depend on; JUnit is the only test dependency needed.
    testImplementation(libs.junit)
}
