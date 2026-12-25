//! Cover gaps around the bundled English normalizer. Keep its existing
//! readings for currency, times, decimals and month-first dates.
use pokka_core::normalizer::{en_digits_to_words, en_ordinal_to_words};

const MONTHS: [&str; 12] = [
    "January",
    "February",
    "March",
    "April",
    "May",
    "June",
    "July",
    "August",
    "September",
    "October",
    "November",
    "December",
];

fn named_date(day: usize, left: &str, right: &str) -> Option<(String, usize)> {
    // March and May can also be verbs. Require date-like context.
    let (name, width) = super::after(right);
    let m = MONTHS
        .iter()
        .position(|month| name.eq_ignore_ascii_case(month))?;
    let suffix = &right[width..];
    if suffix.starts_with(char::is_alphanumeric) || !right.starts_with(char::is_whitespace) {
        return None;
    }
    let before = super::previous(left);
    let year = suffix
        .trim_start()
        .split(|c: char| !c.is_ascii_digit())
        .next()
        .unwrap_or("");
    let yr = match year.len() {
        4 => year.parse::<usize>().ok()?,
        // Absent year. Permit the leap day but reject 31 April etc.
        _ => 2000,
    };
    if matches!(m, 2 | 4)
        && !matches!(
            before.as_str(),
            "the" | "on" | "by" | "from" | "until" | "of"
        )
        && year.len() != 4
        && !suffix.trim_start().is_empty()
    {
        return None;
    }
    if !super::calendar::valid(day, m + 1, yr) {
        return None;
    }
    let article = if before == "the" { "" } else { "the " };
    Some((
        format!(
            "{article}{} of {}",
            en_ordinal_to_words(day as i128),
            MONTHS[m]
        ),
        width,
    ))
}

pub(super) fn measurement(value: &str, right: &str) -> Option<(String, usize)> {
    if !right.starts_with(char::is_whitespace) {
        return None;
    }
    let (unit, width) = super::after(right);
    // The bundled normalizer handles m² and m³ but leaves the power
    // after centimeters. Spell out only the forms it does not recognize.
    let singular = value == "1";
    let spoken = match unit {
        "m2" => "m²",
        "m3" => "m³",
        "km2" => "km²",
        "cm2" | "cm²" => {
            if singular {
                "square centimeter"
            } else {
                "square centimeters"
            }
        }
        "cm3" | "cm³" => {
            if singular {
                "cubic centimeter"
            } else {
                "cubic centimeters"
            }
        }
        "mi" => {
            if singular {
                "mile"
            } else {
                "miles"
            }
        }
        _ => return None,
    };
    Some((format!("{value} {spoken}"), width))
}

pub(super) fn number(
    raw: &str,
    frac: Option<&str>,
    comma: bool,
    left: &str,
    right: &str,
) -> Option<(String, usize)> {
    if let Some(tail) = frac {
        // The span matcher also accepts decimal commas for Russian.
        // "1,100th" in English is a single ordinal with a grouping comma.
        if comma
            && tail.len() == 3
            && raw.len() <= 3
            && !raw.starts_with('0')
            && right.starts_with(char::is_alphabetic)
        {
            let (ending, width) = super::after(right);
            let n = format!("{raw}{tail}").parse::<i128>().ok()?;
            let expected = match (n % 100, n % 10) {
                (11..=13, _) => "th",
                (_, 1) => "st",
                (_, 2) => "nd",
                (_, 3) => "rd",
                _ => "th",
            };
            if ending.eq_ignore_ascii_case(expected) {
                return Some((en_ordinal_to_words(n), width));
            }
        }
        return None;
    }
    if right.starts_with(char::is_alphanumeric)
        || right
            .strip_prefix(['-', '–', '—'])
            .is_some_and(|s| s.starts_with(char::is_alphanumeric))
    {
        return None;
    }
    if raw.len() <= 2 {
        if let Some(date) = named_date(raw.parse().ok()?, left, right) {
            return Some(date);
        }
    }
    if raw.starts_with('0') && raw.len() > 1 {
        return Some((en_digits_to_words(raw), 0));
    }
    None
}
