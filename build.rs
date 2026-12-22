//! On Windows builds, links the icon and manifest made by package-windows.sh.
fn main() {
    println!("cargo:rerun-if-env-changed=SID_WIN_RES");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows")
        && let Ok(res) = std::env::var("SID_WIN_RES") {
            println!("cargo:rerun-if-changed={res}");
            println!("cargo:rustc-link-arg-bin=sid-app={res}");
            println!("cargo:rustc-link-arg-bin=sidd={res}");
        }
}
