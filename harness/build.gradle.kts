plugins {
    alias(libs.plugins.kotlin.serialization)
    application
}

application {
    mainClass = "io.github.luka380.peermarket.harness.MainKt"
}

dependencies {
    implementation(projects.shared)
    implementation(libs.coroutines.core)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.websockets)
    runtimeOnly(libs.logback)
}
