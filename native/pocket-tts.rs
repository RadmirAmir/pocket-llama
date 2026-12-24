//! One private synthesis session per process. Only a directory is passed in argv.
//! stdin holds one bounded UTF-8 request. stdout holds (part, byte count) in
//! network order followed by signed 16-bit little-endian PCM, mono at 24 kHz.
use pokka_core::{GenParams, PokkaFrontend, PokkaModel, StreamSilenceTrimmer};
use serde::Deserialize;
use std::io::{self, Read, Write};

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

fn run() -> Result<(), String> {
    let bundle = std::env::args_os().nth(1).ok_or("bundle")?;
    let input: Request = serde_json::from_reader(io::stdin().lock().take(512 * 1024))
        .map_err(|_| "request")?;
    if !matches!(input.voice.as_str(), "f" | "m") ||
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
        let (frames, latents) = model.resolve_voice(preset, None)?;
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
    if run().is_err() { std::process::exit(1); }
}
