// SPDX-License-Identifier: GPL-3.0-or-later
//! Independent command-line wrapper for the TinyASR file decoder.
//! See README.md for the binary PCM framing and the limits.
#![forbid(unsafe_code)]

use std::error::Error;
use std::fmt::Write as _;
use std::io::{self, ErrorKind, Read, Write};
use std::path::{Path, PathBuf};
use tinyasr::{Models, Transcription, Word, SAMPLE_RATE};

type Result<T> = std::result::Result<T, Box<dyn Error>>;
const MAX_SAMPLES: u32 = 120 * SAMPLE_RATE;
const MAX_JSON: usize = 1024 * 1024;
const MAX_WORD: usize = 4096;

struct Options {
    raw: bool,
    model: PathBuf,
    vad: PathBuf,
    lang: String,
    threads: usize,
    beam: usize,
}

impl Options {
    fn parse() -> Result<Self> {
        let mut args = std::env::args_os().skip(1);
        let mut raw = false;
        let (mut model, mut vad, mut lang, mut threads, mut beam) = (None, None, None, None, None);
        while let Some(flag) = args.next() {
            if flag == "--raw" && !raw {
                raw = true;
                continue;
            }
            if flag == "--help" {
                println!("tinyasr-cli [--raw] --model FILE.tzf --vad FILE.onnx --lang CODE [--threads 2] [--beam 4]\n\
                    --raw reads one 16 kHz mono S16LE recording from stdin and emits a JSON array.\n\
                    Default mode uses length-prefixed independent PCM blocks. See README.md.\n\
                    GPL-3.0-or-later. No warranty. See COPYING for redistribution terms.");
                std::process::exit(0);
            }
            let value = args.next().ok_or("missing flag value")?;
            match flag.to_str() {
                Some("--model") if model.is_none() => model = Some(PathBuf::from(value)),
                Some("--vad") if vad.is_none() => vad = Some(PathBuf::from(value)),
                Some("--lang") if lang.is_none() => {
                    let s = value.into_string().map_err(|_| "invalid language")?;
                    if s.is_empty() || s.len() > 48 ||
                        !s.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_') {
                        return Err("expected a single language code".into());
                    }
                    lang = Some(s);
                }
                Some("--threads") if threads.is_none() =>
                    threads = Some(value.to_str().ok_or("invalid thread count")?.parse::<usize>()?),
                Some("--beam") if beam.is_none() =>
                    beam = Some(value.to_str().ok_or("invalid beam width")?.parse::<usize>()?),
                _ => return Err("unknown or repeated flag".into()),
            }
        }
        let threads = threads.unwrap_or(2);
        let beam = beam.unwrap_or(tinyasr::DEFAULT_BEAM);
        if !(1..=4).contains(&threads) || !(1..=16).contains(&beam) {
            return Err("threads must be 1..4 and beam 1..16".into());
        }
        Ok(Self {
            raw,
            model: model.ok_or("missing --model")?,
            vad: vad.ok_or("missing --vad")?,
            lang: lang.ok_or("missing --lang")?,
            threads, beam,
        })
    }
}

fn check_weights(path: &Path, max_size: u64) -> Result<()> {
    let metadata = path.metadata()?;
    if !metadata.is_file() || !(1..=max_size).contains(&metadata.len()) {
        return Err("expected a bounded regular weights file".into());
    }
    Ok(())
}

fn read_length(input: &mut impl Read) -> Result<Option<u32>> {
    let mut h = [0; 4];
    loop {
        match input.read(&mut h[..1]) {
            Ok(0) => return Ok(None),
            Err(e) if e.kind() == ErrorKind::Interrupted => continue,
            Err(e) => return Err(e.into()),
            Ok(_) => break,
        }
    }
    input.read_exact(&mut h[1..])?;
    let samples = u32::from_le_bytes(h);
    if !(1..=MAX_SAMPLES).contains(&samples) {
        return Err("invalid PCM block size".into());
    }
    Ok(Some(samples))
}

fn json_word(out: &mut String, w: &Word, duration: f32) -> Result<()> {
    if !w.start.is_finite() || !w.end.is_finite() || w.text.len() > MAX_WORD {
        return Err("invalid decoder output".into());
    }
    // TinyASR pads partial final frames. Never emit a timestamp outside the real PCM.
    let start = w.start.max(0.0);
    let end = w.end.min(duration);
    if end <= start || w.text.trim().is_empty() {
        return Ok(());
    }
    if out.len() > 1 {
        out.push(',');
    }
    write!(out, "{{\"start\":{start},\"end\":{end},\"text\":\"")?;
    for ch in w.text.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\u{0000}'..='\u{001f}' | '\u{2028}' | '\u{2029}' =>
                write!(out, "\\u{:04x}", ch as u32)?,
            _ => out.push(ch),
        }
    }
    write!(out, "\",\"join\":{}}}", w.join)?;
    if out.len() + 2 > MAX_JSON {
        return Err("decoder response too large".into());
    }
    Ok(())
}

fn recognize(input: &mut impl Read, samples: u32, mut decoder: Transcription<'_>) -> Result<String> {
    let mut raw = vec![0u8; SAMPLE_RATE as usize * 2];
    let mut pcm = vec![0f32; SAMPLE_RATE as usize];
    let mut remaining = samples as usize;
    let duration = samples as f32 / SAMPLE_RATE as f32;
    let mut response = String::from("[");
    while remaining > 0 {
        let n = pcm.len().min(remaining);
        input.read_exact(&mut raw[..n * 2])?;
        for (v, bytes) in pcm[..n].iter_mut().zip(raw[..n * 2].chunks_exact(2)) {
            *v = i16::from_le_bytes([bytes[0], bytes[1]]) as f32 / 32768.0;
        }
        decoder.push(&pcm[..n]);
        remaining -= n;
        if remaining == 0 {
            decoder.finish();
        }
        for words in decoder.by_ref() {
            for word in &words {
                json_word(&mut response, word, duration)?;
            }
        }
    }
    response.push_str("]\n");
    Ok(response)
}

// For command-line use, stream one unframed recording without keeping all words in memory.
fn raw_recording(input: &mut impl Read, output: &mut impl Write, mut decoder: Transcription<'_>) -> Result<()> {
    let mut raw = vec![0u8; 2 * SAMPLE_RATE as usize];
    let mut pcm = vec![0f32; SAMPLE_RATE as usize];
    let mut total = 0u64;
    let mut first = true;
    output.write_all(b"[")?;
    loop {
        let mut n = 0;
        while n < raw.len() {
            match input.read(&mut raw[n..]) {
                Ok(0) => break,
                Ok(size) => n += size,
                Err(e) if e.kind() == ErrorKind::Interrupted => continue,
                Err(e) => return Err(e.into()),
            }
        }
        if n % 2 != 0 {
            return Err("incomplete S16LE sample".into());
        }
        total += (n / 2) as u64;
        if total > 6 * 3600 * u64::from(SAMPLE_RATE) {
            return Err("recording exceeds six hours".into());
        }
        for (v, bytes) in pcm.iter_mut().zip(raw[..n].chunks_exact(2)) {
            *v = i16::from_le_bytes([bytes[0], bytes[1]]) as f32 / 32768.0;
        }
        decoder.push(&pcm[..n/2]);
        if n < raw.len() {
            decoder.finish();
        }
        for words in decoder.by_ref() {
            let mut piece = String::from("[");
            for word in &words {
                json_word(&mut piece, word, total as f32 / SAMPLE_RATE as f32)?;
            }
            if piece.len() > 1 {
                if !first {
                    output.write_all(b",")?;
                }
                first = false;
                output.write_all(&piece.as_bytes()[1..])?;
            }
        }
        if n < raw.len() {
            output.write_all(b"]\n")?;
            output.flush()?;
            return Ok(());
        }
    }
}

fn run() -> Result<()> {
    let opts = Options::parse()?;
    check_weights(&opts.model, 256 * 1024 * 1024)?;
    check_weights(&opts.vad, 16 * 1024 * 1024)?;
    let mut models = Models::load_file(&opts.model, &opts.vad)?;
    models.set_threads(opts.threads);
    let make_decoder = || Transcription::new(&models, &opts.lang, opts.beam);
    let mut decoder = make_decoder()?;
    let mut input = io::stdin().lock();
    let mut output = io::stdout().lock();
    if opts.raw {
        return raw_recording(&mut input, &mut output, decoder);
    }
    output.write_all(b"READY\n")?;
    output.flush()?;
    while let Some(samples) = read_length(&mut input)? {
        let line = recognize(&mut input, samples, decoder)?;
        output.write_all(line.as_bytes())?;
        output.flush()?;
        decoder = make_decoder()?;
    }
    Ok(())
}

fn main() {
    if let Err(err) = run() {
        eprintln!("tinyasr: {err}");
        std::process::exit(1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn length_framing() {
        assert_eq!(read_length(&mut &[][..]).unwrap(), None);
        assert_eq!(read_length(&mut &MAX_SAMPLES.to_le_bytes()[..]).unwrap(), Some(MAX_SAMPLES));
        for bad in [&[1][..], &[0,0,0,0], &(MAX_SAMPLES+1).to_le_bytes(), &[255;4]] {
            assert!(read_length(&mut &bad[..]).is_err());
        }
    }

    #[test]
    fn escapes_and_clips() {
        let mut out = String::from("[");
        let word = Word { start: 0.25, end: 1.04, text: "\"世\\界\n\r\t\u{2028}".into(), join: true };
        json_word(&mut out, &word, 1.0).unwrap();
        assert_eq!(out, "[{\"start\":0.25,\"end\":1,\"text\":\"\\\"世\\\\界\\u000a\\u000d\\u0009\\u2028\",\"join\":true}");
        assert!(json_word(&mut out, &Word { start: f32::NAN, ..word }, 1.0).is_err());
    }
}
