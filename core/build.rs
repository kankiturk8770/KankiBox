fn main() {
    println!("cargo:rerun-if-env-changed=KB_CONCORD_LIB_DIR");
    if let Ok(dir) = std::env::var("KB_CONCORD_LIB_DIR") {
        println!("cargo:rustc-link-search=native={dir}");
    }
}
