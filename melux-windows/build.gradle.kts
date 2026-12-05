import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.jetbrains.compose)
}

dependencies {
    implementation(project(":melux-core"))
    implementation(project(":melux-source"))
    implementation(project(":glasmio-skiko"))
    implementation(libs.koin.compose)
    implementation(libs.zxing.core)
    implementation(libs.kotlinx.coroutines.swing)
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
