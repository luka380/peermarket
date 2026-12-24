import java.time.Duration

plugins {
    alias(libs.plugins.kotlin.serialization)
    application
}

application {
    mainClass = "io.github.luka380.peermarket.node.MainKt"
    applicationName = "peermarket"
}

dependencies {
    implementation(projects.shared)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.client.cio)
    implementation(libs.jmdns)
    runtimeOnly(libs.logback)

    testImplementation(libs.coroutines.test)
    testImplementation(libs.logback)
}

/** Tests that take many minutes and print what they measure. They are run on their own, see the README. */
fun registerLongTest(name: String, testClass: String, about: String, settings: Test.() -> Unit) =
    tasks.register<Test>(name) {
        description = about
        group = "verification"
        testClassesDirs = sourceSets.test.get().output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        filter { includeTestsMatching("*.$testClass") }
        testLogging { showStandardStreams = true }
        outputs.upToDateWhen { false }
        systemProperty("junit.jupiter.execution.timeout.testable.method.default", "24 h")
        timeout = Duration.ofHours(24)
        settings()
    }

registerLongTest("chaos", "ChaosTest", "Random operations and failures: -Pruns=200 -Pfirst=1 -Psteps=60, or -Pseed=7") {
    val property = { name: String, default: String? -> providers.gradleProperty(name).orNull ?: default }
    systemProperty("chaos.runs", property("runs", "200")!!)
    for (name in listOf("first", "steps", "seed")) property(name, null)?.let { systemProperty("chaos.$name", it) }
}

registerLongTest("measureHops", "TopologyTest", "Measures hops and neighbours of networks with up to 256 nodes") {
    systemProperty("topology.largest", "256")
}
