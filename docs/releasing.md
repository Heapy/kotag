# Releasing Kotag to Maven Central

The parser and sanitizer share the version in [gradle.properties](../gradle.properties).
The release build uses Kotlin 2.5.0's [Kotlin Archive format](https://kotlinlang.org/docs/multiplatform/multiplatform-publish-lib-setup.html#publication-format).
Each archive contains common metadata and 14 non-JVM targets. Gradle selects the
JVM JAR through module metadata. Maven and Java consumers can use the JVM coordinates directly.

| Multiplatform module | JVM module |
| --- | --- |
| `io.heapy.kotag:kotag` | `io.heapy.kotag:kotag-jvm` |
| `io.heapy.kotag:kotag-sanitizer` | `io.heapy.kotag:kotag-sanitizer-jvm` |

## Stage and test

Build from a clean checkout on an Apple Silicon Mac with Xcode and JDK 17 or newer.
The host must be able to compile every target in each archive. The ordinary build
and [local bundle](install.md) use the version with a `-local` suffix.

```sh
./gradlew -PcentralDistribution -Pconformance -Pcoverage verifyJvmCoverage
./gradlew -PcentralDistribution stageCentral
```

Use `build/central-distribution/maven` as a file repository in an independent
Kotlin 2.5.0 project. Test the parser and sanitizer using the release version,
including JVM and non-JVM targets. See the [verification guide](testing.md)
for the platform tests and the prerequisites for the conformance suites.

## Sign and publish

Use the full fingerprint of the [publishing key](https://central.sonatype.org/publish/requirements/gpg/).
Unlock the key in your local GPG agent. Gradle delegates signing to GnuPG.
The publishing key and Central Portal credentials stay outside the project.

```sh
./gradlew -PcentralDistribution -Psigning.gnupg.keyName="$FINGERPRINT" verifyCentralBundle
```

This builds the four publications with sources, Dokka API documentation and
metadata. The [verifier](../tools/verify-central.py) uses Python 3 and GnuPG to
check the ZIP layout, every signature and checksum, both target lists and the
license files. All Gradle publishing tasks write to local storage.

Submit `build/distributions/kotag-<version>-central.zip` to the
[Central Portal](https://central.sonatype.com/publishing/deployments).
The upload ZIP contains the signed Maven repository paths. Keep the two
`.kar.xz` artifacts compressed. After validation, confirm the four coordinates,
publish and check that all four resolve from Maven Central in a fresh consumer.
