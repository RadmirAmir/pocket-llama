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
    let limit = match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 if year.is_multiple_of(400) || (year.is_multiple_of(4) && !year.is_multiple_of(100)) => {
            29
        }
        2 => 28,
        _ => return None,
    };
    (day != 0 && day <= limit && (1900..=2099).contains(&year)).then_some((day, month, year))
}

#[derive(Clone, Copy)]
pub(super) enum Ending {
    Of,
    On,
    To,
    In,
    Year,
}
use Ending::*;

// Only calendar ordinals. For a compound ordinal only its last component changes.
fn ordinal(n: usize, case: Ending) -> String {
    let stem = match n {
        1 => "перв",
        2 => "втор",
        3 => {
            return match case {
                Of => "третьего",
                On => "третье",
                To => "третьему",
                In => "третьем",
                Year => "третий",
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
        1900 => "тысяча девятисот",
        2000 => "двухтысячн",
        21..=99 => {
            return format!(
                "{} {}",
                say((n / 10 * 10) as u64, Gender::M, Case::Plain),
                ordinal(n % 10, case)
            )
        }
        _ => unreachable!(),
    };
    let end = match case {
        Of => "ого",
        On => "ое",
        To => "ому",
        In => "ом",
        Year if matches!(n, 2 | 6 | 7 | 8 | 40) => "ой",
        Year => "ый",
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

pub(super) fn year(n: usize, ending: Ending) -> String {
    if n.is_multiple_of(100) {
        return ordinal(n, ending);
    }
    let base = if n < 2000 {
        "тысяча девятьсот"
    } else {
        "две тысячи"
    };
    format!("{} {}", base, ordinal(n % 100, ending))
}

pub(super) fn date(day_num: usize, month: usize, yr: usize, before: &str) -> String {
    format!(
        "{} {} {} года",
        day(day_num, before),
        MONTHS[month - 1],
        year(yr, Of)
    )
}
