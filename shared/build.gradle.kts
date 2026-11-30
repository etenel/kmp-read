import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinCocoapods)
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.sqldelight)
}

val sourceLibraryDirectory = layout.buildDirectory.dir("generated/sourceLibraries")
val generateSourceLibraries = tasks.register("generateSourceLibraries") {
    val openCc = project.file("reader/vendor/opencc-1.4.2.js")
    inputs.file(openCc)
    val generatedDirectory = sourceLibraryDirectory.get().asFile
    outputs.dir(generatedDirectory)
    doLast {
        val bytes = openCc.readBytes()
        val compressed = ByteArrayOutputStream().also { buffer ->
            DeflaterOutputStream(buffer, Deflater(9, true)).use { it.write(bytes) }
        }.toByteArray()
        val chunks = Base64.getEncoder().encodeToString(compressed).chunked(16_000)
        val file = generatedDirectory.resolve("com/compose/read/source/SourceLibraries.kt")
        file.parentFile.mkdirs()
        file.writeText("""
            package com.compose.read.source
            import io.ktor.util.decodeBase64Bytes
            internal val sourceOpenCcScript: String by lazy {
                val data = listOf(${chunks.joinToString(",") { "\"$it\"" }}).joinToString("")
                com.compose.read.imports.inflateEpub(data.decodeBase64Bytes(), ${bytes.size}).decodeToString()
            }
        """.trimIndent())
    }
}
tasks.matching { it.name.startsWith("compile") && it.name.contains("Kotlin") }.configureEach { dependsOn(generateSourceLibraries) }

kotlin {
    androidTarget {
        compilations.all {
            compileTaskProvider.configure {
                compilerOptions {
                    jvmTarget.set(JvmTarget.JVM_1_8)
                }
            }
        }
    }
    iosX64()
    iosArm64()
    iosSimulatorArm64()

    cocoapods {
        summary = "Some description for the Shared Module"
        homepage = "Link to the Shared Module homepage"
        version = "1.0"
        ios.deploymentTarget = "16.0"
        // SQLDelight 的静态 framework 需要宿主应用链接系统 SQLite。
        extraSpecAttributes["libraries"] = "'c++', 'sqlite3', 'xml2'"
        podfile = project.file("../iosApp/Podfile")
        framework {
            baseName = "shared"
            isStatic = true
        }
    }

    targets.withType<KotlinNativeTarget>().configureEach {
        val nativeName = name
        val sdkName = if (konanTarget.name == "ios_arm64") "iphoneos" else "iphonesimulator"
        val clangTarget = when (konanTarget.name) {
            "ios_arm64" -> "arm64-apple-ios16.0"
            "ios_x64" -> "x86_64-apple-ios16.0-simulator"
            else -> "arm64-apple-ios16.0-simulator"
        }
        val quickJsOutput = layout.buildDirectory.dir("quickjs/$nativeName")
        val compileQuickJs = tasks.register<Exec>("compileQuickJs${nativeName.replaceFirstChar(Char::uppercase)}") {
            inputs.dir("src/nativeInterop/quickjs")
            inputs.dir("src/nativeInterop/sourceQuickJs")
            outputs.file(quickJsOutput.map { it.file("libreaderquickjs.a") })
            commandLine("sh", project.file("src/nativeInterop/sourceQuickJs/build.sh"), sdkName, clangTarget,
                quickJsOutput.get().asFile.absolutePath)
        }
        compilations.getByName("main").cinterops.create("sourceQuickJs") {
            defFile(project.file("src/nativeInterop/cinterop/sourceQuickJs.def"))
            includeDirs(project.file("src/nativeInterop/sourceQuickJs"))
            extraOpts("-libraryPath", quickJsOutput.get().asFile.absolutePath)
            tasks.named(interopProcessingTaskName).configure { dependsOn(compileQuickJs) }
        }
        val networkOutput = layout.buildDirectory.dir("sourceNetwork/$nativeName")
        val compileNetwork = tasks.register<Exec>("compileSourceNetwork${nativeName.replaceFirstChar(Char::uppercase)}") {
            inputs.dir("src/nativeInterop/sourceNetwork")
            outputs.file(networkOutput.map { it.file("libreadernetwork.a") })
            commandLine("sh", project.file("src/nativeInterop/sourceNetwork/build.sh"), sdkName, clangTarget,
                networkOutput.get().asFile.absolutePath)
        }
        compilations.getByName("main").cinterops.create("sourceNetwork") {
            defFile(project.file("src/nativeInterop/cinterop/sourceNetwork.def"))
            includeDirs(project.file("src/nativeInterop/sourceNetwork"))
            extraOpts("-libraryPath", networkOutput.get().asFile.absolutePath)
            tasks.named(interopProcessingTaskName).configure { dependsOn(compileNetwork) }
        }
        compilations.getByName("main").cinterops.create("sourceXml") {
            defFile(project.file("src/nativeInterop/cinterop/sourceXml.def"))
            if (System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) {
                val sdkPath = providers.exec { commandLine("xcrun", "--sdk", sdkName, "--show-sdk-path") }.standardOutput.asText.get().trim()
                compilerOpts("-I$sdkPath/usr/include/libxml2")
            }
        }
    }

    sourceSets {
        commonMain { kotlin.srcDir(sourceLibraryDirectory) }
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            // HttpClient 出现在 LegadoSourceClient 的公开构造签名中，须用 api 暴露给下游（androidApp / iOS）。
            api(libs.ktor.client.core)
            implementation(libs.ksoup)
            implementation(libs.sqldelight.runtime)
            implementation(libs.sqldelight.coroutines.extensions)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
        androidMain.dependencies {
            implementation(libs.androidx.webkit)
            implementation(libs.rhino)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.sqldelight.android.driver)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.sqldelight.native.driver)
        }
        // JVM 内存库驱动仅用于 androidUnitTest（ReaderDatabaseTest 用 JdbcSqliteDriver）。
        getByName("androidUnitTest").dependencies {
            implementation(libs.sqldelight.sqlite.driver)
        }
    }
}

sqldelight {
    databases {
        create("ReaderDatabase") {
            packageName.set("com.compose.read.db")
        }
    }
}

android {
    namespace = "com.compose.read"
    compileSdk = 34
    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies { coreLibraryDesugaring(libs.desugar.jdk.libs) }
