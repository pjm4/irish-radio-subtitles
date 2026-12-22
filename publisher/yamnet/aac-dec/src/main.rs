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

fn strip_leading_id3v2(buf: &[u8]) -> &[u8] {
    if buf.len() >= 10 && &buf[0..3] == b"ID3" {
        let size = ((buf[6] as usize & 0x7f) << 21)
            | ((buf[7] as usize & 0x7f) << 14)
            | ((buf[8] as usize & 0x7f) << 7)
            | (buf[9] as usize & 0x7f);
        let end = (10 + size).min(buf.len());
        return &buf[end..];
    }
    buf
}

fn downsample_mono_16k(mono: &[f32], src_rate: u32) -> Vec<f32> {
    if mono.is_empty() || src_rate == 0 {
        return Vec::new();
    }
    if src_rate == TARGET_SAMPLE_RATE {
        return mono.iter().map(|&v| v.clamp(-1.0, 1.0)).collect();
    }
    let ratio = src_rate as f64 / TARGET_SAMPLE_RATE as f64;
    let dst_len = ((mono.len() as f64 / ratio).floor() as usize).max(1);
    let mut out = Vec::with_capacity(dst_len);
    for i in 0..dst_len {
        let start = (i as f64 * ratio).floor() as usize;
        let end = (((i + 1) as f64 * ratio).floor() as usize)
            .max(start + 1)
            .min(mono.len());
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
        println!("clois-aac-dec 0.1.0 (symphonia 0.5.4)");
        return Ok(());
    }

    let mut raw = Vec::new();
    io::stdin().lock().read_to_end(&mut raw)?;
    let stripped = strip_leading_id3v2(&raw);
    if stripped.len() < 7 {
        return Err("Input AAC buffer too short".into());
    }

    let cursor = Cursor::new(stripped.to_vec());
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
    let mut src_rate: u32 = track.codec_params.sample_rate.unwrap_or(0);
    let mut src_channels: u32 = track
        .codec_params
        .channels
        .map(|c| c.count() as u32)
        .unwrap_or(0);
    let mut sample_buf: Option<SampleBuffer<f32>> = None;

    loop {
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
        let ch = spec.channels.count().max(1);
        src_rate = spec.rate;
        src_channels = ch as u32;

        let cap = decoded.capacity() as u64;
        let need_new = match &sample_buf {
            Some(b) => b.capacity() < (cap as usize) * ch,
            None => true,
        };
        if need_new {
            sample_buf = Some(SampleBuffer::<f32>::new(cap, spec));
        }
        let sbuf = sample_buf.as_mut().unwrap();
        sbuf.copy_interleaved_ref(decoded);
        let interleaved = sbuf.samples();

        if ch == 1 {
            mono.extend_from_slice(interleaved);
        } else {
            let inv_ch = 1.0f32 / ch as f32;
            for frame in interleaved.chunks_exact(ch) {
                let mut sum = 0.0f32;
                for &s in frame {
                    sum += s;
                }
                mono.push(sum * inv_ch);
            }
        }
    }

    let pcm16k = downsample_mono_16k(&mono, src_rate);

    // Output protocol: 8-byte little-endian header [src_rate: u32, src_channels: u32]
    // followed by raw little-endian f32 16 kHz mono samples.
    let mut out = BufWriter::new(io::stdout().lock());
    out.write_all(&src_rate.to_le_bytes())?;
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
