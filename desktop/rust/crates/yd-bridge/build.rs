// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Gives the scenarios program the same manifest as the real one (UTF-8 code page), so that
//! folder names in any language behave the same in both.

fn main() {
    let manifest = concat!(env!("CARGO_MANIFEST_DIR"), r"\..\yd-app\app.manifest");
    println!("cargo::rerun-if-changed={manifest}");
    println!("cargo::rustc-link-arg-examples=/MANIFEST:EMBED");
    println!("cargo::rustc-link-arg-examples=/MANIFESTINPUT:{manifest}");
    println!("cargo::rustc-link-arg-examples=/MANIFESTUAC:NO");
}
