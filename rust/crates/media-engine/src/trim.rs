//! Native MP4 trim via packet-level stream copy (demux + remux).
//!
//! Phase 4 scope (explicit): MP4 container, H.264/AVC video and/or AAC audio tracks,
//! keyframe-aligned stream copy. No decode/re-encode. Unsupported cases return
//! structured errors (no silent transcode/fallback).

use std::fs::{File, OpenOptions};
use std::io::{BufReader, BufWriter, Write};
#[cfg(unix)]
use std::os::unix::fs::MetadataExt;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};

use mp4::{
    AacConfig, AvcConfig, MediaConfig, MediaType, Mp4Config, Mp4Reader, Mp4Sample, Mp4Writer,
    TrackConfig, TrackType,
};

use crate::error::NativeError;
use crate::events::{progress_event, EventSink, ProgressPhase};

#[derive(Debug, Clone, Copy)]
pub struct TrimRequest {
    pub start_ms: u64,
    pub end_ms: u64,
    /// Caller hint only; native code still verifies/selects a real sync sample.
    pub start_is_verified_keyframe: bool,
}

#[derive(Debug, Clone)]
pub struct TrimReport {
    pub input_bytes: u64,
    pub output_bytes: u64,
    pub requested_start_ms: u64,
    pub requested_end_ms: u64,
    pub actual_start_ms: u64,
    pub actual_end_ms: u64,
    pub video_codec: Option<String>,
    pub audio_codec: Option<String>,
    pub warnings: Vec<String>,
}

#[derive(Clone)]
struct TrackPlan {
    track_id: u32,
    track_type: TrackType,
    timescale: u32,
    sample_count: u32,
    start_sample_id: u32, // 1-based inclusive
    end_sample_id: u32,   // 1-based inclusive
    actual_start_ms: u64,
    actual_end_ms: u64,
}

pub fn run_trim_stream_copy(
    input_file: File,
    input_len: u64,
    staging_path: &str,
    req: TrimRequest,
    cancel: &AtomicBool,
    sink: &dyn EventSink,
) -> Result<TrimReport, NativeError> {
    if req.end_ms <= req.start_ms {
        return Err(NativeError::InvalidRequest(
            "endMs must be greater than startMs".to_string(),
        ));
    }
    if cancel.load(Ordering::SeqCst) {
        return Err(NativeError::Cancelled);
    }

    sink.emit(&progress_event(ProgressPhase::Preparing, Some(0)));
    let input_bytes = input_len;
    let input_metadata = input_file.metadata().map_err(|_| NativeError::ReadFailed)?;
    let size = input_len;
    let reader = BufReader::new(input_file);
    let mut mp4_reader = Mp4Reader::read_header(reader, size).map_err(map_mp4_err)?;

    // The writer cannot preserve movie metadata, edit lists, or fragment layout.
    // Fail closed rather than silently changing the source's presentation.
    if mp4_reader.moov.meta.is_some()
        || mp4_reader.moov.udta.is_some()
        || mp4_reader.moov.mvex.is_some()
        || mp4_reader.moov.mvhd.matrix != Default::default()
    {
        return Err(NativeError::UnsupportedInput);
    }

    let mut plans: Vec<TrackPlan> = Vec::new();
    let mut video_codec = None;
    let mut audio_codec = None;
    let warnings: Vec<String> = Vec::new();

    // Select supported tracks. Unsupported present tracks are rejected explicitly.
    for track in mp4_reader.tracks().values() {
        if track.trak.edts.is_some()
            || track.trak.meta.is_some()
            || track.trak.tkhd.matrix != Default::default()
            || !track.trafs.is_empty()
        {
            return Err(NativeError::UnsupportedInput);
        }
        let track_type = track.track_type().map_err(map_mp4_err)?;
        let media_type = track.media_type().map_err(map_mp4_err)?;
        match (&track_type, &media_type) {
            (TrackType::Video, MediaType::H264) => {
                video_codec = Some("video/avc".to_string());
            }
            (TrackType::Audio, MediaType::AAC) => {
                audio_codec = Some("audio/mp4a-latm".to_string());
            }
            (TrackType::Video, _) => {
                return Err(NativeError::UnsupportedInput); // unsupported video codec for stream copy
            }
            (TrackType::Audio, _) => {
                return Err(NativeError::UnsupportedInput); // unsupported audio codec for stream copy
            }
            (TrackType::Subtitle, _) => {
                // Explicit: subtitle tracks are not preserved by this Phase 4 stream-copy path.
                return Err(NativeError::UnsupportedInput);
            }
        }
        let timescale = track.timescale();
        let sample_count = track.sample_count();
        if sample_count == 0 || timescale == 0 {
            return Err(NativeError::UnsupportedInput);
        }
        plans.push(TrackPlan {
            track_id: track.track_id(),
            track_type,
            timescale,
            sample_count,
            start_sample_id: 1,
            end_sample_id: sample_count,
            actual_start_ms: 0,
            actual_end_ms: 0,
        });
    }

    if plans.is_empty() {
        return Err(NativeError::UnsupportedInput); // no supported tracks
    }
    // Need at least one video or audio; video-only and audio-only MP4 are allowed.

    // Compute per-track ranges. Video uses sync/keyframe start; audio follows video start
    // when a video track exists to keep A/V sync, otherwise uses its own nearest boundary.
    let video_plan_idx = plans.iter().position(|p| p.track_type == TrackType::Video);
    let mut reference_start_ms: Option<u64> = None;

    if let Some(v_idx) = video_plan_idx {
        let plan = &plans[v_idx];
        let (start_id, actual_start_ms) = find_video_start(&mut mp4_reader, plan, req.start_ms)?;
        let (end_id, actual_end_ms) = find_end_sample(&mut mp4_reader, plan, req.end_ms, start_id)?;
        reference_start_ms = Some(actual_start_ms);
        let p = &mut plans[v_idx];
        p.start_sample_id = start_id;
        p.end_sample_id = end_id;
        p.actual_start_ms = actual_start_ms;
        p.actual_end_ms = actual_end_ms;
    }

    for (i, plan) in plans.iter_mut().enumerate() {
        if Some(i) == video_plan_idx {
            continue;
        }
        let plan_clone = plan.clone();
        let target_start = reference_start_ms.unwrap_or(req.start_ms);
        let (start_id, actual_start_ms) =
            find_nearest_sample_start(&mut mp4_reader, &plan_clone, target_start)?;
        let (end_id, actual_end_ms) =
            find_end_sample(&mut mp4_reader, &plan_clone, req.end_ms, start_id)?;
        plan.start_sample_id = start_id;
        plan.end_sample_id = end_id;
        plan.actual_start_ms = actual_start_ms;
        plan.actual_end_ms = actual_end_ms;
    }

    // Determine reported range. For A/V, report video range (primary) and ensure audio is aligned.
    let (actual_start_ms, actual_end_ms) = if let Some(v_idx) = video_plan_idx {
        (plans[v_idx].actual_start_ms, plans[v_idx].actual_end_ms)
    } else {
        (plans[0].actual_start_ms, plans[0].actual_end_ms)
    };
    if actual_end_ms <= actual_start_ms {
        return Err(NativeError::InvalidRequest(
            "computed trim range is empty".to_string(),
        ));
    }

    // The vendored writer constructs timelines from durations and ignores
    // Mp4Sample.start_time. It cannot represent different initial track offsets.
    // Compare exact rational timestamps, without lossy millisecond rounding.
    let first = &plans[0];
    let first_ticks = sample_start_time(&mut mp4_reader, first.track_id, first.start_sample_id)?;
    for plan in plans.iter().skip(1) {
        let ticks = sample_start_time(&mut mp4_reader, plan.track_id, plan.start_sample_id)?;
        if u128::from(ticks) * u128::from(first.timescale)
            != u128::from(first_ticks) * u128::from(plan.timescale)
        {
            return Err(NativeError::UnsupportedInput);
        }
    }

    if cancel.load(Ordering::SeqCst) {
        return Err(NativeError::Cancelled);
    }
    sink.emit(&progress_event(ProgressPhase::Processing, Some(5)));

    // Build writer.
    let out_file = OpenOptions::new()
        .write(true)
        .create(true)
        .truncate(false)
        .open(Path::new(staging_path))
        .map_err(|_| NativeError::WriteFailed)?;
    #[cfg(unix)]
    {
        let output_metadata = out_file.metadata().map_err(|_| NativeError::WriteFailed)?;
        if input_metadata.dev() == output_metadata.dev()
            && input_metadata.ino() == output_metadata.ino()
        {
            return Err(NativeError::InvalidRequest(
                "staging destination aliases the source".to_string(),
            ));
        }
    }
    #[cfg(not(unix))]
    {
        let _ = input_metadata;
        return Err(NativeError::UnsupportedInput);
    }
    out_file.set_len(0).map_err(|_| NativeError::WriteFailed)?;
    let writer = BufWriter::new(out_file);
    let mut mp4_writer = Mp4Writer::write_start(
        writer,
        &Mp4Config {
            major_brand: mp4_reader.ftyp.major_brand,
            minor_version: mp4_reader.ftyp.minor_version,
            compatible_brands: mp4_reader.ftyp.compatible_brands.clone(),
            timescale: mp4_reader.moov.mvhd.timescale,
        },
    )
    .map_err(map_mp4_err)?;

    // Add tracks in same order as plans (stable ids 1..n in writer).
    for plan in &plans {
        let track = mp4_reader
            .tracks()
            .get(&plan.track_id)
            .ok_or(NativeError::UnsupportedInput)?;
        let cfg = track_config_for(track).ok_or(NativeError::UnsupportedInput)?;
        mp4_writer.add_track(&cfg).map_err(map_mp4_err)?;
    }

    // Copy samples per track.
    let total_samples: u64 = plans
        .iter()
        .map(|p| (p.end_sample_id - p.start_sample_id + 1) as u64)
        .sum();
    let mut done_samples: u64 = 0;

    for (writer_track_idx, plan) in plans.iter().enumerate() {
        let writer_track_id = (writer_track_idx as u32) + 1;
        let start_time = sample_start_time(&mut mp4_reader, plan.track_id, plan.start_sample_id)?;

        let mut sample_id = plan.start_sample_id;
        while sample_id <= plan.end_sample_id {
            if cancel.load(Ordering::SeqCst) {
                // best-effort: drop partial file by closing writer scope; caller owns staging cleanup policy too
                return Err(NativeError::Cancelled);
            }
            let sample = mp4_reader
                .read_sample(plan.track_id, sample_id)
                .map_err(map_mp4_err)?
                .ok_or(NativeError::ReadFailed)?;

            let rebased = Mp4Sample {
                start_time: sample.start_time.saturating_sub(start_time),
                duration: sample.duration,
                rendering_offset: sample.rendering_offset,
                is_sync: sample.is_sync,
                bytes: sample.bytes,
            };
            mp4_writer
                .write_sample(writer_track_id, &rebased)
                .map_err(map_mp4_err)?;

            done_samples += 1;
            if total_samples > 0 && done_samples.is_multiple_of(200) {
                let pct = (5 + (done_samples * 90 / total_samples)).min(95) as u8;
                sink.emit(&progress_event(ProgressPhase::Processing, Some(pct)));
            }
            sample_id += 1;
        }
    }

    mp4_writer.write_end().map_err(map_mp4_err)?;
    mp4_writer
        .into_writer()
        .flush()
        .map_err(|_| NativeError::WriteFailed)?;
    sink.emit(&progress_event(ProgressPhase::Finalizing, Some(100)));

    let output_bytes = std::fs::metadata(staging_path)
        .map(|m| m.len())
        .unwrap_or(0);
    Ok(TrimReport {
        input_bytes,
        output_bytes,
        requested_start_ms: req.start_ms,
        requested_end_ms: req.end_ms,
        actual_start_ms,
        actual_end_ms,
        video_codec,
        audio_codec,
        warnings,
    })
}

fn find_video_start<R: std::io::Read + std::io::Seek>(
    reader: &mut Mp4Reader<R>,
    plan: &TrackPlan,
    requested_start_ms: u64,
) -> Result<(u32, u64), NativeError> {
    let requested_ts = ms_to_timescale(requested_start_ms, plan.timescale);
    let mut candidate: Option<(u32, u64)> = None; // last sync sample <= requested
    let mut first_sync: Option<(u32, u64)> = None;

    for sample_id in 1..=plan.sample_count {
        let sample = reader
            .read_sample(plan.track_id, sample_id)
            .map_err(map_mp4_err)?
            .ok_or(NativeError::ReadFailed)?;
        if sample.is_sync {
            let t = sample.start_time;
            if first_sync.is_none() {
                first_sync = Some((sample_id, t));
            }
            if t <= requested_ts {
                candidate = Some((sample_id, t));
            } else {
                // If requested is before first sync, fall back to first sync.
                break;
            }
        }
    }

    let chosen = candidate
        .or(first_sync)
        .ok_or(NativeError::UnsupportedInput)?;
    Ok((chosen.0, timescale_to_ms(chosen.1, plan.timescale)))
}

fn find_nearest_sample_start<R: std::io::Read + std::io::Seek>(
    reader: &mut Mp4Reader<R>,
    plan: &TrackPlan,
    requested_start_ms: u64,
) -> Result<(u32, u64), NativeError> {
    let requested_ts = ms_to_timescale(requested_start_ms, plan.timescale);
    let mut chosen = (1u32, 0u64);
    for sample_id in 1..=plan.sample_count {
        let sample = reader
            .read_sample(plan.track_id, sample_id)
            .map_err(map_mp4_err)?
            .ok_or(NativeError::ReadFailed)?;
        if sample.start_time <= requested_ts {
            chosen = (sample_id, sample.start_time);
        } else {
            break;
        }
    }
    Ok((chosen.0, timescale_to_ms(chosen.1, plan.timescale)))
}

fn find_end_sample<R: std::io::Read + std::io::Seek>(
    reader: &mut Mp4Reader<R>,
    plan: &TrackPlan,
    requested_end_ms: u64,
    start_sample_id: u32,
) -> Result<(u32, u64), NativeError> {
    let requested_ts = ms_to_timescale(requested_end_ms, plan.timescale);
    let mut chosen = (start_sample_id, 0u64);
    for sample_id in start_sample_id..=plan.sample_count {
        let sample = reader
            .read_sample(plan.track_id, sample_id)
            .map_err(map_mp4_err)?
            .ok_or(NativeError::ReadFailed)?;
        let end_ts = sample.start_time.saturating_add(sample.duration as u64);
        chosen = (sample_id, end_ts);
        if end_ts >= requested_ts {
            break;
        }
    }
    Ok((chosen.0, timescale_to_ms(chosen.1, plan.timescale)))
}

fn sample_start_time<R: std::io::Read + std::io::Seek>(
    reader: &mut Mp4Reader<R>,
    track_id: u32,
    sample_id: u32,
) -> Result<u64, NativeError> {
    let sample = reader
        .read_sample(track_id, sample_id)
        .map_err(map_mp4_err)?
        .ok_or(NativeError::ReadFailed)?;
    Ok(sample.start_time)
}

fn track_config_for(track: &mp4::Mp4Track) -> Option<TrackConfig> {
    let track_type = track.track_type().ok()?;
    let timescale = track.timescale();
    match track.media_type().ok()? {
        MediaType::H264 => {
            let avc1 = track.trak.mdia.minf.stbl.stsd.avc1.as_ref()?;
            let avcc = &avc1.avcc;
            // Extract SPS/PPS bytes from avcC config. mp4-rust stores them; we reconstruct minimal config.
            let seq_param_set = avcc
                .sequence_parameter_sets
                .first()
                .map(|n| n.bytes.clone())
                .unwrap_or_default();
            let pic_param_set = avcc
                .picture_parameter_sets
                .first()
                .map(|n| n.bytes.clone())
                .unwrap_or_default();
            Some(TrackConfig {
                track_type,
                timescale,
                language: track.language().to_string(),
                media_conf: MediaConfig::AvcConfig(AvcConfig {
                    width: avc1.width,
                    height: avc1.height,
                    seq_param_set: seq_param_set.to_vec(),
                    pic_param_set: pic_param_set.to_vec(),
                }),
            })
        }
        MediaType::AAC => {
            let mp4a = track.trak.mdia.minf.stbl.stsd.mp4a.as_ref()?;
            let esds = mp4a.esds.as_ref()?;
            let ds = &esds.es_desc.dec_config.dec_specific;
            let profile = match ds.profile {
                1 => mp4::AudioObjectType::AacMain,
                2 => mp4::AudioObjectType::AacLowComplexity,
                3 => mp4::AudioObjectType::AacScalableSampleRate,
                4 => mp4::AudioObjectType::AacLongTermPrediction,
                _ => mp4::AudioObjectType::AacLowComplexity,
            };
            let freq_index = match ds.freq_index {
                0 => mp4::SampleFreqIndex::Freq96000,
                1 => mp4::SampleFreqIndex::Freq88200,
                2 => mp4::SampleFreqIndex::Freq64000,
                3 => mp4::SampleFreqIndex::Freq48000,
                4 => mp4::SampleFreqIndex::Freq44100,
                5 => mp4::SampleFreqIndex::Freq32000,
                6 => mp4::SampleFreqIndex::Freq24000,
                7 => mp4::SampleFreqIndex::Freq22050,
                8 => mp4::SampleFreqIndex::Freq16000,
                9 => mp4::SampleFreqIndex::Freq12000,
                10 => mp4::SampleFreqIndex::Freq11025,
                11 => mp4::SampleFreqIndex::Freq8000,
                12 => mp4::SampleFreqIndex::Freq7350,
                _ => mp4::SampleFreqIndex::Freq48000,
            };
            let chan_conf = match ds.chan_conf {
                1 => mp4::ChannelConfig::Mono,
                2 => mp4::ChannelConfig::Stereo,
                3 => mp4::ChannelConfig::Three,
                4 => mp4::ChannelConfig::Four,
                5 => mp4::ChannelConfig::Five,
                6 => mp4::ChannelConfig::FiveOne,
                7 => mp4::ChannelConfig::SevenOne,
                _ => mp4::ChannelConfig::Stereo,
            };
            Some(TrackConfig {
                track_type,
                timescale,
                language: track.language().to_string(),
                media_conf: MediaConfig::AacConfig(AacConfig {
                    bitrate: track.bitrate(),
                    profile,
                    freq_index,
                    chan_conf,
                }),
            })
        }
        _ => None,
    }
}

fn ms_to_timescale(ms: u64, timescale: u32) -> u64 {
    (ms as u128 * timescale as u128 / 1000u128) as u64
}

fn timescale_to_ms(ts: u64, timescale: u32) -> u64 {
    if timescale == 0 {
        return 0;
    }
    (ts as u128 * 1000u128 / timescale as u128) as u64
}

fn map_mp4_err(e: mp4::Error) -> NativeError {
    let msg = format!("{:?}", e);
    if msg.contains("NoSuchTrack") || msg.contains("TrakNotFound") {
        return NativeError::UnsupportedInput;
    }
    if msg.contains("InvalidData") || msg.contains("BoxNotFound") || msg.contains("Io") {
        return NativeError::UnsupportedInput;
    }
    NativeError::ReadFailed
}
