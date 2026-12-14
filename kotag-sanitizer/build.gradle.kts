plugins {
    kotlin("multiplatform")
}

kotlin {
    sourceSets.commonMain.dependencies {
        implementation(project(":"))
    }
}

tasks.register<JavaExec>("sanitizerStress") {
    group = "verification"
    description = "Verify policy invariants on malformed generated fragments"
    dependsOn("jvmTestClasses")
    classpath = tasks.named<Test>("jvmTest").get().classpath
    mainClass.set("io.heapy.kotag.sanitizer.SanitizerStressKt")
    maxHeapSize = "256m"
    args(providers.gradleProperty("stressCases").getOrElse("1000000"))
}
