# Phase 0 — Device Compatibility

Compatibility is tracked as evidence levels, not as a single boolean.

## Capability truth levels

For every relevant codec/MIME combination Phase 0 distinguishes:

1. **ADVERTISED** — listed by `MediaCodecList`;
2. **INITIALIZED** — `MediaCodec.createByCodecName` instantiated and released the component;
3. **SUCCESSFULLY_PROCESSED** — a real fixture completed and validated;
4. **BENCHMARKED** — a measured benchmark record exists for the exact device/fixture/operation.

An advertised codec is never treated as proof that a real export works.

## Profiler

`DeviceMediaCapabilityProfiler` exports local JSON only. No telemetry/upload is implemented.

Device fields:
- manufacturer;
- model;
- device;
- SDK;
- supported ABIs;
- available processors;
- memory class;
- large memory class;
- total memory;
- low-RAM flag.

Relevant MIME inventory:
- `video/avc`;
- `video/hevc`;
- `video/x-vnd.on2.vp9`;
- `video/av01`;
- `audio/mp4a-latm`;
- `audio/mpeg`.

Per codec/MIME:
- component name;
- encoder/decoder;
- API 29+ hardware accelerated/software only/vendor flags;
- profiles and levels;
- color formats;
- bitrate range;
- width/height/frame-rate ranges;
- maximum input channel count;
- encoder complexity/quality ranges where available;
- supported bitrate modes;
- initialization result/error type;
- truth level.

For Android 7–9, hardware/software/vendor fields are `null` and the classification basis is `UNAVAILABLE_BELOW_API_29`. No codec-name heuristic is used.

## Required physical-device matrix

| Category | Required evidence status |
| --- | --- |
| ARMv7 phone | **BLOCKED — PHYSICAL HARDWARE REQUIRED** |
| ARM64 low-memory phone | **BLOCKED — PHYSICAL HARDWARE REQUIRED** |
| ARM64 Android TV | **BLOCKED — PHYSICAL HARDWARE REQUIRED** |
| low-end Android TV | **BLOCKED — PHYSICAL HARDWARE REQUIRED** |
| Android 7 | **BLOCKED — PHYSICAL HARDWARE REQUIRED** |
| Android 8 | **BLOCKED — PHYSICAL HARDWARE REQUIRED** |
| Android 9 | **BLOCKED — PHYSICAL HARDWARE REQUIRED** |
| Android 10 | **BLOCKED — PHYSICAL HARDWARE REQUIRED** |
| current supported Android | **BLOCKED — PHYSICAL HARDWARE REQUIRED** |
| x86_64 API 34 emulator | Earlier CI instrumentation exists; valid exact-candidate benchmark evidence not accepted |

Update this matrix only after exact-candidate valid operation evidence is reviewed; no physical row is closed by hosted emulators.

## Device result schema

Each physical/emulator evidence set must contain:
- manufacturer/model;
- API;
- ABI;
- memory/low-RAM information;
- codec inventory;
- fixture ID and SHA-256;
- operation and parameters;
- status;
- processing and total time;
- max-observed memory;
- input/output bytes;
- actual codec/encoder component;
- hardware/software/unknown classification;
- failure category and reason;
- benchmark run ID and Watermelon commit.

## Physical-device execution

From a clean checkout of the exact candidate commit:

```bash
docker run --rm -v "$PWD:/repo" -w /repo debian:13-slim bash -lc '
  set -euo pipefail
  apt-get update
  apt-get install -y --no-install-recommends ffmpeg=7:7.1.5-0+deb13u1 python3 ca-certificates
  bash tools/media-fixtures/generate.sh testdata/media/generated
  python3 tools/media-fixtures/verify.py
'

mkdir -p media-tools/src/androidTest/assets/media
cp testdata/media/generated/* media-tools/src/androidTest/assets/media/
cp testdata/media/manifest.json media-tools/src/androidTest/assets/media/manifest.json

adb devices

./gradlew :media-tools:connectedAndroidTest   -Pandroid.testInstrumentationRunnerArguments.runPhase0Benchmarks=true   -Pandroid.testInstrumentationRunnerArguments.phase0Repetitions=3   -Pandroid.testInstrumentationRunnerArguments.phase0Commit="$(git rev-parse HEAD)"   --stacktrace

mkdir -p phase0-device-evidence
adb shell 'find /sdcard/Android/data -type d -name phase0-benchmarks 2>/dev/null' |
  tr -d '\r' |
  while IFS= read -r p; do
    [ -z "$p" ] || adb pull "$p/." phase0-device-evidence/
  done
```

Run the command separately for every physical matrix device and preserve each directory under a device/run-specific name.

## Privacy

The profiler does not collect:
- serial number;
- Android ID;
- advertising ID;
- IMEI;
- MAC address;
- account identifiers;
- location.

Compatibility evidence is designed for local export/repository artifact retention only.
