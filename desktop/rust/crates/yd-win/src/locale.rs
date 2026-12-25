// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The language of Windows' own texts.

use windows::Win32::Globalization::{GetUserPreferredUILanguages, MUI_LANGUAGE_NAME};
use windows::core::PWSTR;

/// The first language of the Windows display ("en-US", "zh-Hans-CN"); Java's default locale
/// comes from the same place. "en" when Windows does not say.
pub fn ui_language() -> String {
    let mut count = 0;
    let mut length = 0;
    // SAFETY: the first call only asks for the length; the second writes into a buffer of
    // that length.
    unsafe {
        if GetUserPreferredUILanguages(MUI_LANGUAGE_NAME, &mut count, None, &mut length).is_ok() {
            let mut names = vec![0u16; length as usize];
            let buffer = Some(PWSTR(names.as_mut_ptr()));
            if GetUserPreferredUILanguages(MUI_LANGUAGE_NAME, &mut count, buffer, &mut length).is_ok() {
                let first: Vec<u16> = names.into_iter().take_while(|&unit| unit != 0).collect();
                if !first.is_empty() {
                    return String::from_utf16_lossy(&first);
                }
            }
        }
    }
    "en".to_owned()
}

#[cfg(test)]
mod tests {
    #[test]
    fn windows_names_a_language() {
        let tag = super::ui_language();
        let language = tag.split('-').next().unwrap_or_default();
        assert!(
            (2..=3).contains(&language.len()) && language.chars().all(|c| c.is_ascii_lowercase()),
            "{tag}"
        );
    }
}
