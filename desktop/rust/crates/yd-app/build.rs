// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Puts the icon, the version information and the manifest into the program file.

fn main() {
    for file in ["app.rc", "app.manifest", "../../../app/icons/yuma.ico"] {
        println!("cargo::rerun-if-changed={file}");
    }
    let version = env!("CARGO_PKG_VERSION");
    let macros = [
        format!("YD_MAJOR={}", env!("CARGO_PKG_VERSION_MAJOR")),
        format!("YD_MINOR={}", env!("CARGO_PKG_VERSION_MINOR")),
        format!("YD_PATCH={}", env!("CARGO_PKG_VERSION_PATCH")),
        format!("YD_VERSION=\"{version}\""),
    ];
    // Without the resources the program would have the wrong scaling and no name: fail the build.
    embed_resource::compile("app.rc", &macros).manifest_required().expect("app.rc did not compile");
}
