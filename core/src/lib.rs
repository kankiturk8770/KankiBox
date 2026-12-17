//! `libkankibox.so`: the natives of `app.kankibox.core.NativeCore` over Concord's C ABI.
//! Everything the JVM side needs is here; the protocol itself (JSON-RPC) is spoken in Kotlin.

#[cfg(target_os = "android")]
mod concord;
#[cfg(target_os = "android")]
mod glue;
#[cfg(target_os = "android")]
mod logcat;
#[cfg_attr(
    not(target_os = "android"),
    allow(dead_code, reason = "the Android glue is its only caller")
)]
mod start;
