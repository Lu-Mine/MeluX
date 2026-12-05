plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":melux-core"))
    implementation(libs.gson)
    implementation(libs.okhttp)
    implementation(libs.quickjs.kt)
    implementation(libs.zstd.jni)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.test {
    useJUnitPlatform()
}
