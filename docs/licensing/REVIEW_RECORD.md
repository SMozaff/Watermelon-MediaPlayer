# Proprietary Licensing Remediation — Review Record

## Attribution basis

The repository's README names **Soheil Mozaffari** as author and identifies the
GitHub account **SMozaff**. The latest inspected commit and recent history also
record Soheil Mozaffari as the source author. The repository is owned by the
SMozaff GitHub account.

The repository metadata supports using the name above as the project's current
copyright attribution. It does **not**, by itself, prove legal ownership of every
contribution, asset, or work made under an employment, contractor, assignment,
or other agreement. The proprietary notice must be reviewed by the owner before
merge; unresolved third-party or contributor ownership must be cleared separately.

## Historical findings at the inspected base commit (not current status)

- Repository: `SMozaff/Watermelon-MediaPlayer`
- Default branch: `main`
- Base commit: `e1a5de040f3b62c695bff091942bc215ee6426e0`
- Repository license API metadata: no recognized license / `license: null`
- README already describes the intended product as commercial/proprietary.
- Rust workspace metadata incorrectly declared `Apache-2.0`, inherited by all
  three Rust packages, contradicting the README's proprietary product direction.
- No root LICENSE, COPYING, or NOTICE file was present.
- The repository contains committed Android native libraries and a Gradle
  dependency verification file. The latter verifies artifact hashes, not licenses.
- The repository's java-lame provenance record identifies an LGPL-3.0 dependency
  used by production media tooling.
- No committed Rust `Cargo.lock` was found in the repository tree.
- The asset manifest documents vector asset roles but not creator/source/license
  provenance for raster launcher images or the UI screenshot.

## Historical remediation actions

1. Add a repository-level proprietary rights notice.
2. Change Rust package metadata from the false Apache-2.0 declaration to `license-file = "../../../LICENSE"` for each crate, which is Cargo's documented mechanism for non-standard license terms.
3. Add third-party license texts and a source-level third-party dependency
   inventory, with the LGPL-3.0 encoder identified as a release gate.
4. Add an asset provenance register and explicit owner confirmation checklist.
5. Update the README to distinguish project-owned proprietary material from
   third-party components and their separate licenses.

## Current release gates

- [ ] Owner confirms that Soheil Mozaffari is the correct copyright attribution
      and has authority to apply this notice to all project-owned material.
- [ ] Owner confirms that all code contributions are owned or validly licensed/
      assigned for proprietary distribution.
- [ ] Owner confirms source and commercial-use rights for launcher raster assets
      and any historical UI screenshot before reuse.
- [x] Rust `Cargo.lock` is now tracked (verified on audited main).
- [ ] Generate/review complete exact-candidate resolved-dependency SBOM.
- [ ] Complete LGPL-3.0 review for Java-LAME and applicable LGPL review for vendored Shine before distributing an APK; verify corresponding source/relink obligations.
- [ ] Preserve vendored MPL/MIT notices (Symphonia/mp4), review exact upstream snapshot and package contents.
- [ ] Complete exact-version license review and add all missing license texts/
      notices discovered in the SBOM, including MIT and any other transitive licenses.
- [ ] Verify legal notices are exposed in the app/distribution package.

This record is an engineering due-diligence summary, not legal advice or a legal
determination of ownership or license compatibility.
