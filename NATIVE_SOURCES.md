# Native code sources and reproducible builds

Sparkle's Morpher packages the `spm_core_native` Rust SIMD libraries for
accelerated model bone evaluation and rigid vertex skinning. This document records
the exact source repository, build definition, and SHA-256 hashes for the native
binaries bundled with this release line.

## Source provenance

- Upstream independent core repository: [AIH-Interactive/spm-core](https://github.com/AIH-Interactive/spm-core)
- Source revision: `8fd2caf654b14616cd37c0c709fa2fe1f9978407`
- Rust workspace: `native-rust/` (`spm-native-abi`, `spm-render-scalar`, `spm-render-simd`, `spm-native-jni`)
- License: MIT; see the repository `LICENSE`, `NOTICE`, and `THIRD_PARTY_NOTICES.md`.

## Reproducible build

The `spm-core` GitHub Actions workflow (`core.yml`) and local Rust toolchain build
all packaged targets with locked Cargo dependencies (`Cargo.lock`), and verify
the JNI/C ABI boundary before loading.

```powershell
cd native-rust
cargo build --workspace --release --locked
```

## Packaged binary verification

Each binary in `common/src/main/resources/natives/` matches the corresponding
SHA-256 digest in `common/src/main/resources/native-manifest.json`:

| Target | Packaged file | SHA-256 |
| --- | --- | --- |
| Windows x64 | `natives/windows-x64/spm_core_native.dll` | `83DEB4262D3111BE76FB023B23F370789EB5A5F66FD95596DE7AC7FE15E27C0B` |
| Windows x86 | `natives/windows-x86/spm_core_native.dll` | `90C39FC27016DCF673150BB5334469AE3CFEF0F1665B04FA852AEEF2618006C7` |
| Windows ARM64 | `natives/windows-arm64/spm_core_native.dll` | `68F8222D69505D6A598BC221AF9DDC178AB49432C12940D9668482F955D20ED3` |
| Linux x64 | `natives/linux-x64/libspm_core_native.so` | `ECAABFC904ED169BDC38D7FED6F08526A341FA8DD3F9678C6713BF9C30FA5445` |
| Linux ARM64 | `natives/linux-arm64/libspm_core_native.so` | `A683940FCA564534631737A2969A3BE524C9970119E76D22B687A01A1F8A0F7B` |
| Linux RISC-V 64 | `natives/linux-riscv64/libspm_core_native.so` | `86BF41608B53909804835F9F4137CBB4D400A853C444AF0459FE5D43F985281B` |
| Linux LoongArch64 | `natives/linux-loongarch64/libspm_core_native.so` | `3F4C8D86A2610F5444AA6A2C6DA67A014933BAD2DB019630793B1EAA0204CDFD` |
| macOS x64 | `natives/macos-x64/libspm_core_native.dylib` | `2E126FD869E168312441FF76B77A9C969FB7D5A3BD2E057818F98FED02496498` |
| macOS ARM64 | `natives/macos-arm64/libspm_core_native.dylib` | `43736D77D4E47A81EBA2474C2E962E0BAB78F90FE9497BEE8CD5AA67BC86681C` |
| Android ARM64 | `natives/android-arm64/libspm_core_native.so` | `F2A6F84D00908A8FCDCDF44E7CAC8CB47791C826663DD2C5F7141891AFCF6EDD` |
| Android ARM32 | `natives/android-arm32/libspm_core_native.so` | `24ADC8713E9A396D33196C5E9414F7403C0CBFFC4DA354A1322A66D54824D31F` |

The Java project verifies these digests and expected JNI ABI symbols through
`gradle/verify-native-abi.gradle`.
