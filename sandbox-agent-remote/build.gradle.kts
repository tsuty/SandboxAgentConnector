import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask

// Sandbox Agent Remote: the companion plugin that lets a phone on the same LAN operate the chats of
// Sandbox Agent Connector through its remote control API (docs/development/REMOTE_COMPANION.md).
// The versions of Kotlin and of the IntelliJ Platform Gradle Plugin come from the root project.
plugins {
    kotlin("jvm")
    id("org.jetbrains.intellij.platform")
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("remotePluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        create(
            providers.gradleProperty("platformType"),
            providers.gradleProperty("platformVersion"),
        )
        // Sandbox Agent Connector of the same commit: compiled against, and installed next to this
        // plugin by `runIde` and the tests.
        localPlugin(project(":"))
        // Required by Sandbox Agent Connector, so it has to be there for it to load.
        bundledPlugin("org.intellij.plugins.markdown")
        bundledPlugin("com.intellij.modules.jcef")
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
        // `@TestApplication`: a test that loads both plugins into an application (PluginLoadTest).
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.JUnit5)
        pluginVerifier()
    }

    // JSON of the HTTP API, the same library and version as Sandbox Agent Connector bundles.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0") {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
    }
    // The QR code of the pairing (MIT, a few classes, no dependencies).
    implementation("io.nayuki:qrcodegen:1.8.0")

    testImplementation(kotlin("test"))
    // The JUnit 5 test framework of the platform (`@TestApplication`) needs Jupiter 5.12 or later;
    // kotlin("test") alone brings an older one.
    testImplementation(platform("org.junit:junit-bom:5.14.5"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // See the root project: the platform's JUnit 5 session listener needs JUnit 4's `TestCase`.
    testRuntimeOnly("junit:junit:4.13.2")
}

kotlin {
    jvmToolchain(providers.gradleProperty("javaVersion").get().toInt())
    compilerOptions {
        // As in the root project: the Kotlin stdlib comes from the IDE at runtime.
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_3)
        // No compatibility stubs for the default methods of platform interfaces: without this the
        // class of the status bar widget overrides StatusBarWidget's deprecated
        // getPresentation(PlatformType) with a stub, which the plugin verifier reports.
        jvmDefault.set(org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode.NO_COMPATIBILITY)
    }
}

intellijPlatform {
    // Names the ZIP like the one of the root project (`SandboxAgentRemote-<version>.zip`).
    projectName = "SandboxAgentRemote"

    pluginConfiguration {
        name = providers.gradleProperty("remotePluginName")
        version = providers.gradleProperty("remotePluginVersion")
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = provider { null }
        }
    }

    pluginVerification {
        failureLevel = listOf(
            VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS,
            VerifyPluginTask.FailureLevel.OVERRIDE_ONLY_API_USAGES,
            VerifyPluginTask.FailureLevel.INTERNAL_API_USAGES,
        )
        // The verifier resolves dependencies from the Marketplace only, so it cannot find Sandbox
        // Agent Connector of this commit (reported as a missing dependency, which does not fail the
        // task). Its remote control API, the only part of it used here, is taken as external; that
        // this plugin fits it is covered by compiling against it (localPlugin) and by PluginLoadTest.
        // No trailing dot: the verifier matches the prefix against package names.
        externalPrefixes = listOf("com.tsuty.sandboxagent.remote")
        // The same IDEs as Sandbox Agent Connector, which this plugin cannot run without.
        ides {
            create("IU", "2026.1.5.3")
            create("IU", "2026.3.2")
        }
    }
}

tasks.test {
    useJUnitPlatform()
}

tasks.runIde {
    systemProperty("idea.is.internal", "true")
    // The same data directory as `runIde` of the root project.
    systemProperty("sandboxAgent.dataDir", rootProject.layout.buildDirectory.dir("sandbox-agent-data").get().asFile.path)
}
