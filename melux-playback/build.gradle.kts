plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":melux-core"))
    implementation(project(":melux-source"))
    implementation(libs.okhttp)
    implementation(libs.koin.core)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.test {
    useJUnitPlatform()
}
