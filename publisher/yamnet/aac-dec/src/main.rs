use std::env;
use std::io::{self, BufWriter, Cursor, ErrorKind, Read, Write};
use symphonia::core::audio::SampleBuffer;
use symphonia::core::codecs::{DecoderOptions, CODEC_TYPE_NULL};
use symphonia::core::errors::Error;
use symphonia::core::formats::FormatOptions;
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;

const TARGET_SAMPLE_RATE: u32 = 16_000;
const MIN_VALID_SAMPLE_RATE: u32 = 8_000;
const MAX_VALID_SAMPLE_RATE: u32 = 96_000;
const MAX_INPUT_BYTES: usize = 8 * 1024 * 1024;
const MAX_MONO_SAMPLES: usize = 60 * 48_000;
const MAX_OUTPUT_SAMPLES: usize = 60 * TARGET_SAMPLE_RATE as usize;

fn find_leading_id3v2_end(buf: &[u8]) -> usize {
    let mut offset = 0usize;
    while offset + 10 <= buf.len() && &buf[offset..offset + 3] == b"ID3" {
        let size = ((buf[offset + 6] as usize & 0x7f) << 21)
            | ((buf[offset + 7] as usize & 0x7f) << 14)
            | ((buf[offset + 8] as usize & 0x7f) << 7)
            | (buf[offset + 9] as usize & 0x7f);
        let next = offset.saturating_add(10).saturating_add(size);
        if next <= offset || next > buf.len() {
            return buf.len();
        }
        offset = next;
    }
    offset
}

fn downsample_mono_16k(mono: &[f32], src_rate: u32) -> Vec<f32> {
    if mono.is_empty() || !(MIN_VALID_SAMPLE_RATE..=MAX_VALID_SAMPLE_RATE).contains(&src_rate) {
        return Vec::new();
    }
    if src_rate == TARGET_SAMPLE_RATE {
        return mono
            .iter()
            .take(MAX_OUTPUT_SAMPLES)
            .map(|&v| v.clamp(-1.0, 1.0))
            .collect();
    }
    let ratio = src_rate as f64 / TARGET_SAMPLE_RATE as f64;
    let dst_len = ((mono.len() as f64 / ratio).floor() as usize).clamp(1, MAX_OUTPUT_SAMPLES);
    let mut out = Vec::with_capacity(dst_len);
    for i in 0..dst_len {
        let start = (i as f64 * ratio).floor() as usize;
        if start >= mono.len() {
            break;
        }
        let end = (((i + 1) as f64 * ratio).floor() as usize).clamp(start + 1, mono.len());
        let mut sum = 0.0f32;
        for &s in &mono[start..end] {
            sum += s;
        }
        let count = (end - start).max(1) as f32;
        out.push((sum / count).clamp(-1.0, 1.0));
    }
    out
}

fn run() -> Result<(), Box<dyn std::error::Error>> {
    if env::args().any(|a| a == "--version" || a == "-V") {
        println!("clois-aac-dec {} (symphonia)", env!("CARGO_PKG_VERSION"));
        return Ok(());
    }

    let mut raw = Vec::new();
    io::stdin()
        .lock()
        .take((MAX_INPUT_BYTES + 1) as u64)
        .read_to_end(&mut raw)?;
    if raw.len() > MAX_INPUT_BYTES {
        return Err(format!("Input AAC exceeds {} byte limit", MAX_INPUT_BYTES).into());
    }

    let id3_end = find_leading_id3v2_end(&raw);
    if id3_end > 0 {
        raw.drain(0..id3_end);
    }
    if raw.len() < 7 {
        return Err("Input AAC buffer too short".into());
    }

    let cursor = Cursor::new(raw);
    let mss = MediaSourceStream::new(Box::new(cursor), Default::default());

    let mut hint = Hint::new();
    hint.with_extension("aac");

    let probed = symphonia::default::get_probe().format(
        &hint,
        mss,
        &FormatOptions::default(),
        &MetadataOptions::default(),
    )?;
    let mut format = probed.format;

    let track = format
        .tracks()
        .iter()
        .find(|t| t.codec_params.codec != CODEC_TYPE_NULL)
        .ok_or("No supported audio track in ADTS stream")?;
    let track_id = track.id;

    let mut decoder =
        symphonia::default::get_codecs().make(&track.codec_params, &DecoderOptions::default())?;

    let mut mono: Vec<f32> = Vec::with_capacity(480_000);
    let initial_rate = track.codec_params.sample_rate.unwrap_or(0);
    let mut locked_rate: u32 =
        if (MIN_VALID_SAMPLE_RATE..=MAX_VALID_SAMPLE_RATE).contains(&initial_rate) {
            initial_rate
        } else {
            0
        };
    let mut src_channels: u32 = track
        .codec_params
        .channels
        .map_or(0, |c| c.count() as u32);
    let mut sample_buf: Option<SampleBuffer<f32>> = None;

    loop {
        if mono.len() >= MAX_MONO_SAMPLES {
            break;
        }
        let packet = match format.next_packet() {
            Ok(p) => p,
            Err(Error::IoError(err)) if err.kind() == ErrorKind::UnexpectedEof => break,
            Err(Error::ResetRequired) => break,
            Err(e) => return Err(e.into()),
        };
        if packet.track_id() != track_id {
            continue;
        }
        let decoded = match decoder.decode(&packet) {
            Ok(d) => d,
            Err(Error::DecodeError(_)) => continue,
            Err(Error::IoError(err)) if err.kind() == ErrorKind::UnexpectedEof => break,
            Err(e) => return Err(e.into()),
        };

        let spec = *decoded.spec();
        let ch = spec.channels.count();
        if ch == 0 || !(MIN_VALID_SAMPLE_RATE..=MAX_VALID_SAMPLE_RATE).contains(&spec.rate) {
            continue;
        }
        if locked_rate == 0 {
            locked_rate = spec.rate;
        } else if spec.rate != locked_rate {
            // Reject mid-stream sample-rate corruption so downsampling cannot over-allocate
            continue;
        }
        src_channels = ch as u32;

        let cap = decoded.capacity() as u64;
        let required_len = (cap as usize).saturating_mul(ch);
        let need_new = match &sample_buf {
            Some(b) => b.capacity() < required_len,
            None => true,
        };
        if need_new {
            sample_buf = Some(SampleBuffer::<f32>::new(cap, spec));
        }
        let sbuf = sample_buf.as_mut().unwrap();
        sbuf.copy_interleaved_ref(decoded);
        let interleaved = sbuf.samples();
        let remaining = MAX_MONO_SAMPLES.saturating_sub(mono.len());

        if ch == 1 {
            let take = interleaved.len().min(remaining);
            mono.extend_from_slice(&interleaved[..take]);
        } else {
            let inv_ch = 1.0f32 / ch as f32;
            for frame in interleaved.chunks_exact(ch).take(remaining) {
                let mut sum = 0.0f32;
                for &s in frame {
                    sum += s;
                }
                mono.push(sum * inv_ch);
            }
        }
    }

    if locked_rate == 0 {
        return Err("No valid decoded AAC audio frames".into());
    }

    let pcm16k = downsample_mono_16k(&mono, locked_rate);

    // Output protocol: 8-byte little-endian header [src_rate: u32, src_channels: u32]
    // followed by raw little-endian f32 16 kHz mono samples.
    let mut out = BufWriter::new(io::stdout().lock());
    out.write_all(&locked_rate.to_le_bytes())?;
    out.write_all(&src_channels.to_le_bytes())?;
    for s in pcm16k {
        out.write_all(&s.to_le_bytes())?;
    }
    out.flush()?;
    Ok(())
}

fn main() {
    if let Err(err) = run() {
        eprintln!("clois-aac-dec error: {}", err);
        std::process::exit(1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_id3_tag(body_len: usize) -> Vec<u8> {
        let mut tag = vec![0u8; 10 + body_len];
        tag[0..3].copy_from_slice(b"ID3");
        tag[3] = 4;
        tag[6] = ((body_len >> 21) & 0x7f) as u8;
        tag[7] = ((body_len >> 14) & 0x7f) as u8;
        tag[8] = ((body_len >> 7) & 0x7f) as u8;
        tag[9] = (body_len & 0x7f) as u8;
        tag
    }

    #[test]
    fn strips_stacked_id3_tags() {
        let mut data = make_id3_tag(12);
        data.extend_from_slice(&make_id3_tag(5));
        data.extend_from_slice(&[0xff, 0xf1, 0x50, 0x80]);
        let end = find_leading_id3v2_end(&data);
        assert_eq!(&data[end..], &[0xff, 0xf1, 0x50, 0x80]);
    }

    #[test]
    fn truncated_id3_tag_is_clamped_to_buf_len() {
        let mut data = make_id3_tag(500);
        data.truncate(40);
        assert_eq!(find_leading_id3v2_end(&data), data.len());
    }

    #[test]
    fn downsample_rejects_corrupt_sample_rates_without_oom() {
        let mono = vec![0.5f32; 44_100];
        assert!(downsample_mono_16k(&mono, 0).is_empty());
        assert!(downsample_mono_16k(&mono, 1).is_empty());
        assert!(downsample_mono_16k(&mono, 500_000).is_empty());

        let out = downsample_mono_16k(&mono, 44_100);
        assert_eq!(out.len(), 16_000);
        assert!((out[0] - 0.5).abs() < 1e-5);
    }

    #[test]
    fn downsample_16k_clamps_samples() {
        let out = downsample_mono_16k(&[-2.5, 0.25, 3.0], 16_000);
        assert_eq!(out, vec![-1.0, 0.25, 1.0]);
    }
}
