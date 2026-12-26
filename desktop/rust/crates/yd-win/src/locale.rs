// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The language of Windows' own texts.

use windows::Win32::Foundation::SYSTEMTIME;
use windows::Win32::Globalization::{
    DATE_LONGDATE, ENUM_DATE_FORMATS_FLAGS, GetDateFormatEx, GetUserPreferredUILanguages, MUI_LANGUAGE_NAME,
};
use windows::Win32::System::SystemInformation::GetLocalTime;
use windows::core::{HSTRING, PCWSTR, PWSTR};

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

/// Today's local `(year, month, day)` from Windows.
pub fn local_today() -> (u16, u16, u16) {
    // SAFETY: `GetLocalTime` writes a valid `SYSTEMTIME` struct with no preconditions.
    let now = unsafe { GetLocalTime() };
    (now.wYear, now.wMonth, now.wDay)
}

fn windows_locale_tag(locale_tag: &str) -> &str {
    match locale_tag {
        "arz" => "ar-EG",
        "jv" => "jv-Latn-ID",
        other => other,
    }
}

/// Formats a calendar date in Windows' localized long date style for `locale_tag` (e.g. `"en"`,
/// `"zh-CN"`). Returns `None` if Windows rejects the date or locale.
pub fn format_long_date(year: u16, month: u16, day: u16, locale_tag: &str) -> Option<String> {
    let st = SYSTEMTIME { wYear: year, wMonth: month, wDay: day, ..Default::default() };
    let locale = HSTRING::from(windows_locale_tag(locale_tag));
    let mut buf = [0u16; 128];
    // SAFETY: `locale` is a valid null-terminated UTF-16 string, `st` is initialized, and `buf`
    // receives at most `buf.len()` UTF-16 code units including the trailing NUL.
    let written = unsafe {
        GetDateFormatEx(&locale, DATE_LONGDATE, Some(&st), PCWSTR::null(), Some(&mut buf), PCWSTR::null())
    };
    if written <= 1 {
        return None;
    }
    let len = (written as usize).saturating_sub(1).min(buf.len());
    Some(String::from_utf16_lossy(&buf[..len]))
}

/// Formats a calendar date using a Windows `GetDateFormatEx` picture string (such as `"MMM"` or
/// `"d MMM yyyy"`) in `locale_tag`.
pub fn format_date_pattern(
    year: u16,
    month: u16,
    day: u16,
    pattern: &str,
    locale_tag: &str,
) -> Option<String> {
    let st = SYSTEMTIME { wYear: year, wMonth: month, wDay: day, ..Default::default() };
    let locale = HSTRING::from(windows_locale_tag(locale_tag));
    let fmt = HSTRING::from(pattern);
    let mut buf = [0u16; 128];
    // SAFETY: `locale` and `fmt` are valid null-terminated UTF-16 strings, `st` is initialized,
    // and `buf` receives at most `buf.len()` UTF-16 code units including the trailing NUL.
    let written = unsafe {
        GetDateFormatEx(&locale, ENUM_DATE_FORMATS_FLAGS(0), Some(&st), &fmt, Some(&mut buf), PCWSTR::null())
    };
    if written <= 1 {
        return None;
    }
    let len = (written as usize).saturating_sub(1).min(buf.len());
    Some(String::from_utf16_lossy(&buf[..len]))
}

/// Abbreviated month name (`1..=12`) localized via Windows for `locale_tag`.
pub fn short_month(month: u16, locale_tag: &str) -> Option<String> {
    if !(1..=12).contains(&month) {
        return None;
    }
    format_date_pattern(2026, month, 1, "MMM", locale_tag)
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

    #[test]
    fn formats_local_and_long_dates() {
        let (y, m, d) = super::local_today();
        assert!(y >= 2024 && (1..=12).contains(&m) && (1..=31).contains(&d));
        let formatted = super::format_long_date(2026, 12, 25, "en-US").expect("long date");
        assert!(formatted.contains("2026"), "{formatted}");
    }
}
