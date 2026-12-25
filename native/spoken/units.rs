//! Abbreviations that are unambiguous next to a value. Unknown words stay intact.
use super::count::{counted, decimal, Case, Forms, Gender};
use Case::*;
use Gender::*;

const RUBLES: Forms = ["рубль", "рубля", "рублей"];
const DOLLARS: Forms = ["доллар", "доллара", "долларов"];
const EUROS: Forms = ["евро"; 3];
const CENTS: Forms = ["цент", "цента", "центов"];
const KOPEKS: Forms = ["копейка", "копейки", "копеек"];

pub(super) fn unit(key: &str) -> Option<(Gender, Forms)> {
    Some(match key {
        "₽" | "руб" | "rub" => (M, RUBLES),
        "$" | "usd" => (M, DOLLARS),
        "€" | "eur" => (M, EUROS),
        "коп" => (F, KOPEKS),
        "%" => (M, ["процент", "процента", "процентов"]),
        "°" | "°c" | "°с" => (M, ["градус", "градуса", "градусов"]),
        "кг" | "kg" => (M, ["килограмм", "килограмма", "килограммов"]),
        "г" | "гр" => (M, ["грамм", "грамма", "граммов"]),
        "мг" => (M, ["миллиграмм", "миллиграмма", "миллиграммов"]),
        "л" => (M, ["литр", "литра", "литров"]),
        "мл" => (M, ["миллилитр", "миллилитра", "миллилитров"]),
        "км" | "км/ч" | "km" | "km/h" => (M, ["километр", "километра", "километров"]),
        "м" => (M, ["метр", "метра", "метров"]),
        "см" => (M, ["сантиметр", "сантиметра", "сантиметров"]),
        "мм" => (M, ["миллиметр", "миллиметра", "миллиметров"]),
        "ч" => (M, ["час", "часа", "часов"]),
        "мин" => (F, ["минута", "минуты", "минут"]),
        "сек" => (F, ["секунда", "секунды", "секунд"]),
        "мс" => (F, ["миллисекунда", "миллисекунды", "миллисекунд"]),
        "гб" | "gb" => (M, ["гигабайт", "гигабайта", "гигабайтов"]),
        "мб" | "mb" => (M, ["мегабайт", "мегабайта", "мегабайтов"]),
        "кб" | "kb" => (M, ["килобайт", "килобайта", "килобайтов"]),
        "ггц" | "ghz" => (M, ["гигагерц", "гигагерца", "гигагерц"]),
        "мгц" | "mhz" => (M, ["мегагерц", "мегагерца", "мегагерц"]),
        "шт" => (F, ["штука", "штуки", "штук"]),
        "млрд" => (M, ["миллиард", "миллиарда", "миллиардов"]),
        "млн" => (M, ["миллион", "миллиона", "миллионов"]),
        "тыс" => (F, ["тысяча", "тысячи", "тысяч"]),
        _ => return None,
    })
}

pub(super) fn value(n: u64, fraction: Option<&str>, case: Case, key: &str) -> Option<String> {
    let (gender, forms) = unit(key)?;
    let mut out = if let Some(frac) = fraction {
        if frac.len() <= 2 && [RUBLES, DOLLARS, EUROS].contains(&forms) {
            // Money uses integer arithmetic. 8.05 and 8.5 have different subunits.
            let coins = frac.parse::<u64>().ok()? * if frac.len() == 1 { 10 } else { 1 };
            let major = counted(n, gender, case, forms);
            if coins == 0 {
                major
            } else {
                let minor = if forms == RUBLES {
                    counted(coins, F, case, KOPEKS)
                } else {
                    counted(coins, M, case, CENTS)
                };
                format!("{major} {minor}")
            }
        } else {
            format!("{} {}", decimal(n, frac, case), forms[1])
        }
    } else {
        counted(n, gender, case, forms)
    };
    match key {
        "км/ч" | "km/h" => out.push_str(" в час"),
        "°c" | "°с" => out.push_str(" Цельсия"),
        _ => (),
    }
    Some(out)
}

pub(super) fn case(before: &str) -> Case {
    match before {
        "от" | "до" | "около" | "свыше" | "более" | "менее" | "вместо" | "после" | "для" | "из"
        | "без" => Gen,
        "на" | "в" | "во" | "через" | "за" | "спустя" | "про" => Acc,
        _ => Plain,
    }
}

// Select the numeral only. Do not edit or stem neighboring words.
pub(super) fn gender(next: &str) -> Gender {
    match next {
        "минуту" | "минуты" | "минута" | "минут" | "секунды" | "секунду" | "секунда" | "секунд"
        | "неделя" | "неделю" | "недели" | "недель" | "страницу" | "страница" | "страницы"
        | "страниц" | "встречу" | "встреча" | "встречи" | "встреч" | "задачу" | "задача"
        | "задачи" | "задач" | "запись" | "записи" | "записей" | "тысяча" | "тысячу" | "тысячи"
        | "тысяч" | "книгу" | "книга" | "книги" | "книг" | "штуку" | "штука" | "штуки" | "штук"
        | "копейку" | "копейка" | "копейки" | "копеек" => F,
        "место" | "окно" | "дело" | "задание" | "письмо" | "сообщение" | "обновление" | "число" => {
            N
        }
        _ => M,
    }
}
