# Asset Provenance and Notices

## Scope and method

This inventory is based on the repository file tree and the existing
[consolidated icon system](../ICON_SYSTEM.md). It identifies asset classes
present in the repository; it does not establish legal authorship merely from
file names or repository location.

## Repository asset inventory

| Asset class | Repository locations | Current evidence | Provenance status |
|---|---|---|---|
| Vector UI icons and launcher artwork | `ui-presentation/src/main/res/drawable/*.xml`, `app/src/main/res/drawable/*.xml`, `media-tools/src/main/res/drawable/*.xml` | The icon system documents the icon vocabulary, roles, colors, and cleanup decisions. | No third-party source attribution is recorded in the manifest. Treat as project-authored only after the project owner confirms the source/design files and any contractor or generated-artwork terms. |
| Launcher raster variants | `app/src/main/res/drawable/*.png`, `app/src/main/res/mipmap-*/` | Multiple Android density variants and launcher layers are present. | Source/provenance of raster files is not documented in the repository. Confirm that they derive from project-owned artwork or record the upstream license/creator. |
| Historical product/UI screenshot | [pre-cleanup image](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/WatermelonPlayer%20UI.png) | Removed from maintained documents; retained in Git history. | No attribution/permission record; do not redistribute until reviewed. |
| Fonts, audio, video, and stock media | No matching tracked font/audio/video files in the audited tree; generated deterministic media fixtures are separate test inputs. | File-name/type inventory only. | No separate media/font notice identified; this is not a content-level scan of archives or binary payloads. |
| Native Rust libraries | `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a,x86_64}/libwatermelon_ffi.so` | [Native artifact provenance](../migration/native-artifacts.md) records the producing workflow and hashes. | These are build outputs of the Rust workspace, not independent proof of third-party-free contents. Their linked Rust dependency licenses are covered by the dependency/SBOM review. |

## Notice policy

- Do not apply the repository's proprietary notice to third-party assets.
- Preserve required copyright, attribution, and license notices for any asset
  imported from an external source.
- Record for each externally sourced asset: exact file path, creator/rightsholder,
  source URL, immutable version or download date, license/permission, required
  attribution text, and evidence of permission for commercial use.
- For generated artwork, record the generation source, date, prompt/workflow,
  and confirmation that no third-party reference asset or restricted source was
  incorporated without permission.
- Do not ship the UI screenshot in marketing or distribution material until its
  third-party UI/platform elements and redistribution rights have been reviewed.

## Owner confirmation required

The repository identifies Soheil Mozaffari as the project author, but that
metadata does not establish that every artwork, screenshot, contribution, or
contracted work is owned by the same person. Before merge/release, the owner
must confirm the provenance of the raster launcher assets and any historical screenshot before reuse, and
confirm that all source code and assets were created by the owner or validly
assigned/licensed for this proprietary product.
