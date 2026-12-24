plugins {
    alias(libs.plugins.kotlin.serialization)
    application
}

application {
    mainClass = "io.github.luka380.peermarket.harness.MainKt"
}

dependencies {
    implementation(projects.shared)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.websockets)
    runtimeOnly(libs.logback)

    testImplementation(libs.ktor.client.cio)
}
