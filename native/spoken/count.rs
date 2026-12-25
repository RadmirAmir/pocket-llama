//! Cardinal forms for counted groups. A unit accepts its own gender and forms.
use std::fmt::Write;

#[derive(Copy, Clone, PartialEq)]
pub(super) enum Gender {
    M,
    F,
    N,
}
#[derive(Copy, Clone, PartialEq)]
pub(super) enum Case {
    Plain,
    Acc,
    Gen,
}
use Case::*;
use Gender::*;

const ONES: [&str; 20] = [
    "ноль",
    "один",
    "два",
    "три",
    "четыре",
    "пять",
    "шесть",
    "семь",
    "восемь",
    "девять",
    "десять",
    "одиннадцать",
    "двенадцать",
    "тринадцать",
    "четырнадцать",
    "пятнадцать",
    "шестнадцать",
    "семнадцать",
    "восемнадцать",
    "девятнадцать",
];
const TENS: [&str; 10] = [
    "",
    "",
    "двадцать",
    "тридцать",
    "сорок",
    "пятьдесят",
    "шестьдесят",
    "семьдесят",
    "восемьдесят",
    "девяносто",
];
const HUNDREDS: [&str; 10] = [
    "",
    "сто",
    "двести",
    "триста",
    "четыреста",
    "пятьсот",
    "шестьсот",
    "семьсот",
    "восемьсот",
    "девятьсот",
];
const ONES_GEN: [&str; 20] = [
    "нуля",
    "одного",
    "двух",
    "трёх",
    "четырёх",
    "пяти",
    "шести",
    "семи",
    "восьми",
    "девяти",
    "десяти",
    "одиннадцати",
    "двенадцати",
    "тринадцати",
    "четырнадцати",
    "пятнадцати",
    "шестнадцати",
    "семнадцати",
    "восемнадцати",
    "девятнадцати",
];
const TENS_GEN: [&str; 10] = [
    "",
    "",
    "двадцати",
    "тридцати",
    "сорока",
    "пятидесяти",
    "шестидесяти",
    "семидесяти",
    "восьмидесяти",
    "девяноста",
];
const HUNDREDS_GEN: [&str; 10] = [
    "",
    "ста",
    "двухсот",
    "трёхсот",
    "четырёхсот",
    "пятисот",
    "шестисот",
    "семисот",
    "восьмисот",
    "девятисот",
];

pub(super) type Forms = [&'static str; 3];
const SCALES: [(u64, Gender, Forms); 3] = [
    (1_000_000_000, M, ["миллиард", "миллиарда", "миллиардов"]),
    (1_000_000, M, ["миллион", "миллиона", "миллионов"]),
    (1_000, F, ["тысяча", "тысячи", "тысяч"]),
];

pub(super) fn form(n: u64, case: Case) -> usize {
    if (11..=14).contains(&(n % 100)) {
        return 2;
    }
    match (n % 10, case) {
        (1, Gen) => 1,
        (1, _) => 0,
        (2..=4, Plain | Acc) => 1,
        _ => 2,
    }
}

pub(super) fn digits(s: &str) -> String {
    digit_names(s.as_bytes())
}

fn digit_names(bytes: &[u8]) -> String {
    bytes
        .iter()
        .map(|&c| ONES[(c - b'0') as usize])
        .collect::<Vec<_>>()
        .join(" ")
}

// Pokka can skip identical syllables. For a Russian phone or code group
// with a run of three or more, read pairs from the right (12333 → 1, 23, 33).
// Within a single repeated triple, mark each digit. Keep other groups intact.
pub(super) fn code_digits(s: &str) -> String {
    let bytes = s.as_bytes();
    if !bytes.windows(3).any(|w| w[0] == w[1] && w[1] == w[2]) {
        return digit_names(bytes);
    }
    bytes
        .rchunks(if bytes.len() == 3 { 1 } else { 2 })
        .rev()
        .map(digit_names)
        .collect::<Vec<_>>()
        .join(", ")
}

fn group(mut n: usize, gender: Gender, case: Case, out: &mut String) {
    let genitive = case == Gen;
    if n >= 100 {
        let hundreds = if genitive { &HUNDREDS_GEN } else { &HUNDREDS };
        let _ = write!(out, "{} ", hundreds[n / 100]);
        n %= 100;
    }
    if n >= 20 {
        let tens = if genitive { &TENS_GEN } else { &TENS };
        let _ = write!(out, "{} ", tens[n / 10]);
        n %= 10;
    }
    if n != 0 {
        let last = match (n, gender, case) {
            (1, F, Gen) => "одной",
            (_, _, Gen) => ONES_GEN[n],
            (1, F, Acc) => "одну",
            (1, F, _) => "одна",
            (1, N, _) => "одно",
            (2, F, _) => "две",
            _ => ONES[n],
        };
        let _ = write!(out, "{last} ");
    }
}

pub(super) fn say(mut n: u64, gender: Gender, case: Case) -> String {
    if n == 0 {
        return if case == Gen { "нуля" } else { "ноль" }.to_owned();
    }
    // Long digit strings are generally codes. Never truncate or round one.
    if n >= 1_000_000_000_000 {
        return digits(&n.to_string());
    }
    let mut out = String::new();
    for (base, g, forms) in SCALES {
        let part = n / base;
        if part == 0 {
            continue;
        }
        // "Тысяча восемьсот" is more natural than "одна тысяча восемьсот".
        // Keep the numeral within mixed groups, e.g. "миллион одна тысяча".
        if !(base == 1000 && part == 1 && out.is_empty()) {
            group(part as usize, g, case, &mut out);
        }
        let index = form(part, case);
        let unit = if case == Acc && g == F && index == 0 {
            "тысячу"
        } else {
            forms[index]
        };
        let _ = write!(&mut out, "{unit} ");
        n %= base;
    }
    group(n as usize, gender, case, &mut out);
    out.pop();
    out
}

pub(super) fn counted(n: u64, gender: Gender, case: Case, forms: Forms) -> String {
    let mut s = say(n, gender, case);
    s.push(' ');
    let noun = forms[form(n, case)];
    if gender == F && case == Acc && form(n, case) == 0 && noun.ends_with('а') {
        s.push_str(noun.strip_suffix('а').unwrap_or(noun));
        s.push('у');
    } else {
        s.push_str(noun);
    }
    s
}

pub(super) fn decimal(n: u64, fraction: &str, case: Case) -> String {
    let scale = match fraction.len() {
        1 => ["десятая", "десятых", "десятых"],
        2 => ["сотая", "сотых", "сотых"],
        3 => ["тысячная", "тысячных", "тысячных"],
        _ => return format!("{} запятая {}", say(n, M, case), digits(fraction)),
    };
    // These are adjectives, so 2–4 take the plural ending as well.
    let part = fraction.parse::<u64>().unwrap_or_default();
    let whole = match (form(n, Plain), case) {
        (0, Plain) => "целая",
        (0, Acc) => "целую",
        (0, Gen) => "целой",
        _ => "целых",
    };
    let tail = match (form(part, Plain), case) {
        (0, Plain) => scale[0].to_owned(),
        (0, Acc) => scale[0].replace("ая", "ую"),
        (0, Gen) => scale[0].replace("ая", "ой"),
        _ => scale[2].to_owned(),
    };
    format!("{} {whole} {} {tail}", say(n, F, case), say(part, F, case))
}
