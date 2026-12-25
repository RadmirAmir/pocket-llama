//! Compare the pinned Pokka frontend with and without Pocket's spoken expansions.
//! Build only in the local benchmark workspace beside native/spoken. No audio or model inference.
#[cfg(not(test))]
mod spoken;

#[cfg(not(test))]
fn main() -> Result<(), String> {
    use pokka_core::PokkaFrontend;
    use std::io::{self, BufRead, Write};

    let bundle = std::env::args_os().nth(1).ok_or("missing bundle")?;
    let frontend = PokkaFrontend::from_bundle_dir(&bundle)?;
    let mut out = io::BufWriter::new(io::stdout().lock());
    for line in io::stdin().lock().lines() {
        let line = line.map_err(|_| "bad input")?;
        let (lang, source) = line.split_once('\t').ok_or("expected a tab")?;
        if !matches!(lang, "ru" | "en") || source.chars().count() > 250 {
            return Err("invalid fixture".into());
        }
        let variety = if lang == "en" { Some("en-US") } else { None };
        let before = frontend.normalize(lang, source, variety);
        let prepared = spoken::prepare(source, lang);
        let after = frontend.normalize(lang, &prepared, variety);
        writeln!(out, "{before}\t{after}").map_err(|_| "closed")?;
    }
    out.flush().map_err(|_| "closed".into())
}
