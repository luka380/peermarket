plugins {
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

dependencies {
    implementation(projects.shared)
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.material3)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.swing)
    runtimeOnly(libs.logback)

    testImplementation(libs.coroutines.test)
    testImplementation(libs.compose.ui.test)
    // The tests run the app against real nodes, connected through the real gateway.
    testImplementation(projects.server)
    testImplementation(projects.harness)
}

compose.desktop {
    application {
        mainClass = "io.github.luka380.peermarket.ui.MainKt"
    }
}

tasks.test {
    // The user interface is drawn into memory. No window is opened, and no display is needed.
    systemProperty("java.awt.headless", "true")
    // -Pscreenshots=docs/screenshots writes the pictures for the README.
    providers.gradleProperty("screenshots").orNull?.let { systemProperty("screenshots", rootDir.resolve(it).path) }
}
