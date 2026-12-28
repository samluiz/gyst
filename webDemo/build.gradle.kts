import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

val sharedCommonMain = rootProject.file("shared/src/commonMain")

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("gyst-demo")
        browser {
            commonWebpackConfig { outputFileName = "gyst-demo.js" }
            testTask { useKarma { useChromeHeadless() } }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain {
            // The demo compiles the real app sources, except for:
            // - the SQLite adapters, because SQLDelight 2.0.2 publishes no wasmJs artifact;
            // - the integration screens, which AppOnlyScreens.kt replaces.
            kotlin.srcDir(sharedCommonMain.resolve("kotlin"))
            kotlin.exclude(
                "com/samluiz/gyst/data/repository/Sql*.kt",
                "com/samluiz/gyst/data/repository/DatabaseRuntimeController.kt",
                "com/samluiz/gyst/di/KoinSetup.kt",
                "com/samluiz/gyst/app/ui/screens/Advisor*.kt",
                "com/samluiz/gyst/app/ui/screens/AutomaticTransactionDetectionScreens.kt",
                "com/samluiz/gyst/app/ui/screens/ImageImportScreen.kt",
                "com/samluiz/gyst/app/ui/screens/OpenFinanceScreen.kt",
                "com/samluiz/gyst/app/ui/screens/StatementImportScreen.kt",
            )
            dependencies {
                implementation(libs.compose.runtime)
                implementation(libs.compose.foundation)
                implementation(libs.compose.material3)
                implementation(libs.compose.material.icons.extended)
                implementation(libs.compose.ui)
                implementation(libs.compose.components.resources)
                implementation(libs.androidx.lifecycle.runtime.compose)
                implementation(libs.androidx.lifecycle.viewmodel.compose)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.datetime)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.koin.core)
                implementation(libs.koin.compose)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.serialization.kotlinx.json)
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

compose.resources {
    packageOfResClass = "gyst.shared.generated.resources"
    generateResClass = always
    customDirectory(
        sourceSetName = "commonMain",
        directoryProvider = provider { layout.projectDirectory.dir(sharedCommonMain.resolve("composeResources").path) },
    )
}

// Compose 1.10.0 stops updating its accessibility tree on the web after the first tab switch; 1.11 fixed it.
// Only this module moves ahead: the app stays on the version in libs.versions.toml.
val composeWebVersion = "1.11.1"
val skikoWebVersion = "0.144.6"
val composeWebGroups = listOf("animation", "foundation", "runtime", "ui").map { "org.jetbrains.compose.$it" }

configurations.configureEach {
    resolutionStrategy.eachDependency {
        when {
            // Ktor and Compose ask for a newer stdlib than the project's compiler, which Kotlin/Wasm refuses to link.
            requested.group == "org.jetbrains.kotlin" && requested.name.startsWith("kotlin-stdlib") ->
                useVersion(libs.versions.kotlin.get())
            requested.group in composeWebGroups -> useVersion(composeWebVersion)
            // The Compose plugin would otherwise ship the runtime of its own version next to newer bindings.
            requested.group == "org.jetbrains.skiko" -> useVersion(skikoWebVersion)
        }
    }
}

// Refreshes the committed static files that GitHub Pages serves at /demo/.
tasks.register<Sync>("publishDemo") {
    group = "distribution"
    description = "Builds the browser demo and copies it to docs/demo."
    from(tasks.named("wasmJsBrowserDistribution"))
    into(rootProject.layout.projectDirectory.dir("docs/demo"))
    // Source maps, and a font family that no screen uses.
    exclude("**/*.map", "**/Openspace*.otf")
    includeEmptyDirs = false
    // The toolchain embeds absolute source paths. Same length, so offsets inside the wasm file stay valid.
    val localPath = rootDir.path
    val published = destinationDir
    doLast {
        published.walk().filter { it.extension == "js" || it.extension == "wasm" }.forEach { file ->
            val text = file.readText(Charsets.ISO_8859_1)
            if (localPath in text) {
                file.writeText(text.replace(localPath, "/gyst".padEnd(localPath.length, '_')), Charsets.ISO_8859_1)
            }
        }
    }
}
