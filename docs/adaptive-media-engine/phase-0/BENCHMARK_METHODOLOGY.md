# Phase 0 — Benchmark Methodology

The Phase 0 benchmark is the **Android System baseline**; run it with the Android backend selected, with native gates off. It makes no prediction about Rust performance.

## Identity and reproducibility

Each raw record contains:
- schema version;
- run ID;
- UTC record timestamp;
- exact Watermelon commit when supplied by the runner;
- device manufacturer/model/device/API/ABI/memory profile;
- fixture ID, SHA-256 and input bytes;
- operation and parameters;
- warm-up flag and repetition number;
- terminal status and structured failure category.

Fixtures come from `testdata/media/manifest.json` and are checksum-verified before use.

## Timing

All durations use Android monotonic `SystemClock.elapsedRealtimeNanos()`.

Wall-clock time is used only for the record timestamp and is never used to calculate performance.

Measured boundaries:
- **queue latency**: currently applicable to coroutine-backed MP3 work, from benchmark invocation to the coroutine work-start callback;
- **initialization latency**: currently available for MP3 from work start until MediaExtractor/MediaCodec/Java-LAME pipeline initialization completes;
- **processing duration**: processing-start to processing-complete callback;
- **publication duration**: start/end of the real output-store publication call;
- **total duration**: invocation to authoritative terminal job state.

For Media3 Transformer operations, queue latency and internal codec-initialization latency are recorded as `null` when they cannot be isolated without inventing a boundary. Processing begins after `Transformer.start` has returned and ends at the Media3 completion callback.

## Memory

A dedicated sampler records every 50 ms:
- `Debug.MemoryInfo.totalPss` as kB;
- Java heap used, `Runtime.totalMemory() - Runtime.freeMemory()`, as bytes;
- native allocated heap, `Debug.getNativeHeapAllocatedSize()`, as bytes.

The fields are intentionally named:
- `maxObservedPssKb`;
- `maxObservedJavaHeapBytes`;
- `maxObservedNativeHeapBytes`.

They are sampled maxima, **not exact process peaks**. A short-lived peak can occur between samples.

Each record includes the number of samples and sampling interval.

## CPU, thermal, battery and power state

Where normal Android APIs permit, the harness captures:
- process CPU-time delta from `android.os.Process.getElapsedCpuTime()`;
- thermal status on API 29+;
- battery percentage;
- charging state;
- power-save mode.

Unavailable metrics are serialized as `null`, never estimated.

No privileged device counters are required.

## Codec evidence

MP3:
- records the actual decoder component name returned by the created `MediaCodec`;
- records Java LAME as the software encoder path;
- combines actual decoder classification with the software encoder when deriving overall codec path.

Trim/compression:
- records Media3 `ExportResult` audio/video conversion processes;
- records audio/video MIME;
- records audio/video encoder names when Media3 reports them;
- resolves encoder names against the local device codec inventory.

Codec-path values used by benchmark evidence are `HARDWARE`, `SOFTWARE`, `MIXED`, `TRANSMUX`, or `UNKNOWN`. Phase 0 does not call Media3's `TRANSMUXED` result `STREAM_COPY`.

On API <29, platform hardware/software/vendor codec flags are not available; classification remains `UNKNOWN` rather than using undocumented name heuristics.

## Protocol

The opt-in suite:
1. captures the device capability profile;
2. verifies fixture checksum and bytes;
3. creates a production-like source URI on API 29+;
4. runs one warm-up per operation;
5. preserves warm-up raw records but excludes them from summary statistics;
6. runs at least three measured repetitions per operation;
7. uses the real current MP3/trim/compression implementations;
8. uses the real `OutputFileStore` and MediaStore publication path;
9. records failures/cancellations rather than discarding them;
10. deletes benchmark-created source/output MediaStore rows after measurement;
11. writes raw JSON, summary JSON and the device capability JSON.

Current benchmark fixture:
- `h264_aac_720p_30`.

Current measured operation parameters:
- MP3: 128 kbps;
- trim: 0–1500 ms with a verified 0 ms keyframe;
- compression: `SMALL_FILE`.

## Statistics

For each operation's **measured** repetitions:
- count;
- success count;
- failure count;
- cancelled count;
- mean successful total duration;
- median successful total duration;
- minimum;
- maximum;
- population standard deviation.

Failures remain present in raw evidence and in counts. Timing statistics are based on successful outputs because failed processing time is not equivalent to successful throughput.

`statisticallyLimited=true` is emitted when fewer than three **successful measured timing samples** are present, regardless of the total attempted repetition count.

## Execution classes

Three execution classes remain separate:
- JVM/host tests for pure policy and state-machine rules;
- Android emulator/device instrumentation for MediaStore/MediaCodec/Transformer behavior;
- opt-in measured evidence runs for repeat timing/memory/device artifacts.

The long measured suite is **not** a merge-blocking hosted-runner gate.

## Evidence acceptance

Require the exact candidate SHA, fixture checksum, correct parameters and at least three successful non-warm-up repetitions with validated nonzero outputs for each required operation. A raw record count, all-failure run or green compilation is not a baseline pass. Preserve failed attempts; do not turn unsuccessful attempts into performance metrics.

## Artifacts

The suite writes under the app's external-files area:
- `phase0-benchmarks/raw-results.json`;
- `phase0-benchmarks/summary.json`;
- `phase0-benchmarks/device-capabilities.json`.

`.github/workflows/phase0-media-evidence.yml` is the dedicated evidence workflow. Merge-blocking instrumentation only compiles and runs deterministic functional tests.

## Limitations

- sampled memory can miss instantaneous peaks;
- emulator timing is not a substitute for physical ARM/TV timing;
- thermal/battery behavior on a hosted emulator has limited hardware meaning;
- Media3 may not expose every internal initialization boundary;
- Media3 `TRANSMUXED` is coarser than packet-level proof of stream copy;
- benchmark results are meaningful only with their exact commit, fixture and device/environment metadata.
