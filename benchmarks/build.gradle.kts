plugins {
    kotlin("multiplatform")
}

val prepareBenchmarkPages = tasks.register<Exec>("prepareBenchmarkPages") {
    inputs.file("fetch-inputs.py")
    outputs.dir(layout.buildDirectory.dir("generated/pages"))
    commandLine("python3", "fetch-inputs.py")
}

kotlin {
    jvm()
    js {
        nodejs()
        binaries.executable()
    }
    wasmJs {
        nodejs()
        binaries.executable()
    }
    macosArm64 { binaries.executable { entryPoint = "io.heapy.kotag.benchmarks.main" } }
    linuxX64 { binaries.executable { entryPoint = "io.heapy.kotag.benchmarks.main" } }

    sourceSets.commonMain {
        kotlin.srcDir(prepareBenchmarkPages)
        dependencies {
            implementation(project(":"))
            implementation("com.fleeksoft.ksoup:ksoup:0.2.6")
        }
    }
}
