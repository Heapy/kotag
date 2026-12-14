# Using Kotag in another project

The local distribution is a Maven repository with two multiplatform libraries, Gradle module metadata and the target artifacts built by the packaging host. Both use Heapy’s `io.heapy.kotag` group. Version `0.1.0-local` is available only in the bundle. You do not need to publish anything to a server or write to your global Maven cache.

| Dependency for common Kotlin | Use | JVM minimum |
| --- | --- | --- |
| `io.heapy.kotag:kotag:0.1.0-local` | HTML parsing, source edits and queries | Java 8 |
| `io.heapy.kotag:kotag-sanitizer:0.1.0-local` | Filter standalone HTML fragments | Java 8 |

The sanitizer pulls in the parser at runtime. Declare the parser directly if you use its API. The parser has no dependency on the sanitizer or on Kotmark.

## Add the repository

Unzip `kotag-maven.zip` under `vendor/kotag` in your application, keeping `maven`, `LICENSE` and `NOTICE` together. If building the bundle from source, run `./gradlew -PlocalDistribution localRepositoryZip` on a host that supports your targets. It writes the ZIP to `build/distributions`.

In the application's `settings.gradle.kts`, add the following repository to your existing dependency repositories. Keep Maven Central for the Kotlin standard library.

```kotlin
dependencyResolutionManagement {
    repositories {
        maven {
            url = uri("vendor/kotag/maven")
            content { includeGroup("io.heapy.kotag") }
        }
        mavenCentral()
    }
}
```

## Kotlin Multiplatform

In `build.gradle.kts`, add the root module in `commonMain`. [Kotlin's publication metadata](https://kotlinlang.org/docs/multiplatform/multiplatform-publish-lib-setup.html) selects the variant for each platform. Use a compatible Kotlin toolchain. This bundle was built with Kotlin 2.5.0.

```kotlin
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("io.heapy.kotag:kotag:0.1.0-local")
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
    implementation("io.heapy.kotag:kotag-jvm:0.1.0-local")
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

For the sanitizer use `io.heapy.kotag:kotag-sanitizer-jvm:0.1.0-local`. Gradle and Maven resolve its runtime dependencies. A manual classpath also needs the parser and `org.jetbrains.kotlin:kotlin-stdlib:2.5.0`.

## Filtering a Markdown document

If your project already uses [Kotmark](https://github.com/Heapy/kotmark), use [the renderer example](sanitizer.md#using-kotmark) with `kotag-sanitizer`. The optional Kotmark extension is maintained in Kotmark and awaits a published Kotag version.

## Replacing a local bundle

This is a local development version. When replacing the files at the same coordinates, use `--refresh-dependencies` on the next consumer build if necessary.

## License

Kotag and its sanitizer use the Apache License 2.0. Keep the included `LICENSE` and `NOTICE` files with the library. The notice contains the WHATWG attribution and redistribution terms.
