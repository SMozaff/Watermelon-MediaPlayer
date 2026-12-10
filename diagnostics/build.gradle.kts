plugins { alias(libs.plugins.android.library) }
android {
    namespace = "com.watermelon.diagnostics"
    compileSdk = 37
    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation(project(":common-interfaces"))
    implementation(libs.androidx.core)
    testImplementation(libs.junit)
}
