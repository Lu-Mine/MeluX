plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":melux-core"))
    api(libs.gson)
    api(libs.okhttp)
    implementation(libs.quickjs.kt)
    implementation(libs.zstd.jni)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.test {
    useJUnitPlatform()
}
