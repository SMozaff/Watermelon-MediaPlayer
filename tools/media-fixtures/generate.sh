#!/usr/bin/env bash
set -euo pipefail

EXPECTED_FFMPEG_VERSION="7.1.5-0+deb13u1"
OUT="${1:-testdata/media/generated}"
mkdir -p "$OUT"
rm -f "$OUT"/*
actual="$(ffmpeg -version | sed -n '1s/^ffmpeg version \([^ ]*\).*/\1/p')"
if [[ "$actual" != "$EXPECTED_FFMPEG_VERSION" && "${ALLOW_FFMPEG_VERSION_MISMATCH:-0}" != "1" ]]; then
  echo "Expected ffmpeg $EXPECTED_FFMPEG_VERSION, got $actual" >&2
  exit 2
fi

COMMON=(-hide_banner -loglevel error -y -threads 1 -fflags +bitexact)
V=(-c:v libx264 -preset ultrafast -tune zerolatency -crf 28 -pix_fmt yuv420p -x264-params threads=1:scenecut=0 -flags:v +bitexact)
A=(-c:a aac -b:a 96k -flags:a +bitexact)

make_av() {
  local out="$1" size="$2" fps="$3" dur="$4" sr="$5" g="$6"
  ffmpeg "${COMMON[@]}" \
    -f lavfi -i "testsrc2=size=${size}:rate=${fps}:duration=${dur}" \
    -f lavfi -i "sine=frequency=997:sample_rate=${sr}:duration=${dur}" \
    -map 0:v:0 -map 1:a:0 -vf format=yuv420p -af "pan=stereo|c0=c0|c1=c0" \
    "${V[@]}" -g "$g" -keyint_min "$g" "${A[@]}" -ar "$sr" -ac 2 -shortest \
    -map_metadata -1 -metadata encoder= -movflags +faststart "$OUT/$out"
}

make_av h264_aac_720p_30.mp4 1280x720 30 2 48000 30
make_av h264_aac_1080p_30.mp4 1920x1080 30 1 48000 30
make_av h264_aac_320x180_60.mp4 320x180 60 2 48000 60
make_av h264_aac_lowfps_5.mp4 320x180 5 2 44100 10
make_av h264_aac_short_gop.mp4 320x180 30 3 48000 15
make_av h264_aac_long_gop.mp4 320x180 30 3 48000 90
make_av h264_aac_rotation_base.mp4 640x360 30 2 48000 30
ffmpeg "${COMMON[@]}" -display_rotation:v:0 90 -i "$OUT/h264_aac_rotation_base.mp4" -map 0 -c copy \
  -map_metadata -1 -metadata encoder= -movflags +faststart \
  "$OUT/h264_aac_rotation_90.mp4"
rm "$OUT/h264_aac_rotation_base.mp4"
make_av h264_aac_portrait_360x640.mp4 360x640 30 2 48000 30

ffmpeg "${COMMON[@]}" \
  -f lavfi -i "testsrc2=size=320x180:rate=30:duration=3" \
  -f lavfi -i "sine=frequency=997:sample_rate=48000:duration=3" \
  -map 0:v:0 -map 1:a:0 -vf "select='if(lt(n,30),not(mod(n,2)),1)',format=yuv420p" \
  -fps_mode vfr -af "pan=stereo|c0=c0|c1=c0" \
  "${V[@]}" -g 30 -keyint_min 30 "${A[@]}" -ar 48000 -ac 2 -shortest \
  -map_metadata -1 -metadata encoder= -movflags +faststart "$OUT/h264_aac_vfr.mp4"

ffmpeg "${COMMON[@]}" \
  -f lavfi -i "testsrc2=size=320x180:rate=30:duration=2" \
  -f lavfi -i "sine=frequency=997:sample_rate=48000:duration=2" \
  -map 0:v:0 -map 1:a:0 -vf format=yuv420p -af "pan=stereo|c0=c0|c1=c0" \
  "${V[@]}" -g 30 -keyint_min 30 "${A[@]}" -ar 48000 -ac 2 -shortest \
  -map_metadata -1 -metadata encoder= -fflags +bitexact "$OUT/h264_aac.mkv"

# Deliberately outside Android's expected codec baseline: FFV1 in Matroska.
# Used only to prove predictable unsupported-source handling; it is not a production dependency.
ffmpeg "${COMMON[@]}" \
  -f lavfi -i "testsrc2=size=320x180:rate=15:duration=1" \
  -map 0:v:0 -vf format=yuv420p -c:v ffv1 -level 3 -g 1 -an \
  -map_metadata -1 -metadata encoder= -fflags +bitexact "$OUT/unsupported_ffv1.mkv"

ffmpeg "${COMMON[@]}" \
  -f lavfi -i "testsrc2=size=320x180:rate=30:duration=2" \
  -f lavfi -i "sine=frequency=997:sample_rate=48000:duration=2" \
  -map 0:v:0 -map 1:a:0 -vf format=yuv420p \
  -c:v libx265 -preset ultrafast -x265-params pools=1:frame-threads=1:keyint=30:min-keyint=30:scenecut=0 -crf 30 -flags:v +bitexact \
  -af "pan=stereo|c0=c0|c1=c0" "${A[@]}" -ar 48000 -ac 2 -shortest \
  -map_metadata -1 -metadata encoder= -tag:v hvc1 -movflags +faststart "$OUT/hevc_aac_320x180.mp4"

ffmpeg "${COMMON[@]}" \
  -f lavfi -i "testsrc2=size=320x180:rate=30:duration=2" \
  -f lavfi -i "sine=frequency=997:sample_rate=44100:duration=2" \
  -map 0:v:0 -map 1:a:0 -vf format=yuv420p "${V[@]}" -g 30 -keyint_min 30 \
  "${A[@]}" -ar 44100 -ac 1 -shortest -map_metadata -1 -metadata encoder= -movflags +faststart \
  "$OUT/h264_aac_mono_44100.mp4"

ffmpeg "${COMMON[@]}" \
  -f lavfi -i "testsrc2=size=320x180:rate=30:duration=2" \
  -f lavfi -i "sine=frequency=997:sample_rate=48000:duration=2" \
  -map 0:v:0 -map 1:a:0 -vf format=yuv420p "${V[@]}" -g 30 -keyint_min 30 \
  -af "pan=5.1|FL=c0|FR=c0|FC=c0|LFE=0*c0|BL=c0|BR=c0" "${A[@]}" -ar 48000 -ac 6 -shortest \
  -map_metadata -1 -metadata encoder= -movflags +faststart "$OUT/h264_aac_5_1_48000.mp4"

ffmpeg "${COMMON[@]}" \
  -f lavfi -i "testsrc2=size=320x180:rate=30:duration=2" \
  -f lavfi -i "anullsrc=channel_layout=stereo:sample_rate=48000" -t 2 \
  -map 0:v:0 -map 1:a:0 -vf format=yuv420p "${V[@]}" -g 30 -keyint_min 30 \
  "${A[@]}" -ar 48000 -ac 2 -shortest -map_metadata -1 -metadata encoder= -movflags +faststart \
  "$OUT/h264_aac_silent.mp4"

ffmpeg "${COMMON[@]}" -f lavfi -i "testsrc2=size=320x180:rate=30:duration=2" \
  -map 0:v:0 -vf format=yuv420p "${V[@]}" -g 30 -keyint_min 30 \
  -an -map_metadata -1 -metadata encoder= -movflags +faststart "$OUT/h264_no_audio.mp4"

ffmpeg "${COMMON[@]}" -f lavfi -i "sine=frequency=997:sample_rate=44100:duration=2" \
  "${A[@]}" -ar 44100 -ac 2 -map_metadata -1 -metadata encoder= "$OUT/aac_audio_only_44100.m4a"

ffmpeg "${COMMON[@]}" \
  -f lavfi -i "testsrc2=size=320x180:rate=30:duration=2" \
  -f lavfi -i "sine=frequency=997:sample_rate=48000:duration=2" \
  -f lavfi -i "sine=frequency=1499:sample_rate=44100:duration=2" \
  -map 0:v:0 -map 1:a:0 -map 2:a:0 -vf format=yuv420p "${V[@]}" -g 30 -keyint_min 30 \
  -c:a aac -b:a:0 96k -b:a:1 64k -ac:a:0 2 -ac:a:1 1 -ar:a:0 48000 -ar:a:1 44100 \
  -shortest -map_metadata -1 -metadata encoder= -movflags +faststart "$OUT/h264_two_audio_tracks.mp4"

: > "$OUT/zero_byte.bin"
cp "$OUT/h264_aac_320x180_60.mp4" "$OUT/truncated.mp4"
python3 - "$OUT/truncated.mp4" <<'PY'
import os,sys
p=sys.argv[1]
s=os.path.getsize(p)
with open(p,'r+b') as f: f.truncate(max(64,s//3))
PY
printf 'NOT_AN_MP4_HEADER\x00\x01\x02\x03' > "$OUT/corrupt_header.mp4"

sha256sum "$OUT"/* | LC_ALL=C sort
