import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.jvm.tasks.Jar
import org.gradle.plugins.signing.SigningExtension
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.KotlinPublicationFormat

plugins {
    kotlin("multiplatform") version "2.5.0"
    id("org.jetbrains.dokka") version "2.3.1" apply false
}

val libraries = listOf(project, project(":kotag-sanitizer"))
val localDistribution = providers.gradleProperty("localDistribution").isPresent
val centralDistribution = providers.gradleProperty("centralDistribution").isPresent
require(!localDistribution || !centralDistribution) { "Select either localDistribution or centralDistribution." }
val releaseVersion = version.toString()
val bundle = layout.buildDirectory.dir(if (centralDistribution) "central-distribution/maven" else "local-distribution/maven")
val licenseFiles = files("LICENSE", "NOTICE")
val repositoryUrl = "https://github.com/Heapy/kotag"
val signingKey = providers.gradleProperty("signing.gnupg.keyName")

description = "Kotlin Multiplatform HTML parser with CSS selectors, streaming and source editing."
project(":kotag-sanitizer").description = "Kotlin Multiplatform HTML fragment sanitizer built on Kotag."

configure(libraries) {
    apply(plugin = "org.jetbrains.kotlin.multiplatform")
    if (!centralDistribution) version = "$releaseVersion-local"
    val libraryName = name
    val libraryDescription = description

    tasks.withType<JavaCompile>().configureEach {
        options.release.set(8)
        options.encoding = "UTF-8"
        options.compilerArgs.add("-Xlint:-options")
    }

    // Kotlin uses Gradle's base Jar type for sources and metadata, and Zip for native KLIBs.
    tasks.withType<Zip>().configureEach {
        if (this is Jar || name.endsWith("Klib")) {
            from(licenseFiles) { into("META-INF") }
        }
    }

    // Both repositories are local. Central accepts a signed ZIP of Maven paths.
    if (localDistribution || centralDistribution) {
        apply(plugin = "maven-publish")
        val documentation = if (centralDistribution) {
            apply(plugin = "org.jetbrains.dokka")
            // Each publication signs its own file. Sharing the JAR would also share its .asc output.
            listOf("kotlinMultiplatform", "jvm").associateWith { publication ->
                tasks.register<Jar>("${publication}JavadocJar") {
                    if (publication == "jvm") archiveAppendix.set("jvm")
                    archiveClassifier.set("javadoc")
                    from(tasks.named("dokkaGeneratePublicationHtml"))
                }
            }
        } else emptyMap()
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                if (centralDistribution) artifact(documentation.getValue(name))
                pom {
                    name.set(libraryName)
                    description.set(libraryDescription)
                    url.set(repositoryUrl)
                    licenses {
                        license {
                            name.set("Apache License, Version 2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        }
                    }
                    developers {
                        developer {
                            id.set("IRus")
                            name.set("Ruslan Ibrahimau")
                            url.set("https://github.com/IRus")
                        }
                    }
                    scm {
                        connection.set("scm:git:$repositoryUrl.git")
                        developerConnection.set("scm:git:ssh://git@github.com/Heapy/kotag.git")
                        url.set(repositoryUrl)
                    }
                }
            }
            repositories.maven {
                name = "bundle"
                url = bundle.get().asFile.toURI()
            }
        }
        if (centralDistribution && signingKey.isPresent) {
            apply(plugin = "signing")
            val publications = extensions.getByType<PublishingExtension>().publications
            extensions.configure<SigningExtension> {
                useGpgCmd()
                sign(publications)
            }
        }
    }

    extensions.configure<KotlinMultiplatformExtension> {
        explicitApi()
        if (centralDistribution) {
            @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
            publishing { publicationFormat.set(KotlinPublicationFormat.KOTLIN_ARCHIVE) }
            // Keep the build machine's absolute checkout path out of published KLIBs.
            targets.configureEach {
                if (platformType != KotlinPlatformType.jvm && platformType != KotlinPlatformType.common) {
                    compilations.named("main") {
                        compileTaskProvider.configure {
                            compilerOptions.freeCompilerArgs.add("-Xklib-relative-path-base=$rootDir")
                        }
                    }
                }
            }
        }

        jvm {
            // Keep Kotlin's internal method names identical in local, benchmark and bundled builds.
            compilations.getByName("main").compileTaskProvider.configure {
                compilerOptions.moduleName.set(libraryName)
            }
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_1_8)
                // Prevent the build JDK's newer collection methods leaking into older bytecode.
                freeCompilerArgs.add("-Xjdk-release=8")
            }
        }
        js { nodejs() }
        wasmJs { nodejs() }
        @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
        wasmWasi { wasmtime() }
        macosArm64()
        iosArm64()
        iosSimulatorArm64()
        tvosArm64()
        tvosSimulatorArm64()
        watchosArm64()
        watchosDeviceArm64()
        watchosSimulatorArm64()
        linuxX64()
        linuxArm64()
        mingwX64()

        sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
    }

    // Opt in so ordinary builds and benchmarks do not use a coverage agent.
    if (providers.gradleProperty("coverage").isPresent) {
        apply(plugin = "jacoco")
        extensions.configure<JacocoPluginExtension> { toolVersion = "0.8.16" }
        val report = tasks.register<JacocoReport>("jvmCoverage") {
            group = "verification"
            description = "Measure common and JVM code exercised by jvmTest"
            val tests = tasks.named<Test>("jvmTest")
            dependsOn(tests)
            executionData(tests.get())
            classDirectories.from(layout.buildDirectory.dir("classes/kotlin/jvm/main"))
            sourceDirectories.from("src/commonMain/kotlin", "src/jvmMain/kotlin")
            reports {
                html.required.set(true)
                xml.required.set(true)
            }
        }
        if (providers.gradleProperty("conformance").isPresent) {
            tasks.register<JacocoCoverageVerification>("verifyJvmCoverage") {
                group = "verification"
                description = "Check JVM line and branch coverage with the upstream suites enabled"
                dependsOn(report)
                executionData(report.get().executionData)
                classDirectories.from(report.get().classDirectories)
                violationRules {
                    rule {
                        limit {
                            counter = "LINE"
                            minimum = "0.99".toBigDecimal()
                        }
                        limit {
                            counter = "BRANCH"
                            minimum = "0.94".toBigDecimal()
                        }
                    }
                }
            }
        }
    }

    // Collect the same compiled classes and dependencies for an optional D8 / ART check.
    // No Android SDK, emulator or Android Gradle plugin is needed to build the library.
    tasks.register<Sync>("prepareAndroidTests") {
        group = "verification"
        description = "Stage the JVM test classpath for D8 under build/android-inputs"
        val tests = tasks.named<Test>("jvmTest")
        dependsOn(tests)
        from(tests.map { it.classpath }) { include("*.jar", "**/*.class") }
        into(layout.buildDirectory.dir("android-inputs"))
    }
}

if (centralDistribution) {
    val stageCentral = tasks.register("stageCentral") {
        group = "distribution"
        description = "Stage Kotag's Kotlin Archives and JVM publications in a local Maven repository"
        dependsOn(libraries.map { it.tasks.named("publishAllPublicationsToBundleRepository") })
    }
    val centralBundle = tasks.register<Zip>("centralBundle") {
        group = "distribution"
        description = "Package the signed Maven Central deployment for the Central Portal"
        dependsOn(stageCentral)
        inputs.property("publishingKey", signingKey.orElse(""))
        archiveFileName.set("kotag-$releaseVersion-central.zip")
        destinationDirectory.set(layout.buildDirectory.dir("distributions"))
        from(bundle) {
            for (library in libraries) {
                include("io/heapy/kotag/${library.name}/$releaseVersion/*")
                include("io/heapy/kotag/${library.name}-jvm/$releaseVersion/*")
            }
        }
        doFirst {
            require(!signingKey.orNull.isNullOrBlank()) { "Set -Psigning.gnupg.keyName to the publishing key fingerprint." }
        }
    }
    tasks.register<Exec>("verifyCentralBundle") {
        group = "verification"
        description = "Verify signed artifacts, checksums and KAR targets in the Central Portal ZIP"
        dependsOn(centralBundle)
        commandLine("python3", "tools/verify-central.py", signingKey.getOrElse(""))
    }
}

if (localDistribution) {
    tasks.register<Zip>("localRepositoryZip") {
        group = "distribution"
        description = "Package the KMP modules in a local Maven repository under build/distributions"
        dependsOn(libraries.map { it.tasks.named("publishAllPublicationsToBundleRepository") })
        archiveFileName.set("kotag-maven.zip")
        destinationDirectory.set(layout.buildDirectory.dir("distributions"))
        from(bundle) {
            include("io/heapy/kotag/**")
            into("maven")
        }
        from(licenseFiles)
        from("docs/install.md") { rename { "README.md" } }
        from("docs/sanitizer.md") {
            filteringCharset = "UTF-8"
            filter { line: String -> line.replace("(install.md)", "(README.md)") }
        }
    }
}

tasks.register<Zip>("sourceZip") {
    group = "distribution"
    description = "Package the build, library sources, tests, documentation and benchmarks"
    // Include the final lockfiles in combined builds, without requiring Node for sourceZip alone.
    mustRunAfter("kotlinStoreYarnLock", "kotlinWasmStoreYarnLock")
    archiveFileName.set("kotag-source.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    into("kotag") {
        from(licenseFiles)
        from("README.md", "build.gradle.kts", "settings.gradle.kts", "gradle.properties",
            "gradlew.bat")
        // Gradle file trees omit .gitignore by default. Stage its text under a neutral name.
        val ignore = providers.fileContents(layout.projectDirectory.file(".gitignore")).asText
        from(resources.text.fromString(ignore.get()).asFile("UTF-8")) { rename { ".gitignore" } }
        from("gradlew") { filePermissions { unix("rwxr-xr-x") } }
        from(projectDir) {
            include("gradle/wrapper/*", "kotlin-js-store/**/yarn.lock", "src/**/*.kt", "src/**/*.java",
                "docs/*.md", "tools/*.py", "tools/*.cjs", "tools/*.lock", "benchmarks/*.py",
                "benchmarks/*.html", "benchmarks/results/*.csv", "benchmarks/**/build.gradle.kts",
                "benchmarks/src/**/*.kt", "benchmarks/jmh/src/**/*.java",
                "kotag-sanitizer/build.gradle.kts", "kotag-sanitizer/src/**")
            exclude("**/build/**")
        }
    }
}

// No GitHub access or JSON library is required for the normal test suite.
val prepareConformance = tasks.register<Exec>("prepareConformance") {
    inputs.files("tools/fetch-conformance.py", "tools/fixture_data.py", "tools/conformance.lock")
    outputs.dir(layout.buildDirectory.dir("conformance/generated"))
    commandLine("python3", "tools/fetch-conformance.py")
}

val prepareSanitizerCases = tasks.register<Exec>("prepareSanitizerCases") {
    dependsOn(prepareConformance)
    inputs.files("tools/fetch-sanitizer-cases.py", "tools/fixture_data.py", "tools/conformance.lock", "tools/sanitizer.lock")
    outputs.dir(layout.buildDirectory.dir("sanitizer-cases/sanitizer"))
    commandLine("python3", "tools/fetch-sanitizer-cases.py")
}

if (providers.gradleProperty("conformance").isPresent) {
    val destination = layout.buildDirectory.file("browser-check/sanitizer.tsv")
    project(":kotag-sanitizer") {
        extensions.configure<KotlinMultiplatformExtension> {
            sourceSets.commonTest {
                kotlin.srcDir("src/conformanceTest/kotlin")
                kotlin.srcDir(prepareSanitizerCases)
            }
            sourceSets.jvmTest { kotlin.srcDir("src/conformanceJvmTest/kotlin") }
        }
        tasks.register<JavaExec>("exportSanitizerCases") {
            group = "verification"
            description = "Export filtered fragments for independent browser checks"
            dependsOn("jvmTest")
            classpath = tasks.named<Test>("jvmTest").get().classpath
            mainClass.set("io.heapy.kotag.sanitizer.fixtures.BrowserCasesKt")
            outputs.file(destination)
            args(destination.get().asFile)
        }
    }
}

kotlin.sourceSets.commonTest {
    if (providers.gradleProperty("conformance").isPresent) {
        kotlin.srcDir("src/conformanceTest/kotlin")
        kotlin.srcDir(prepareConformance)
        dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
        }
    }
}

// Keep the default multiplatform suite small. Reuse its deterministic generator for longer JVM checks.
tasks.register<JavaExec>("jvmStress") {
    group = "verification"
    description = "Compare regular, chunked and source-aware parsing on generated malformed HTML"
    dependsOn("jvmTestClasses")
    classpath = tasks.named<Test>("jvmTest").get().classpath
    mainClass.set("io.heapy.kotag.ParserStressKt")
    maxHeapSize = "512m"
    args(providers.gradleProperty("stressCases").getOrElse("1000000"))
}

tasks.register<JavaExec>("jvmStreamStress") {
    group = "verification"
    description = "Scan a generated UTF-8 stream larger than a single string with a 32 MiB heap"
    dependsOn("jvmTestClasses")
    classpath = tasks.named<Test>("jvmTest").get().classpath
    mainClass.set("io.heapy.kotag.StreamStress")
    maxHeapSize = "32m"
    args(providers.gradleProperty("streamMiB").getOrElse("3072"))
}
