//! Calendar values only. A dotted price without a year is not a date.
use super::count::{say, Case, Gender};

pub(super) const MONTHS: [&str; 12] = [
    "января",
    "февраля",
    "марта",
    "апреля",
    "мая",
    "июня",
    "июля",
    "августа",
    "сентября",
    "октября",
    "ноября",
    "декабря",
];

pub(super) fn parse(text: &str, en: bool) -> Option<(usize, usize, usize)> {
    let mut parts = text.split(['.', '/', '-']);
    let first = parts.next()?;
    let a = first.parse::<usize>().ok()?;
    let b = parts.next()?.parse::<usize>().ok()?;
    let c = parts.next()?.parse::<usize>().ok()?;
    let (day, month, year) = if first.len() == 4 {
        (c, b, a)
    } else if en && text.contains('/') && a <= 12 && b > 12 {
        (b, a, c)
    } else {
        (a, b, c)
    };
    valid(day, month, year).then_some((day, month, year))
}

pub(super) fn valid(day: usize, month: usize, year: usize) -> bool {
    let limit = match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 if year.is_multiple_of(400) || (year.is_multiple_of(4) && !year.is_multiple_of(100)) => {
            29
        }
        2 => 28,
        _ => return false,
    };
    day != 0 && day <= limit && (1000..=2099).contains(&year)
}

#[derive(Clone, Copy)]
pub(super) enum Ending {
    Of,
    On,
    To,
    In,
    Masc,
    Fem,
    FemAcc,
    FemOblique,
    Plural,
    PluralOf,
}
use Ending::*;

// Only the last part of a compound ordinal inflects. Examples include
// 1800 (тысяча восьмисотый) and 1801 (тысяча восемьсот первый).
pub(super) fn ordinal(n: usize, case: Ending) -> String {
    let stem = match n {
        1 => "перв",
        2 => "втор",
        3 => {
            return match case {
                Of => "третьего",
                On => "третье",
                To => "третьему",
                In => "третьем",
                Masc => "третий",
                Fem => "третья",
                FemAcc => "третью",
                FemOblique => "третьей",
                Plural => "третьи",
                PluralOf => "третьих",
            }
            .to_owned()
        }
        4 => "четвёрт",
        5 => "пят",
        6 => "шест",
        7 => "седьм",
        8 => "восьм",
        9 => "девят",
        10 => "десят",
        11 => "одиннадцат",
        12 => "двенадцат",
        13 => "тринадцат",
        14 => "четырнадцат",
        15 => "пятнадцат",
        16 => "шестнадцат",
        17 => "семнадцат",
        18 => "восемнадцат",
        19 => "девятнадцат",
        20 => "двадцат",
        30 => "тридцат",
        40 => "сороков",
        50 => "пятидесят",
        60 => "шестидесят",
        70 => "семидесят",
        80 => "восьмидесят",
        90 => "девяност",
        100 => "сот",
        200 => "двухсот",
        300 => "трёхсот",
        400 => "четырёхсот",
        500 => "пятисот",
        600 => "шестисот",
        700 => "семисот",
        800 => "восьмисот",
        900 => "девятисот",
        1000 => "тысячн",
        2000 => "двухтысячн",
        21..=2099 => {
            // Multiples of 10, 100 and 1000 without a leading group are handled above.
            let last = if n >= 1000 {
                n % 1000
            } else if n >= 100 {
                n % 100
            } else {
                n % 10
            };
            let prefix = say((n - last) as u64, Gender::M, Case::Plain);
            return format!("{} {}", prefix, ordinal(last, case));
        }
        _ => unreachable!(),
    };
    let end = match case {
        Of => "ого",
        On => "ое",
        To => "ому",
        In => "ом",
        Masc if matches!(n, 2 | 6 | 7 | 8 | 40) => "ой",
        Masc => "ый",
        Fem => "ая",
        FemAcc => "ую",
        FemOblique => "ой",
        Plural => "ые",
        PluralOf => "ых",
    };
    format!("{stem}{end}")
}

pub(super) fn day(n: usize, before: &str) -> String {
    let ending = match before {
        "к" | "ко" => To,
        "на" | "по" | "дата" | "сегодня" | "завтра" | "вчера" | "" => On,
        _ => Of,
    };
    ordinal(n, ending)
}

pub(super) fn date(day_num: usize, month: usize, yr: usize, before: &str) -> String {
    format!(
        "{} {} {} года",
        day(day_num, before),
        MONTHS[month - 1],
        ordinal(yr, Of)
    )
}

pub(super) fn value(n: usize, before: &str, next: &str, suffix: &str) -> Option<(String, bool)> {
    if (1..=31).contains(&n) && MONTHS.contains(&next) {
        return Some((day(n, before), false));
    }
    if !(1000..=2099).contains(&n) {
        return None;
    }
    let ending = match next {
        "году" => {
            if matches!(before, "к" | "ко") {
                To
            } else {
                In
            }
        }
        "год" => Masc,
        "" if matches!(before, "в" | "во")
            && n >= 1900
            && (suffix.is_empty() || suffix.starts_with(['.', ',', ';', '!', '?', ')'])) =>
        {
            In
        }
        "годах" => In,
        "годы" => Masc,
        "годов" => Of,
        "г" if matches!(before, "вес" | "масса" | "весит") => return None,
        "года" => Of,
        "г" if suffix.starts_with('.') => match before {
            "в" | "во" => In,
            "к" | "ко" => To,
            _ => Of,
        },
        "по" if before == "с" && followed_by_year(suffix) => Of,
        _ if MONTHS.contains(&before) => {
            return Some((format!("{} года", ordinal(n, Of)), false));
        }
        _ => return None,
    };
    let mut out = ordinal(n, ending);
    if next == "г" {
        out.push_str(if matches!(ending, Of) {
            " года"
        } else {
            " году"
        });
        return Some((out, true));
    }
    Some((out, false))
}

fn followed_by_year(rest: &str) -> bool {
    let mut words = rest.split_whitespace();
    let Ok(n) = words.next().unwrap_or("").parse::<usize>() else {
        return false;
    };
    (1000..=2099).contains(&n)
        && words
            .next()
            .is_some_and(|w| w.starts_with("год") || w == "г.")
}

pub(super) fn years(
    a: u64,
    b: u64,
    next: &str,
    before: &str,
    suffix: &str,
    width: usize,
) -> Option<(String, usize)> {
    if !(1000..=2099).contains(&a) || b > 2099 {
        return None;
    }
    let ending = match next {
        "годах" => In,
        "годы" => Masc,
        "годов" => Of,
        "гг" if suffix.starts_with('.') => match before {
            "в" | "во" => In,
            "за" | "на" => Masc,
            _ => Of,
        },
        _ => return None,
    };
    let mut text = format!(
        "{} — {}",
        ordinal(a as usize, ending),
        ordinal(b as usize, ending)
    );
    let mut skip = 0;
    if next == "гг" {
        text.push_str(match ending {
            In => " годах",
            Masc => " годы",
            _ => " годов",
        });
        // Include spaces and abbreviation but keep a final full stop.
        skip = width + super::period(suffix);
    }
    Some((text, skip))
}

// Only accept complete inflection markers. "7-этажный" is a different construction.
pub(super) fn suffixed(n: u64, before: &str, right: &str) -> Option<(String, usize)> {
    if !(1..=2099).contains(&n) {
        return None;
    }
    let tail = right.strip_prefix('-')?;
    let end = tail
        .find(|c: char| !c.is_alphabetic())
        .unwrap_or(tail.len());
    let rest = &tail[end..];
    if rest.starts_with(|c: char| c.is_alphanumeric() || matches!(c, '_' | '-')) {
        return None;
    }
    let noun = super::after(rest).0.to_lowercase();
    let ending = match &tail[..end] {
        "го" | "ого" => Of,
        "му" | "ому" => To,
        "м" | "ом" | "ем" if matches!(before, "в" | "во" | "на" | "о" | "об" | "при") => {
            In
        }
        "й" if matches!(before, "к" | "по" | "от" | "до" | "из" | "с" | "на" | "в")
            && (super::units::gender(&noun) == Gender::F
                || noun.ends_with("ой")
                || noun.ends_with("ей")) =>
        {
            FemOblique
        }
        "й" | "ый" | "ий" | "ой" if !noun.is_empty() || !before.is_empty() => Masc,
        "я" | "ая" if !noun.is_empty() || !before.is_empty() => Fem,
        "ю" | "ую" => FemAcc,
        "х" | "ых" | "их" => PluralOf,
        "е" if matches!(noun.as_str(), "годы" | "классы" | "места" | "дни") => {
            Plural
        }
        "ые" | "ие" => Plural,
        "е" | "ое" => On,
        _ => return None,
    };
    Some((ordinal(n as usize, ending), end + 1))
}
