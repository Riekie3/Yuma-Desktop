// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/theme/{ColorScheme,YumaColors,Type,YumaTheme}.kt and ui/yds/Tokens.kt

//! Colours, text styles and sizes.
//!
//! The colours come from the brain's topic `theme`, by the names the Kotlin properties have
//! (`ColorScheme` of Material3 and `YumaColorScheme`), as `#AARRGGBB`. Rust works none of them out:
//! the values here are only what is shown before the brain has answered, and are the ones the old
//! app's colour library gives for its default colour.

/// A colour with channels from 0 to 1, not multiplied by its alpha.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Color {
    pub r: f32,
    pub g: f32,
    pub b: f32,
    pub a: f32,
}

impl Color {
    /// From `0xAARRGGBB`.
    pub const fn argb(value: u32) -> Self {
        Self {
            a: ((value >> 24) & 0xFF) as f32 / 255.0,
            r: ((value >> 16) & 0xFF) as f32 / 255.0,
            g: ((value >> 8) & 0xFF) as f32 / 255.0,
            b: (value & 0xFF) as f32 / 255.0,
        }
    }

    /// From `#AARRGGBB` or `#RRGGBB`.
    pub fn parse(text: &str) -> Option<Self> {
        let digits = text.strip_prefix('#')?;
        if !digits.bytes().all(|byte| byte.is_ascii_hexdigit()) {
            return None;
        }
        let value = u32::from_str_radix(digits, 16).ok()?;
        match digits.len() {
            8 => Some(Self::argb(value)),
            6 => Some(Self::argb(value | 0xFF00_0000)),
            _ => None,
        }
    }

    pub const fn with_alpha(self, a: f32) -> Self {
        Self { a, ..self }
    }
}

macro_rules! colors {
    ($($field:ident $name:literal $dark:literal $light:literal,)*) => {
        /// Every colour of the theme. A field is the Kotlin property of the same name.
        #[derive(Clone, Copy, Debug, PartialEq)]
        pub struct Colors {
            $(pub $field: Color,)*
        }

        impl Colors {
            /// The names the brain sends the colours under.
            pub const NAMES: &[&str] = &[$($name),*];

            /// Before the brain has answered, in the dark look.
            pub const DARK: Colors = Colors { $($field: Color::argb($dark),)* };

            /// Before the brain has answered, in the light look.
            pub const LIGHT: Colors = Colors { $($field: Color::argb($light),)* };

            /// Takes one colour under its Kotlin name. False: there is no colour of that name.
            pub fn set(&mut self, name: &str, color: Color) -> bool {
                match name {
                    $($name => self.$field = color,)*
                    _ => return false,
                }
                true
            }

            pub fn get(&self, name: &str) -> Option<Color> {
                match name {
                    $($name => Some(self.$field),)*
                    _ => None,
                }
            }
        }
    };
}

colors! {
    primary "primary" 0xFFFFB3B5 0xFFAE263A,
    on_primary "onPrimary" 0xFF680018 0xFFFFFFFF,
    primary_container "primaryContainer" 0xFFF65B6A 0xFFD04050,
    on_primary_container "onPrimaryContainer" 0xFF4F0010 0xFFFFFBFF,
    inverse_primary "inversePrimary" 0xFFB1283C 0xFFFFB3B5,
    secondary "secondary" 0xFFFFB3B5 0xFF93474C,
    on_secondary "onSecondary" 0xFF591A21 0xFFFFFFFF,
    secondary_container "secondaryContainer" 0xFF763035 0xFFFE9EA2,
    on_secondary_container "onSecondaryContainer" 0xFFFA9B9F 0xFF793338,
    tertiary "tertiary" 0xFF61DDA0 0xFF006A43,
    on_tertiary "onTertiary" 0xFF003822 0xFFFFFFFF,
    tertiary_container "tertiaryContainer" 0xFF16A56D 0xFF008656,
    on_tertiary_container "onTertiaryContainer" 0xFF002A18 0xFFF6FFF6,
    background "background" 0xFF161313 0xFFFFF8F7,
    on_background "onBackground" 0xFFE9E1E0 0xFF1E1B1B,
    surface "surface" 0xFF161313 0xFFFFF8F7,
    on_surface "onSurface" 0xFFE9E1E0 0xFF1E1B1B,
    surface_variant "surfaceVariant" 0xFF4A4645 0xFFE9E1E0,
    on_surface_variant "onSurfaceVariant" 0xFFCCC5C4 0xFF4A4645,
    surface_tint "surfaceTint" 0xFFFFB3B5 0xFFB1283C,
    inverse_surface "inverseSurface" 0xFFE9E1E0 0xFF332F2F,
    inverse_on_surface "inverseOnSurface" 0xFF332F2F 0xFFF7EFEE,
    error "error" 0xFFFFB4AB 0xFFBA1A1A,
    on_error "onError" 0xFF690005 0xFFFFFFFF,
    error_container "errorContainer" 0xFF93000A 0xFFFFDAD6,
    on_error_container "onErrorContainer" 0xFFFFDAD6 0xFF93000A,
    outline "outline" 0xFF968F8F 0xFF7B7675,
    outline_variant "outlineVariant" 0xFF4A4645 0xFFCCC5C4,
    scrim "scrim" 0xFF000000 0xFF000000,
    surface_bright "surfaceBright" 0xFF3C3838 0xFFFFF8F7,
    surface_dim "surfaceDim" 0xFF161313 0xFFE0D8D8,
    surface_container "surfaceContainer" 0xFF221F1F 0xFFF4ECEB,
    surface_container_high "surfaceContainerHigh" 0xFF2D2929 0xFFEEE6E6,
    surface_container_highest "surfaceContainerHighest" 0xFF383434 0xFFE9E1E0,
    surface_container_low "surfaceContainerLow" 0xFF1E1B1B 0xFFFAF2F1,
    surface_container_lowest "surfaceContainerLowest" 0xFF100D0D 0xFFFFFFFF,
    primary_fixed "primaryFixed" 0xFFFFDADA 0xFFFFDADA,
    primary_fixed_dim "primaryFixedDim" 0xFFFFB3B5 0xFFFFB3B5,
    on_primary_fixed "onPrimaryFixed" 0xFF40000B 0xFF40000B,
    on_primary_fixed_variant "onPrimaryFixedVariant" 0xFF900927 0xFF900927,
    secondary_fixed "secondaryFixed" 0xFFFFDADA 0xFFFFDADA,
    secondary_fixed_dim "secondaryFixedDim" 0xFFFFB3B5 0xFFFFB3B5,
    on_secondary_fixed "onSecondaryFixed" 0xFF3D050D 0xFF3D050D,
    on_secondary_fixed_variant "onSecondaryFixedVariant" 0xFF763035 0xFF763035,
    tertiary_fixed "tertiaryFixed" 0xFF7FFABA 0xFF7FFABA,
    tertiary_fixed_dim "tertiaryFixedDim" 0xFF61DDA0 0xFF61DDA0,
    on_tertiary_fixed "onTertiaryFixed" 0xFF002112 0xFF002112,
    on_tertiary_fixed_variant "onTertiaryFixedVariant" 0xFF005233 0xFF005233,
    // The extra tokens of YumaColorScheme.
    glass_background "glassBackground" 0x14E9E1E0 0xA6FFFFFF,
    glass_border "glassBorder" 0x1AFFB3B5 0x24AE263A,
    card_background_opaque "cardBackgroundOpaque" 0xFF1C1C1E 0xFFFAF2F1,
    text_primary "textPrimary" 0xFFE9E1E0 0xFF1E1B1B,
    text_secondary "textSecondary" 0xA6E9E1E0 0xA61E1B1B,
    ripple_color "rippleColor" 0x29E9E1E0 0x1F1E1B1B,
}

/// One text style of Material's type scale. Sizes are in DIP.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct TextStyle {
    pub size: f32,
    pub line_height: f32,
    pub letter_spacing: f32,
    pub weight: u16,
}

impl TextStyle {
    const fn new(weight: u16, size: f32, line_height: f32, letter_spacing: f32) -> Self {
        Self { size, line_height, letter_spacing, weight }
    }
}

const NORMAL: u16 = 400;
const MEDIUM: u16 = 500;

/// `buildTypography` of Type.kt.
pub mod text {
    use super::{MEDIUM, NORMAL, TextStyle};

    pub const DISPLAY_LARGE: TextStyle = TextStyle::new(NORMAL, 57.0, 64.0, 0.0);
    pub const DISPLAY_MEDIUM: TextStyle = TextStyle::new(NORMAL, 45.0, 52.0, 0.0);
    pub const DISPLAY_SMALL: TextStyle = TextStyle::new(NORMAL, 36.0, 44.0, 0.0);
    pub const HEADLINE_LARGE: TextStyle = TextStyle::new(NORMAL, 32.0, 40.0, 0.0);
    pub const HEADLINE_MEDIUM: TextStyle = TextStyle::new(NORMAL, 28.0, 36.0, 0.0);
    pub const HEADLINE_SMALL: TextStyle = TextStyle::new(NORMAL, 24.0, 32.0, 0.0);
    pub const TITLE_LARGE: TextStyle = TextStyle::new(NORMAL, 22.0, 28.0, 0.0);
    pub const TITLE_MEDIUM: TextStyle = TextStyle::new(MEDIUM, 16.0, 24.0, 0.15);
    pub const TITLE_SMALL: TextStyle = TextStyle::new(MEDIUM, 14.0, 20.0, 0.1);
    pub const BODY_LARGE: TextStyle = TextStyle::new(NORMAL, 16.0, 24.0, 0.5);
    pub const BODY_MEDIUM: TextStyle = TextStyle::new(NORMAL, 14.0, 20.0, 0.25);
    pub const BODY_SMALL: TextStyle = TextStyle::new(NORMAL, 12.0, 16.0, 0.4);
    pub const LABEL_LARGE: TextStyle = TextStyle::new(MEDIUM, 14.0, 20.0, 0.1);
    pub const LABEL_MEDIUM: TextStyle = TextStyle::new(MEDIUM, 12.0, 16.0, 0.5);
    pub const LABEL_SMALL: TextStyle = TextStyle::new(MEDIUM, 11.0, 16.0, 0.5);
}

/// `YdsDimens` of Tokens.kt, in DIP.
pub mod dimens {
    pub const LIST_ITEM_HEIGHT: f32 = 64.0;
    pub const LIST_THUMBNAIL_SIZE: f32 = 48.0;
    pub const GRID_THUMBNAIL_HEIGHT: f32 = 160.0;
    pub const ALBUM_THUMBNAIL_SIZE: f32 = 200.0;
    pub const THUMBNAIL_CORNER_RADIUS: f32 = 10.0;
    pub const GRID_THUMBNAIL_CORNER_RADIUS: f32 = 14.0;
    pub const GLASS_CORNER_RADIUS: f32 = 20.0;
    pub const GLASS_BORDER_THICKNESS: f32 = 1.0;
    pub const COVER_BORDER_THICKNESS: f32 = 1.0;
    pub const COVER_BORDER_ALPHA: f32 = 0.14;
    pub const BLUR_RADIUS_MIN: f32 = 4.0;
    pub const BLUR_RADIUS_MAX: f32 = 40.0;
    pub const BLUR_RADIUS_DEFAULT: f32 = 24.0;
    pub const HAZE_TINT_ALPHA: f32 = 0.65;
    pub const HAZE_PURE_BLACK_TINT_ALPHA: f32 = 0.75;
    pub const HAZE_NOISE_FACTOR: f32 = 0.02;
    pub const SETTINGS_GROUP_CORNER_RADIUS: f32 = 24.0;
}

/// `YumaShapes`: the corner radii of Material's shapes.
pub mod shapes {
    pub const EXTRA_SMALL: f32 = 8.0;
    pub const SMALL: f32 = 12.0;
    pub const MEDIUM: f32 = 16.0;
    pub const LARGE: f32 = 24.0;
    pub const EXTRA_LARGE: f32 = 32.0;
}

/// `YdsAnimations`. Both springs are off with "Disable animations".
pub mod motion {
    pub const PRESS_SCALE: f32 = 0.96;
    pub const PRESS_DAMPING: f32 = 0.6;
    pub const RESIZE_DAMPING: f32 = 0.8;
    /// Compose's `Spring.StiffnessMedium`.
    pub const STIFFNESS: f32 = 1500.0;
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn colors_are_read_as_argb() {
        let color = Color::parse("#80FF0033").expect("a colour");
        assert_eq!(color, Color::argb(0x80FF_0033));
        assert_eq!((color.r, color.b), (1.0, 0.2));
        assert_eq!(Color::parse("#FF0000").map(|c| c.a), Some(1.0));
        for bad in ["", "#", "FF0000", "#12345", "#GG000000", "#+1234567", "#ふふ"] {
            assert_eq!(Color::parse(bad), None, "{bad}");
        }
    }

    #[test]
    fn every_name_can_be_set_and_read_back() {
        // ColorScheme's 48 and YumaColorScheme's 6.
        assert_eq!(Colors::NAMES.len(), 54);
        let mut colors = Colors::DARK;
        for (index, name) in Colors::NAMES.iter().enumerate() {
            let color = Color::argb(0xFF00_0000 + index as u32);
            assert!(colors.set(name, color), "{name}");
            assert_eq!(colors.get(name), Some(color), "{name}");
        }
        // No two names share a field.
        for (index, name) in Colors::NAMES.iter().enumerate() {
            assert_eq!(colors.get(name), Some(Color::argb(0xFF00_0000 + index as u32)), "{name}");
        }
        assert!(!colors.set("on_surface", Color::default()));
        assert_eq!(colors.get("Primary"), None);
    }
}
