import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import java.time.Duration

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.ktlint) apply false
}

subprojects {
    group = "io.github.luka380.peermarket"
    version = "2.0.0"

    apply(plugin = "org.jetbrains.kotlin.jvm")
    apply(plugin = "org.jlleitschuh.gradle.ktlint")

    configure<KotlinJvmProjectExtension> {
        jvmToolchain(21)
        compilerOptions { allWarningsAsErrors.set(true) }
    }
    configure<KtlintExtension> { version.set(rootProject.libs.versions.ktlint.asProvider()) }

    dependencies { "testImplementation"(kotlin("test")) }
    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // A test that hangs has to fail. The long tests in the server module set their own limits.
        systemProperty("junit.jupiter.execution.timeout.testable.method.default", "5 m")
        timeout = Duration.ofMinutes(20)
        testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    }
}
