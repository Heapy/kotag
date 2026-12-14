rootProject.name = "kotag"

include(":kotag-sanitizer")

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

if (providers.gradleProperty("benchmarks").isPresent) {
    include(":benchmarks", ":benchmarks:jmh")
}
