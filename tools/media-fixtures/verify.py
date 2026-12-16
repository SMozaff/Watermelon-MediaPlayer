#!/usr/bin/env python3
import hashlib
import json
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
MANIFEST_PATH = ROOT / "testdata/media/manifest.json"


def fail(message: str) -> None:
    print(f"fixture verification failed: {message}", file=sys.stderr)
    raise SystemExit(1)


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def ffprobe(path: Path):
    return subprocess.run(
        [
            "ffprobe", "-v", "error",
            "-show_entries",
            "format=format_name,duration,size:stream=index,codec_type,codec_name,width,height,r_frame_rate,avg_frame_rate,channels,channel_layout,sample_rate:stream_side_data=rotation",
            "-of", "json", str(path),
        ],
        capture_output=True,
        text=True,
    )


def normalize_tracks(probe: dict) -> list[dict]:
    tracks = []
    for stream in probe.get("streams", []):
        track = {
            "index": stream["index"],
            "type": stream["codec_type"],
            "codec": stream["codec_name"],
        }
        if stream["codec_type"] == "video":
            track.update(
                width=stream.get("width"),
                height=stream.get("height"),
                rFrameRate=stream.get("r_frame_rate"),
                avgFrameRate=stream.get("avg_frame_rate"),
            )
            for side_data in stream.get("side_data_list", []):
                if "rotation" in side_data:
                    track["rotationDegrees"] = side_data["rotation"]
        elif stream["codec_type"] == "audio":
            track.update(
                channels=stream.get("channels"),
                channelLayout=stream.get("channel_layout"),
                sampleRateHz=int(stream["sample_rate"]) if stream.get("sample_rate") else None,
            )
        tracks.append({key: value for key, value in track.items() if value is not None})
    return tracks


def main() -> None:
    manifest = json.loads(MANIFEST_PATH.read_text())
    generator = manifest["generator"]
    script = ROOT / generator["script"]
    if sha256(script) != generator["scriptSha256"]:
        fail("generator script hash no longer matches manifest; regenerate evidence deliberately")

    version = subprocess.run(["ffmpeg", "-version"], capture_output=True, text=True, check=True).stdout.splitlines()[0]
    actual_version = version.split()[2]
    if actual_version != generator["version"]:
        fail(f"expected ffmpeg {generator['version']}, got {actual_version}")

    sha_lock = ROOT / "testdata/media/SHA256SUMS"
    expected_lock = "".join(
        f"{fixture['sha256']}  {fixture['file']}\\n" for fixture in manifest["fixtures"]
    )
    if sha_lock.read_text() != expected_lock:
        fail("SHA256SUMS no longer matches manifest")

    fixture_root = ROOT / generator["outputDirectory"]
    expected_names = {fixture["file"] for fixture in manifest["fixtures"]}
    actual_names = {path.name for path in fixture_root.iterdir() if path.is_file()} if fixture_root.exists() else set()
    if actual_names != expected_names:
        fail(f"fixture set mismatch expected={sorted(expected_names)} actual={sorted(actual_names)}")

    for fixture in manifest["fixtures"]:
        path = fixture_root / fixture["file"]
        actual_sha = sha256(path)
        if actual_sha != fixture["sha256"]:
            fail(f"{fixture['file']} sha256 expected={fixture['sha256']} actual={actual_sha}")
        if path.stat().st_size != fixture["fileSizeBytes"]:
            fail(f"{fixture['file']} size changed")

        probe = ffprobe(path)
        if fixture["expectedProbe"] == "FAIL":
            if probe.returncode == 0:
                fail(f"{fixture['file']} unexpectedly became probeable")
            continue
        if probe.returncode != 0:
            fail(f"{fixture['file']} ffprobe failed: {probe.stderr.strip()}")

        result = json.loads(probe.stdout)
        fmt = result["format"]
        if fmt["format_name"] != fixture["container"]:
            fail(f"{fixture['file']} container changed: {fmt['format_name']}")
        duration_ms = round(float(fmt["duration"]) * 1000)
        if duration_ms != fixture["durationMs"]:
            fail(f"{fixture['file']} duration changed: {duration_ms}ms")
        if normalize_tracks(result) != fixture["tracks"]:
            fail(f"{fixture['file']} track metadata changed")

    print(f"verified {len(manifest['fixtures'])} deterministic media fixtures")


if __name__ == "__main__":
    main()
