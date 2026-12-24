plugins {
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(libs.serialization.json)
    api(libs.coroutines.core)
    api(libs.ktor.client.core)
    api(libs.ktor.client.websockets)
    implementation(libs.ktor.client.cio)
}
