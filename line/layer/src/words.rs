//! The three words that a person compares.

/// For each number one word in English and one in German, with a tab between them. Both phones have
/// the same list: one that changes here has to change there.
const WORDS: &str = include_str!("../words/words.txt");

/// The same number in both languages.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Word {
    pub english: &'static str,
    pub german: &'static str,
}

/// The first 24 bits of the check text that both sides work out from their pairing: 8 for each word.
pub fn words(check: &str) -> Option<[Word; 3]> {
    let mut bits = 0_u32;
    let mut letters = check.bytes().filter(|letter| *letter != b' ');
    for _ in 0..5 {
        bits = bits << 5 | value(letters.next()?)?;
    }
    // Five letters are 25 bits.
    let [_, first, second, third] = (bits >> 1).to_be_bytes();
    Some([word(first)?, word(second)?, word(third)?])
}

/// Of a letter in base32.
fn value(letter: u8) -> Option<u32> {
    match letter.to_ascii_lowercase() {
        letter @ b'a'..=b'z' => Some(u32::from(letter - b'a')),
        digit @ b'2'..=b'7' => Some(u32::from(digit - b'2') + 26),
        _ => None,
    }
}

fn word(number: u8) -> Option<Word> {
    let (english, german) = WORDS.lines().nth(number.into())?.split_once('\t')?;
    Some(Word { english, german })
}

#[cfg(test)]
mod tests {
    use std::collections::BTreeMap;

    use super::*;

    #[test]
    fn there_is_one_word_for_each_number() {
        assert_eq!(WORDS.lines().count(), 256);
        assert!((0..=255).all(|number| word(number).is_some()));
    }

    /// Also when a phone shows the other language: then the same word never stands for another
    /// number.
    #[test]
    fn no_word_is_right_for_two_numbers() {
        let mut numbers = BTreeMap::new();
        for number in 0..=255 {
            let Word { english, german } = word(number).unwrap();
            for word in [english, german] {
                let first = *numbers.entry(word.to_lowercase()).or_insert(number);
                assert_eq!(first, number, "{word}");
            }
        }
    }

    #[test]
    fn the_first_24_bits_choose_the_words() {
        let expected = [0, 1, 2].map(|number| word(number).unwrap());
        // 0x000102 is 00000 00000 00000 10000 0010x.
        assert_eq!(words("aaaq eaaa aaaa aaaa"), Some(expected));
        assert_eq!(words("AAAQ F777 7777 7777"), Some(expected));
        assert_eq!(words("7777 7777 7777 7777"), Some([word(255).unwrap(); 3]));
    }

    #[test]
    fn a_text_that_is_none_has_no_words() {
        assert_eq!(words("aaaq"), None);
        assert_eq!(words("aaa1 aaaa"), None);
    }
}
