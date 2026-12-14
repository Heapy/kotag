plugins { application }

tasks.withType<JavaCompile>().configureEach { options.release.set(17) }

// Load JOL only in the standalone memory check, outside the JMH classpath.
val jolAgent = configurations.create("jolAgent")

dependencies {
    compileOnly("org.openjdk.jol:jol-core:0.17")
    jolAgent("org.openjdk.jol:jol-cli:0.17:full@jar")
    implementation(project(":"))
    implementation(project(":benchmarks"))
    implementation("org.openjdk.jmh:jmh-core:1.37")
    annotationProcessor("org.openjdk.jmh:jmh-generator-annprocess:1.37")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("ch.digitalfondue.jfiveparse:jfiveparse:2.1.1")
    implementation("nu.validator:htmlparser:1.4.16")
    implementation("com.fleeksoft.ksoup:ksoup-jvm:0.2.6")
    implementation("com.mohamedrejeb.ksoup:ksoup-html-jvm:0.6.0")
}

application { mainClass.set("org.openjdk.jmh.Main") }

tasks.register<JavaExec>("treeFootprints") {
    group = "verification"
    description = "Measure reachable JVM objects in completed document and fragment trees"
    classpath = sourceSets.main.get().runtimeClasspath + jolAgent
    mainClass.set("io.heapy.kotag.benchmarks.TreeFootprints")
    maxHeapSize = "1536m"
    jvmArgs("-XX:+UseG1GC", "-Djol.skipDynamicAttach=true", "-Djol.skipHotspotSAAttach=true")
    doFirst { jvmArgs("-javaagent:" + jolAgent.singleFile.absolutePath) }
    args(project(":benchmarks").layout.buildDirectory.file("results/footprints.csv").get().asFile)
}
