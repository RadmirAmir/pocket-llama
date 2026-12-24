//! One private session per process. Only the model directory and operation are passed in argv.
//! Synthesis stdin holds an optional PKV1 profile then a bounded UTF-8 request.
//! stdout holds (part, byte count) in
//! network order followed by signed 16-bit little-endian PCM, mono at 24 kHz.
use pokka_core::{GenParams, PokkaFrontend, PokkaModel, StreamSilenceTrimmer};
use pokka_core::mimi::MimiEncoder;
use serde::Deserialize;
use std::io::{self, Read, Write};
use std::path::Path;

#[derive(Deserialize)]
struct Request {
    language: String,
    voice: String,
    chunks: Vec<String>,
}

fn language(text: &str, choice: &str, previous: &'static str) -> &'static str {
    if choice == "ru" { return "ru" }
    if choice == "en" { return "en" }
    let mut ru = 0;
    let mut en = 0;
    for c in text.chars() {
        if ('\u{0400}'..='\u{04ff}').contains(&c) { ru += 1; }
        if c.is_ascii_alphabetic() { en += 1; }
    }
    if ru > 0 && ru * 2 >= en { "ru" } else if en > 0 { "en" } else { previous }
}

fn write_audio(out: &mut impl Write, index: usize, samples: &[f32]) -> io::Result<()> {
    for part in samples.chunks(8192) {
        let mut bytes = Vec::with_capacity(8 + part.len() * 2);
        bytes.extend_from_slice(&(index as i32).to_be_bytes());
        bytes.extend_from_slice(&((part.len() * 2) as i32).to_be_bytes());
        for &v in part {
            let sample = (v.clamp(-1., 1.) * 32767.).round() as i16;
            bytes.extend_from_slice(&sample.to_le_bytes());
        }
        out.write_all(&bytes)?;
    }
    out.flush()
}

// The encrypted recorder uses 16 kHz. Three fixed fractional phases of a
// windowed sinc interpolate to Mimi's 24 kHz without pitch or speed changes.
fn upsample(samples: &[f32]) -> Vec<f32> {
    use std::f32::consts::PI;
    let mut filters = [[0f32; 32]; 3];
    for (phase, taps) in filters.iter_mut().enumerate() {
        for (i, tap) in taps.iter_mut().enumerate() {
            let d = PI * (i as f32 - 15. - phase as f32 / 3.);
            let sinc = if d.abs() < 1e-6 { 1. } else { d.sin() / d };
            *tap = sinc * (0.5 + 0.5 * (d / 16.).cos());
        }
        let sum: f32 = taps.iter().sum();
        for tap in taps { *tap /= sum; }
    }
    (0..samples.len() * 3 / 2).map(|i| {
        let base = i * 2 / 3;
        filters[i * 2 % 3].iter().enumerate().map(|(j, weight)| {
            samples[(base + j).saturating_sub(15).min(samples.len() - 1)] * weight
        }).sum::<f32>().clamp(-1.,1.)
    }).collect()
}

fn encode(bundle: &Path, rate: usize) -> Result<(), String> {
    let mut pcm = Vec::new();
    io::stdin().lock().take((rate * 10 + 1) as u64).read_to_end(&mut pcm).map_err(|_| "input")?;
    if pcm.len() % 2 != 0 || !(rate*6..=rate*10).contains(&pcm.len()) {
        return Err("duration".into());
    }
    let mut samples: Vec<f32> = pcm.chunks_exact(2).map(|v| {
        i16::from_le_bytes([v[0],v[1]]) as f32 / 32768.
    }).collect();
    pcm.fill(0);
    let mean = samples.iter().sum::<f32>() / samples.len() as f32;
    let clipped = samples.iter().filter(|v| v.abs() >= 0.995).count();
    for s in &mut samples { *s -= mean; }
    let audible = samples.chunks_exact(rate / 50).filter(|frame| {
        frame.iter().map(|v| v * v).sum::<f32>() > frame.len() as f32 * 0.004f32.powi(2)
    }).count();
    if audible < 60 { return Err("quiet".into()); }
    if clipped * 33 > samples.len() { return Err("clipped".into()); }
    let peak = samples.iter().fold(0f32, |a,b| a.max(b.abs()));
    let gain = (0.85 / peak).min(8.);
    for s in &mut samples { *s *= gain; }
    if rate == 16000 { samples = upsample(&samples); }
    let encoder = MimiEncoder::from_file(bundle.join("model.safetensors"))?;
    let latents = encoder.encode(&samples)?;
    samples.fill(0.);
    let frames = latents.len() / 32;
    if !(38..=63).contains(&frames) || latents.len() != frames * 32 ||
        !latents.iter().all(|v| v.is_finite()) { return Err("profile".into()); }
    let mut out = io::stdout().lock();
    out.write_all(b"PKV1").map_err(|_| "closed")?;
    out.write_all(&(frames as u32).to_be_bytes()).map_err(|_| "closed")?;
    for value in latents { out.write_all(&value.to_le_bytes()).map_err(|_| "closed")?; }
    out.flush().map_err(|_| "closed".into())
}

fn profile(reader: &mut impl Read) -> Result<Vec<f32>, String> {
    let mut header = [0u8;8];
    reader.read_exact(&mut header).map_err(|_| "profile")?;
    let frames = u32::from_be_bytes(header[4..].try_into().unwrap()) as usize;
    if &header[..4] != b"PKV1" || !(38..=63).contains(&frames) {return Err("profile".into());}
    let mut pcm = vec![0u8;frames*32*4];
    reader.read_exact(&mut pcm).map_err(|_| "profile")?;
    let values: Vec<f32> = pcm.chunks_exact(4).map(|v| f32::from_le_bytes(v.try_into().unwrap())).collect();
    if !values.iter().all(|v|v.is_finite()) {return Err("profile".into());}
    Ok(values)
}

fn run() -> Result<(), String> {
    let bundle = std::env::args_os().nth(1).ok_or("bundle")?;
    let mut pipe = io::stdin().lock();
    let personal = match std::env::args().nth(2).as_deref() {
        Some("encode16") => { drop(pipe); return encode(Path::new(&bundle), 16000); }
        Some("encode24") => { drop(pipe); return encode(Path::new(&bundle), 24000); }
        Some("personal") => Some(profile(&mut pipe)?),
        Some(_) => return Err("operation".into()),
        None => None,
    };
    let input: Request = serde_json::from_reader(pipe.take(512 * 1024))
        .map_err(|_| "request")?;
    if !matches!(input.voice.as_str(), "f" | "m" | "mine") ||
        (input.voice == "mine") != personal.is_some() ||
        !matches!(input.language.as_str(), "auto" | "ru" | "en") ||
        input.chunks.is_empty() || input.chunks.len() > 4096 {
        return Err("options".into());
    }
    let frontend = PokkaFrontend::from_bundle_dir(&bundle)?;
    let model = PokkaModel::from_dir(&bundle, true)?;
    let mut out = io::stdout().lock();
    let mut lang = "ru";
    let mut emitted = false;
    for (index, text) in input.chunks.iter().enumerate() {
        lang = language(text, &input.language, lang);
        let preset = match (lang, input.voice.as_str()) {
            ("ru", "m") => "ru",
            ("ru", _) => "ru-f",
            (_, "m") => "en-us-m",
            _ => "en-us-f",
        };
        let variety = (lang == "en").then_some("en-US");
        let (frames, latents) = match &personal {
            Some(data) => (data.len() / 32, data.as_slice()),
            None => model.resolve_voice(preset, None)?,
        };
        for (part, _) in frontend.split_text_for_tts(text, lang, variety, 110) {
            if !part.chars().any(|c| c.is_alphanumeric()) { continue; }
            let ids = frontend.encode(lang, &part, variety);
            if ids.len() > 384 { return Err("tokens".into()); }
            let mut trim = StreamSilenceTrimmer::new(120);
            let mut connected = true;
            let params = GenParams { seed: 470 + index as u64, max_steps: 360,
                                     chunk_frames: 4, ..GenParams::default() };
            model.stream_until(&ids, latents, frames, &params, None, |pcm| {
                if connected {
                    if let Some(audio) = trim.push(pcm) {
                        emitted |= !audio.is_empty();
                        connected = write_audio(&mut out, index, &audio).is_ok();
                    }
                }
                connected
            });
            if !connected { return Err("closed".into()); }
            if let Some(audio) = trim.finish() {
                emitted |= !audio.is_empty();
                write_audio(&mut out, index, &audio).map_err(|_| "closed")?;
            }
            // Pause between fragments, keeping memory independent of text length.
            write_audio(&mut out, index, &[0.; 2400]).map_err(|_| "closed")?;
        }
    }
    if !emitted { return Err("empty".into()); }
    out.write_all(&(-1i32).to_be_bytes()).and_then(|_| out.write_all(&0i32.to_be_bytes()))
        .and_then(|_| out.flush()).map_err(|_| "closed".into())
}

fn main() {
    // Android's application process can disappear without a lifecycle callback.
    #[cfg(target_os = "android")]
    unsafe {
        extern "C" { fn getppid() -> i32; fn prctl(op: i32, arg: u64, a: u64, b: u64, c: u64) -> i32; }
        let parent = getppid();
        if parent <= 1 || prctl(1, 9, 0, 0, 0) != 0 || getppid() != parent {
            std::process::exit(70);
        }
    }
    std::panic::set_hook(Box::new(|_| {}));
    if let Err(reason) = run() {
        std::process::exit(match reason.as_str() { "quiet" => 2, "clipped" => 3, _ => 1 });
    }
}
