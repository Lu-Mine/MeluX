import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.jetbrains.compose)
}

dependencies {
    implementation(project(":melux-core"))
    implementation(project(":melux-source"))
    implementation(project(":melux-playback"))
    implementation(project(":glasmio-skiko"))
    // `SourceFeatureCapability.invokeFeature` takes a Gson `JsonObject`; melux-source keeps Gson internal.
    implementation(libs.gson)
    implementation(libs.zxing.core)
    implementation(libs.kotlinx.coroutines.swing)

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

compose.desktop {
    application {
        mainClass = "io.github.lumine.melux.windows.MainKt"


        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "MeluX"
            packageVersion = "0.2.0"
        }
    }
}

tasks.test {
    useJUnitPlatform()
}
