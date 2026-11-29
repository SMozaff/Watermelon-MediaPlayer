# Third-Party Software Notices

This repository's project-owned code is proprietary. That status does **not** change
the licenses of third-party components incorporated into the build or application.
Each third-party component remains subject to its own license.

This is a source-level inventory of declared dependencies and known bundled
components, not a complete resolved-dependency SBOM. The Gradle dependency
verification file pins artifact hashes; it does not record license identity.
The repository does not currently contain a committed Rust `Cargo.lock`, and the
Rust dependency declarations are version ranges. Consequently, the exact complete
transitive dependency set and every artifact's license must be regenerated and
reviewed from a clean release build before distribution.

## Declared application and build dependencies

| Component family / coordinate | Use in this repository | License identified from upstream project metadata | Notice / action |
|---|---|---|---|
| AndroidX, Jetpack Compose, Media3, Activity, Lifecycle, Navigation, DataStore, AndroidX test and benchmark artifacts | Android platform APIs, playback, UI, storage, testing | Apache-2.0 | Include `LICENSES/Apache-2.0.txt`; preserve upstream notices in redistributed artifacts |
| Kotlin, Kotlin Gradle plugins, kotlinx.coroutines, kotlinx.serialization | Language/runtime, serialization, asynchronous work | Apache-2.0 | Include `LICENSES/Apache-2.0.txt` |
| Ktor | Subtitle-provider HTTP client and serialization integration | Apache-2.0 | Include `LICENSES/Apache-2.0.txt` |
| Coil 3 | Image loading / video thumbnail integration | Apache-2.0 | Include `LICENSES/Apache-2.0.txt` |
| Lottie Compose | Animation rendering | Apache-2.0 | Include `LICENSES/Apache-2.0.txt` |
| JNA 5.19.1 (`net.java.dev.jna:jna`, Android AAR) | Loads the generated UniFFI Kotlin binding's native library | LGPL-2.1-or-later **or** Apache-2.0; JNA upstream permits either from version 4.0 onward | This project elects the Apache-2.0 option for JNA. Include the Apache license text and retain JNA's notices. Confirm the resolved AAR contains the same licensing choice before release. |
| java-lame 3.98.4 (`com.github.nwaldispuehl:java-lame:v3.98.4`) | Pure-Java MP3 encoder in `media-tools` | LGPL-3.0 | **Release compliance gate.** Include `LICENSES/LGPL-3.0-only.txt`; provide the required prominent notices and source/relinking rights for the exact distributed library and combined application as applicable under LGPL-3.0. Obtain a documented legal/compliance review before distributing an APK. |
| JUnit 4.13.2 | JVM unit tests | EPL-1.0 | Test/build dependency; not expected in the production APK. See [LICENSES/EPL-1.0.txt](LICENSES/EPL-1.0.txt) if test tooling is redistributed. |
| Rust `regex`, `serde`, `serde_json` crates | Native subtitle/synchronization core | MIT OR Apache-2.0 (upstream dual-license model) | Include the applicable MIT and Apache texts and retain crate notices. Include [LICENSES/MIT.txt](LICENSES/MIT.txt) and preserve crate-specific copyright notices. |
| Mozilla UniFFI (`uniffi = "0.29"`; native artifact provenance records 0.29.5) | Generates Rust/Kotlin FFI bindings | MPL-2.0 | Include `LICENSES/MPL-2.0.txt`; preserve MPL notices and make covered source available as required when distributing executable forms. Exact resolved version remains to be locked. |
| Gradle wrapper scripts (`gradlew`, `gradlew.bat`) / Android Gradle Plugin / Kotlin Gradle plugins | Build tooling | Apache-2.0 | The wrapper scripts carry Apache-2.0 SPDX headers. Preserve those headers and include `LICENSES/Apache-2.0.txt`. Build-time components; include license in the source/release compliance bundle where applicable. |

The table groups AndroidX and Kotlin families rather than enumerating every
transitive artifact. The Gradle graph includes additional transitive modules; this
table must not be treated as proof that no other licenses are present.

## Known higher-attention components

### java-lame — LGPL-3.0

The repository's own provenance record identifies the upstream project as
[nwaldispuehl/java-lame](https://github.com/nwaldispuehl/java-lame), release
[v3.98.4](https://github.com/nwaldispuehl/java-lame/releases/tag/v3.98.4), and
records the upstream LGPL-3.0 declaration in
[docs/release/java-lame-provenance.md](docs/release/java-lame-provenance.md).

The encoder is a production application dependency, not merely a test dependency.
A proprietary app may not simply suppress or override LGPL rights. Before
distribution, the release owner must decide and document a compliant LGPL-3.0
distribution path, including the exact corresponding source, required license
texts/notices, and the user's ability to modify and relink/replace the library
under the applicable LGPL terms. The current build packages an AAR/JAR dependency
into an Android application; whether the packaging and installation mechanism
satisfy all applicable LGPL conditions needs a legal/compliance review. If the
requirements cannot be met, replace the encoder with a dependency whose license
and distribution conditions are approved for the product.

### JNA — dual licensed

JNA upstream states that version 4.0 and later may be used under either LGPL-2.1-or-later
or Apache-2.0. This project records the Apache-2.0 election for the JNA dependency.
Upstream source: [java-native-access/jna](https://github.com/java-native-access/jna).

### UniFFI — MPL-2.0

UniFFI is an upstream Mozilla project. MPL-2.0 source-form and executable-form
distribution requirements apply to the covered UniFFI material. Include the
license and retain notices; verify the exact resolved crate and generated-code
licensing treatment in the release SBOM.

## Required release procedure

1. Commit and review a `Cargo.lock` for the Rust workspace; ensure the release
   build uses the committed lockfile.
2. Generate a complete SPDX or CycloneDX SBOM from the exact release commit,
   including Gradle runtime and build dependencies, Cargo dependencies, and
   bundled native artifacts.
3. Run a license scanner against the resolved artifact set; manually verify
   every detected license against the upstream license file at the pinned version.
4. Add all required license texts and copyright/NOTICE attributions for the exact
   resolved components. In particular, include MIT and any additional license
   texts discovered in the Rust and Gradle transitive graphs.
5. Complete and attach the java-lame LGPL-3.0 compliance review. Do not distribute
   a production build while this gate is unresolved.
6. Verify that the app's About / legal-notices surface and any distribution
   package make the notices and source/relinking information reasonably available.
7. Re-run the audit whenever dependencies, versions, packaging, native binaries,
   or assets change.

## License text copies included

- [Apache License 2.0](LICENSES/Apache-2.0.txt)
- [GNU Lesser General Public License 3.0 only](LICENSES/LGPL-3.0-only.txt)
- [Mozilla Public License 2.0](LICENSES/MPL-2.0.txt)\n- [MIT License](LICENSES/MIT.txt)\n- [Eclipse Public License 1.0](LICENSES/EPL-1.0.txt)

These copies are provided for notice/compliance convenience and remain unmodified.
