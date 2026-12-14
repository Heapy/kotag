# Using Kotag in another project

The [parser](https://central.sonatype.com/artifact/io.heapy.kotag/kotag/0.1.0) and [sanitizer](https://central.sonatype.com/artifact/io.heapy.kotag/kotag-sanitizer/0.1.0) are on Maven Central. For development builds, see [Using the local bundle](#using-the-local-bundle).

| Dependency for common Kotlin | Use | JVM minimum |
| --- | --- | --- |
| `io.heapy.kotag:kotag:0.1.0` | HTML parsing, source edits and queries | Java 8 |
| `io.heapy.kotag:kotag-sanitizer:0.1.0` | Filter standalone HTML fragments | Java 8 |

The sanitizer pulls in the parser at runtime. Declare the parser directly if you use its API. The parser has no dependency on the sanitizer or on Kotmark.

## Kotlin Multiplatform

Include Maven Central in your project's `settings.gradle.kts`.

```kotlin
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
```

In `build.gradle.kts`, add the root module in `commonMain`. Kotlin 2.5.0 selects the JVM JAR or extracts the appropriate JS, Wasm or Native library from the [Kotlin Archive](https://kotlinlang.org/docs/multiplatform/multiplatform-publish-lib-setup.html#publication-format). Use the same coordinates on all targets.

```kotlin
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("io.heapy.kotag:kotag:0.1.0")
    }
}
```

You can then parse documents from common Kotlin.

```kotlin
import io.heapy.kotag.HtmlParser

fun links(html: String): List<String> =
    HtmlParser.parse(html).select("a[href]").mapNotNull { it["href"] }.toList()
```

## JVM only

A Kotlin/JVM or Java application can request the JVM artifact directly.

```kotlin
dependencies {
    implementation("io.heapy.kotag:kotag-jvm:0.1.0")
}
```

```java
import io.heapy.kotag.HtmlDocument;
import io.heapy.kotag.HtmlElement;
import io.heapy.kotag.HtmlParser;

class Links {
    static String first(String html) {
        HtmlDocument doc = HtmlParser.INSTANCE.parse(html);
        HtmlElement link = doc.querySelector("a[href]");
        return link == null ? null : link.get("href");
    }
}
```

For the sanitizer use `io.heapy.kotag:kotag-sanitizer-jvm:0.1.0`. Gradle and Maven resolve its runtime dependencies. A manual classpath also needs the parser and `org.jetbrains.kotlin:kotlin-stdlib:2.5.0`.

## Filtering a Markdown document

If your project already uses [Kotmark](https://github.com/Heapy/kotmark), use [the renderer example](sanitizer.md#using-kotmark) with `kotag-sanitizer`.

## Using the local bundle

Run `./gradlew -PlocalDistribution localRepositoryZip` on a host that supports your targets. Unzip `build/distributions/kotag-maven.zip` under `vendor/kotag` in your application, keeping `maven`, `LICENSE` and `NOTICE` together. The bundle contains separate target publications.

Add the local repository to `dependencyResolutionManagement.repositories` in `settings.gradle.kts` and keep `mavenCentral()` for the Kotlin standard library.

```kotlin
maven {
    url = uri("vendor/kotag/maven")
    content { includeGroup("io.heapy.kotag") }
}
```

Use `0.1.0-local` in place of `0.1.0` for Kotag dependencies. When replacing the files at the same coordinates, use `--refresh-dependencies` on the next consumer build if necessary.

## License

Kotag and its sanitizer use the Apache License 2.0. Keep the included `LICENSE` and `NOTICE` files with the library. The notice contains the WHATWG attribution and redistribution terms.
