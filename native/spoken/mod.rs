//! Spoken expansions for short reader and summary chunks. The original text,
//! page and citation positions and language selection all precede this step.
mod calendar;
mod count;
mod english;
#[cfg(test)]
mod tests;
mod units;

use self::count::{code_digits, decimal, digits, say, Case, Gender};
use regex::{Captures, Regex};
use std::borrow::Cow;
use std::sync::OnceLock;

fn spans() -> &'static Regex {
    static SPANS: OnceLock<Regex> = OnceLock::new();
    SPANS.get_or_init(|| {
        const PATTERN: &str = concat!(
            r"(?i)(?P<opaque>(?:https?://|www\.)\S+|\S+@\S+)",
            r"|(?P<address>\b(?:ул|г|д|кв)[.])",
            r"|(?P<phone>(?:[+]7|8)(?:[ \u{a0}\u{202f}]*|[-‑–])(?:[(][0-9]{3}[)]|[0-9]{3})[ \u{a0}\u{202f}‑–-]?[0-9]{3}[ \u{a0}\u{202f}‑–-]?[0-9]{2}[ \u{a0}\u{202f}‑–-]?[0-9]{2})",
            r"|(?P<date>[0-9]{4}-[0-9]{2}-[0-9]{2}|[0-9]{1,2}[.][0-9]{1,2}[.][0-9]{4}|[0-9]{1,2}/[0-9]{1,2}/[0-9]{4})",
            r"|(?P<time>[0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?)",
            r"|(?P<code>[0-9]+(?:-[0-9]+){2,}|[0-9]+(?:[.][0-9]+){2,}|[0-9]+(?:/[0-9]+)+)",
            r"|(?P<range>(?P<low>[0-9]{1,6}) *[-–—] *(?P<high>[0-9]{1,6}))",
            r"|(?P<sign>№{1,2} *|[+−-]?)(?P<prefix>[₽$€] *)?(?P<int>[0-9]{1,3}(?:,[0-9]{3})+[.][0-9]+|[0-9]{1,3}(?:,[0-9]{3}){2,}|[0-9]{1,3}(?: [0-9]{3})+|[0-9]+)(?:[.,](?P<frac>[0-9]+))?",
        );
        Regex::new(PATTERN).expect("static speech spans")
    })
}

fn after(s: &str) -> (&str, usize) {
    let text = s.trim_start();
    let len = if text.starts_with("км/ч") || text.starts_with("km/h") {
        text.chars().take(4).map(char::len_utf8).sum()
    } else if text.starts_with('°') {
        text.chars()
            .take(2)
            .take_while(|c| matches!(c, '°' | 'C' | 'С' | 'с' | 'c'))
            .map(char::len_utf8)
            .sum()
    } else if text.starts_with(['%', '₽', '$', '€']) {
        text.chars().next().map_or(0, char::len_utf8)
    } else {
        text.find(|c: char| !c.is_alphabetic())
            .unwrap_or(text.len())
    };
    let mut len = len;
    if let Some(power) = text[len..].chars().next() {
        if matches!(power, '²' | '³')
            || (matches!(power, '2' | '3')
                && matches!(&text[..len], "м" | "см" | "км" | "m" | "cm" | "km")
                && !text[len + 1..].starts_with(char::is_alphanumeric))
        {
            len += power.len_utf8();
        }
    }
    (&text[..len], s.len() - text.len() + len)
}

fn previous(left: &str) -> String {
    left.trim_end_matches(|c: char| c.is_whitespace() || matches!(c, ':' | '«' | '(' | '—'))
        .rsplit(|c: char| !c.is_alphabetic())
        .next()
        .unwrap_or("")
        .to_lowercase()
}

fn clock(value: &str) -> Option<String> {
    let mut parts = value.split(':');
    let hour = parts.next()?.parse::<u64>().ok()?;
    if hour >= 24 {
        return None;
    }
    let mut out = say(hour, Gender::M, Case::Plain);
    for pair in parts {
        let n = pair.parse::<u64>().ok()?;
        if n >= 60 {
            return None;
        }
        if n < 10 {
            out.push_str(" ноль");
        }
        out.push(' ');
        out.push_str(&say(n, Gender::M, Case::Plain));
    }
    Some(out)
}

// Consume a unit's internal period only. Retain punctuation before another sentence.
fn period(tail: &str) -> usize {
    if let Some(rest) = tail.strip_prefix('.') {
        if rest.trim_start().starts_with(|c: char| {
            c.is_ascii_digit() || c.is_lowercase() || matches!(c, '₽' | '$' | '€')
        }) {
            return 1;
        }
    }
    0
}

fn address(key: &str, left: &str, right: &str) -> Option<String> {
    if !right.starts_with(char::is_whitespace) {
        return None;
    }
    let word = right.trim_start();
    let before = previous(left);
    let word = match key.to_lowercase().as_str() {
        "г." if word.starts_with(char::is_uppercase)
            && !left.trim_end().ends_with(|x: char| x.is_ascii_digit()) =>
        {
            match before.as_str() {
                "в" | "во" => "городе",
                "из" | "до" => "города",
                _ => "город",
            }
        }
        "ул." if word.starts_with(char::is_uppercase) => match before.as_str() {
            "на" => "улице",
            "с" | "до" => "улицы",
            _ => "улица",
        },
        "д." if right.trim_start().starts_with(|x: char| x.is_ascii_digit()) => "дом",
        "кв." if right.trim_start().starts_with(|x: char| x.is_ascii_digit()) => "квартира",
        _ => return None,
    };

    Some(word.to_owned())
}

// A sign, a decimal separator or a measurement is not part of a code.
// Only use digit-by-digit reading after an explicit label. The same hyphens
// elsewhere often mean a range, date, part number or version.
fn follows_code_label(left: &str, english: bool, length: usize) -> bool {
    let earlier_word = |n| {
        left.rsplit(|c: char| !c.is_alphabetic())
            .filter(|s| !s.is_empty())
            .nth(n)
            .unwrap_or("")
            .to_lowercase()
    };
    match previous(left).as_str() {
        "issn" => length == 8,
        "isbn" => matches!(length, 10 | 13),
        "code" | "pin" | "otp" | "passcode" | "postcode" | "zip" => english,
        "is" if english => matches!(
            earlier_word(1).as_str(),
            "code" | "pin" | "otp" | "passcode" | "postcode"
        ),
        "пин" | "код" | "пароль" | "телефон" | "индекс" => !english,
        "подтверждения" | "доступа" | "проверки" | "входа" if !english => {
            match earlier_word(1).as_str() {
                "код" => true,
                "для" => earlier_word(2) == "код",
                _ => false,
            }
        }
        _ => false,
    }
}

fn labeled_digits(value: &str, left: &str, right: &str, english: bool) -> Option<String> {
    if !(3..=18).contains(&value.len())
        || right.starts_with(char::is_alphanumeric)
        || right.starts_with(['-', '–', '—'])
        || right.trim_start().starts_with(['%', '₽', '$', '€'])
        || !value.bytes().all(|c| c.is_ascii_digit() || c == b'-')
    {
        return None;
    }
    let parts = value.split('-');
    let length = value.bytes().filter(u8::is_ascii_digit).count();
    if !(3..=13).contains(&length)
        || (value.contains('-') && length < 5)
        || parts.clone().any(|s| s.is_empty())
        || !follows_code_label(left, english, length)
    {
        return None;
    }
    let digits = |s: &str| {
        if english {
            pokka_core::normalizer::en_digits_to_words(s)
        } else {
            code_digits(s)
        }
    };
    // A long run of identical syllables can lose a digit in synthesis.
    // In this case use pairs, counting from the right, and read repeated
    // nonzero pairs as numbers. Keep both zeros in "00".
    let speak = |s: &str| {
        if !s
            .as_bytes()
            .windows(4)
            .any(|w| w.iter().all(|d| *d == w[0]))
        {
            return digits(s);
        }
        let mut groups = Vec::with_capacity(s.len().div_ceil(2));
        let mut end = s.len();
        while end > 0 {
            let start = end.saturating_sub(2);
            let pair = &s[start..end]; // validated ASCII digits
            let bytes = pair.as_bytes();
            groups.push(
                if bytes.len() == 2 && bytes[0] == bytes[1] && bytes[0] != b'0' {
                    let n = 11 * u64::from(bytes[0] - b'0');
                    if english {
                        pokka_core::normalizer::en_int_to_words(n.into(), "minus")
                    } else {
                        say(n, Gender::M, Case::Plain)
                    }
                } else {
                    digits(pair)
                },
            );
            end = start;
        }
        groups.reverse();
        groups.join(", ")
    };
    Some(parts.map(speak).collect::<Vec<_>>().join(", "))
}

fn telephone(value: &str) -> Option<String> {
    let number = value
        .chars()
        .filter(char::is_ascii_digit)
        .collect::<String>();

    if number.len() != 11 {
        return None;
    }
    let plus = if value.starts_with('+') {
        "плюс "
    } else {
        ""
    };
    let groups = [
        &number[..1],
        &number[1..4],
        &number[4..7],
        &number[7..9],
        &number[9..],
    ];

    Some(format!(
        "{plus}{}",
        groups
            .into_iter()
            .map(code_digits)
            .collect::<Vec<_>>()
            .join(", ")
    ))
}

fn append_scale(out: &mut String, unit: &str, right: &str, mut skip: usize) -> usize {
    skip += period(&right[skip..]);
    if matches!(
        unit,
        "л" | "мл" | "км" | "м" | "мб" | "кб" | "гб" | "руб" | "₽"
    ) {
        if let Some(rate) = right[skip..].strip_prefix('/') {
            let (time, count) = after(rate);
            let duration = match time {
                "с" | "сек" => " в секунду",
                "мин" => " в минуту",
                "ч" => " в час",
                _ => return skip,
            };
            out.push_str(duration);
            skip += count + 1;
            skip += period(&right[skip..]);
        }
    }
    if matches!(unit, "тыс" | "млн" | "млрд") {
        let (suffix, width) = after(&right[skip..]);
        if let Some((_, forms)) = units::unit(&suffix.to_lowercase()) {
            out.push(' ');
            out.push_str(forms[2]);
            skip += width;
            skip += period(&right[skip..]);
        }
    }
    skip
}

fn range(c: &Captures<'_>, left: &str, right: &str) -> Option<(String, usize)> {
    let before = previous(left);
    let (word, skip) = after(right);
    let next = word.to_lowercase();
    // Expand only increasing ranges with a known unit. Room and order
    // numbers, years, versions and hyphenated codes are not measurements.
    if next == "г" {
        return None;
    }
    let a = c.name("low")?.as_str();
    let b = c.name("high")?.as_str();
    let low = a.parse::<u64>().ok()?;
    let high = b.parse::<u64>().ok()?;
    if low >= high || a.starts_with('0') && a.len() > 1 || b.starts_with('0') {
        return None;
    }
    if let Some(phrase) = calendar::years(low, high, &next, &before, &right[skip..], skip) {
        return Some(phrase);
    }
    let case = units::case(&before);
    let link = if before == "от" { "до" } else { "—" };
    // A fully written duration stays in the author's case and number.
    if matches!(
        next.as_str(),
        "дня"
            | "дней"
            | "недели"
            | "недель"
            | "месяца"
            | "месяцев"
            | "часа"
            | "часов"
            | "минуты"
            | "минут"
            | "секунды"
            | "секунд"
            | "раза"
            | "раз"
    ) {
        let gender = units::gender(&next);
        return Some((
            format!(
                "{} {link} {}",
                say(low, gender, case),
                say(high, gender, case)
            ),
            0,
        ));
    }
    let (gender, _) = units::unit(&next)?;
    let one = say(low, gender, case);
    let two = units::value(high, None, case, &next)?;

    let mut phrase = format!("{one} {link} {two}");
    let tail = append_scale(&mut phrase, &next, right, skip);
    Some((phrase, tail))
}

fn date(value: &str, left: &str, right: &str, english: bool) -> Option<(String, usize)> {
    if right.starts_with(char::is_alphabetic) {
        return None;
    }
    let (d, m, y) = calendar::parse(value, english)?;
    if english {
        // The upstream reader defaults to day/month. Keep that behavior
        // for ambiguous dates, repairing only unambiguous dates.
        return (value.contains('/') && d > 12).then(|| (format!("{y:04}-{m:02}-{d:02}"), 0));
    }

    let (word, skip) = after(right);
    let next = word.to_lowercase();
    let rest = &right[skip..];
    let mut tail = 0;
    if next == "года" {
        tail = skip;
    }
    if next == "г" && rest.starts_with('.') {
        tail = skip + period(rest);
    }
    Some((calendar::date(d, m, y, &previous(left)), tail))
}

fn number(c: &Captures<'_>, left: &str, right: &str, english: bool) -> Option<(String, usize)> {
    let raw = c.name("int")?.as_str();
    let sign = c.name("sign")?.as_str().trim();
    let prefix = c.name("prefix").map_or("", |s| s.as_str().trim());
    // Do not match a trailing group of zeroes inside a large amount as a code.
    // A single comma stays a possible decimal separator in Russian.
    let (raw, frac) = match raw.split_once('.') {
        Some((major, minor)) => (major, Some(minor)),
        None => (raw, c.name("frac").map(|s| s.as_str())),
    };
    let is_digits = raw.starts_with('0') && raw.len() > 1;
    let plain = raw.replace([' ', ','], "");
    if matches!(sign, "№" | "№№") {
        if !prefix.is_empty() || frac.is_some() || right.starts_with(char::is_alphanumeric) {
            return None;
        }
        if english {
            let value = if is_digits {
                pokka_core::normalizer::en_digits_to_words(&plain)
            } else {
                plain
            };
            let tag = if sign == "№" { "number" } else { "numbers" };
            return Some((format!("{tag} {value}"), 0));
        }
        let value = if is_digits || plain.len() > 12 {
            digits(&plain)
        } else {
            say(plain.parse().ok()?, Gender::M, Case::Plain)
        };
        let tag = if sign == "№" {
            "номер"
        } else {
            "номера"
        };
        return Some((format!("{tag} {value}"), 0));
    }
    if english {
        if !prefix.is_empty() || !sign.is_empty() {
            return None;
        }
        let source = c.get(0)?.as_str();
        if let Some(pair) = english::measurement(source, right) {
            return Some(pair);
        }
        return english::number(&plain, frac, source.contains(','), left, right);
    }

    let before = previous(left);
    let (word, mut skip) = after(right);
    let next = word.to_lowercase();
    let rest = &right[skip..];

    let attached = right.starts_with(char::is_alphabetic);
    let unit = if !prefix.is_empty() {
        prefix
    } else if next == "с"
        && (attached
            || matches!(
                before.as_str(),
                "через"
                    | "за"
                    | "мин"
                    | "минут"
                    | "минуты"
                    | "осталось"
                    | "длительность"
                    | "пауза"
                    | "время"
                    | "таймер"
                    | "таймаут"
                    | "секундомер"
            ))
        && (rest.is_empty()
            || rest.starts_with(['.', ',', '!', '?', ';', ')'])
            || rest.trim().is_empty())
    {
        // Do not turn the preposition in "2 с половиной" into seconds.
        "сек"
    } else {
        next.as_str()
    };
    let has_unit = units::unit(unit).is_some();
    if attached && (!has_unit || !prefix.is_empty()) {
        return None;
    }
    if right.starts_with('-')
        && !is_digits
        && frac.is_none()
        && sign.is_empty()
        && prefix.is_empty()
    {
        if let Some(phrase) = calendar::suffixed(plain.parse().ok()?, &before, right) {
            return Some(phrase);
        }
    }
    if right.starts_with(|c: char| matches!(c, '-' | '–' | '—'))
        && right.chars().nth(1).is_some_and(|c| c.is_alphabetic())
    {
        return None;
    }
    let signed = match sign {
        "-" | "−" => "минус ",
        "+" => "плюс ",
        _ => "",
    };
    if is_digits && !(next == "коп" && raw.len() <= 2)
        || plain.len() > 12
        || matches!(
            before.as_str(),
            "пин" | "код" | "пароль" | "телефон" | "индекс"
        ) && plain.len() >= 3
    {
        if frac.is_some() || !prefix.is_empty() || attached {
            return None;
        }
        return Some((format!("{signed}{}", digits(&plain)), 0));
    }
    let n = plain.parse::<u64>().ok()?;
    let case = units::case(&before);
    if frac.is_none() && prefix.is_empty() && sign.is_empty() {
        if let Ok(number) = usize::try_from(n) {
            if let Some((out, tail)) = calendar::value(number, &before, &next, rest) {
                return Some((out, if tail { skip + period(rest) } else { 0 }));
            }
        }
    }
    // A year followed by a dot may be an abbreviation, not a measurement.
    if next == "г"
        && rest.starts_with('.')
        && (1000..3000).contains(&n)
        && !matches!(before.as_str(), "масса" | "вес" | "весит")
    {
        return None;
    }
    let mut out = if !prefix.is_empty() && matches!(next.as_str(), "тыс" | "млн" | "млрд")
    {
        let value = units::value(n, frac, case, &next)?;
        let (_, currency) = units::unit(prefix)?;
        skip += period(rest);
        format!("{value} {}", currency[2])
    } else if let Some(mut value) = units::value(n, frac, case, unit) {
        if prefix.is_empty() {
            skip = append_scale(&mut value, unit, right, skip);
        } else {
            skip = 0;
        }
        value
    } else {
        skip = 0;
        if let Some(fraction) = frac {
            decimal(n, fraction, case)
        } else {
            say(n, units::gender(&next), case)
        }
    };
    out.insert_str(0, signed);
    Some((out, skip))
}

// Slash pairs can be dates, apartment numbers or identifiers. Only read
// proper fractions with an explicit context. Leave unmarked codes alone.
fn fraction(text: &str, left: &str, right: &str) -> Option<(String, usize)> {
    let (a, b) = text.split_once('/')?;
    if a.starts_with('0') || b.starts_with('0') {
        return None;
    }
    let numerator = a.parse::<u64>().ok()?;
    let denominator = b.parse::<usize>().ok()?;
    if denominator > 99 || numerator >= denominator as u64 {
        return None;
    }
    let noun = after(right).0.to_lowercase();
    let before = previous(left);
    if !matches!(
        noun.as_str(),
        "длины"
            | "ширины"
            | "высоты"
            | "площади"
            | "литра"
            | "стакана"
            | "объёма"
            | "объема"
            | "часа"
            | "килограмма"
            | "суммы"
            | "бюджета"
            | "порции"
    ) && !matches!(
        before.as_str(),
        "доля" | "дробь" | "равно" | "составляет" | "составляют"
    ) {
        return None;
    }
    let case = units::case(&before);
    let ending = if count::form(numerator, Case::Plain) == 0 {
        match case {
            Case::Acc => calendar::Ending::FemAcc,
            Case::Gen => calendar::Ending::FemOblique,
            Case::Plain => calendar::Ending::Fem,
        }
    } else {
        calendar::Ending::PluralOf
    };
    Some((
        format!(
            "{} {}",
            say(numerator, Gender::F, case),
            calendar::ordinal(denominator, ending)
        ),
        0,
    ))
}

fn expand(c: &Captures<'_>, left: &str, right: &str, english: bool) -> Option<(String, usize)> {
    if c.name("opaque").is_some() {
        return None;
    }
    if left.ends_with(|ch: char| ch.is_alphanumeric() || matches!(ch, '_' | '/' | '\\'))
        || right.starts_with(|ch: char| ch.is_ascii_digit() || matches!(ch, '_' | '/' | '\\'))
        || right
            .strip_prefix('.')
            .is_some_and(|s| s.starts_with(|c: char| c.is_alphanumeric()))
        || left
            .strip_suffix('.')
            .is_some_and(|s| s.ends_with(|c: char| c.is_alphanumeric()))
    {
        return None;
    }
    if c.name("code").is_some() || c.name("range").is_some() || c.name("int").is_some() {
        if let Some(words) = labeled_digits(c.get(0)?.as_str(), left, right, english) {
            return Some((words, 0));
        }
    }
    if let Some(code) = c.name("code") {
        if english {
            return None;
        }
        return fraction(code.as_str(), left, right);
    }
    if let Some(key) = c.name("address") {
        if english {
            return None;
        }
        return Some((address(key.as_str(), left, right)?, 0));
    }
    if let Some(phone) = c.name("phone") {
        if english || right.starts_with(char::is_alphabetic) {
            return None;
        }
        return Some((telephone(phone.as_str())?, 0));
    }
    if c.name("range").is_some() {
        return if english { None } else { range(c, left, right) };
    }
    if let Some(value) = c.name("date") {
        return date(value.as_str(), left, right, english);
    }
    if let Some(t) = c.name("time") {
        if english || right.starts_with(char::is_alphanumeric) {
            return None;
        }
        return Some((clock(t.as_str())?, 0));
    }

    number(c, left, right, english)
}

/// No work on ordinary prose. Regexes operate on one bounded input phrase at
/// a time, never across the full recording. Every replacement is local.
pub(super) fn prepare<'a>(text: &'a str, lang: &str) -> Cow<'a, str> {
    if !text.bytes().any(|b| b.is_ascii_digit())
        && !(lang == "ru" && (text.contains("г.") || text.contains("ул.")))
    {
        return Cow::Borrowed(text);
    }
    let en = lang == "en";
    let mut out = String::new();
    let mut cursor = 0;
    for c in spans().captures_iter(text) {
        let m = c.get(0).expect("full match");
        if m.start() < cursor {
            continue;
        }
        if let Some((words, extra)) = expand(&c, &text[..m.start()], &text[m.end()..], en) {
            out.push_str(&text[cursor..m.start()]);
            out.push_str(&words);
            cursor = m.end() + extra;
        }
    }
    if cursor == 0 {
        return Cow::Borrowed(text);
    }
    out.push_str(&text[cursor..]);
    Cow::Owned(out)
}
