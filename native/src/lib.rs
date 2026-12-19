use jni::objects::{JByteArray, JClass, JIntArray};
use jni::sys::{jboolean, jbyteArray, jint, JNI_FALSE};
use jni::JNIEnv;

/// Converts Android ARGB pixels into the clip's packed layout:
/// [luma: cells][RGB: cells * 3].
/// The Kotlin layer owns decoding and scaling; this hot per-pixel loop runs in Rust.
#[no_mangle]
pub extern "system" fn Java_dev_asciiwall_RustCore_nativeConvertArgbToFrame(
    mut env: JNIEnv,
    _class: JClass,
    pixels: JIntArray,
    cols: jint,
    rows: jint,
) -> jbyteArray {
    let result = (|| {
        let cols = usize::try_from(cols).ok()?;
        let rows = usize::try_from(rows).ok()?;
        let count = cols.checked_mul(rows)?;
        let len = env.get_array_length(&pixels).ok()? as usize;
        if count == 0 || len < count {
            return None;
        }

        let mut argb = vec![0i32; count];
        env.get_int_array_region(&pixels, 0, &mut argb).ok()?;

        let mut frame = vec![0u8; count.checked_mul(4)?];
        for (i, pixel) in argb.into_iter().enumerate() {
            let r = ((pixel >> 16) & 255) as u8;
            let g = ((pixel >> 8) & 255) as u8;
            let b = (pixel & 255) as u8;
            frame[i] = ((r as u32 * 299 + g as u32 * 587 + b as u32 * 114) / 1000) as u8;
            let rgb = count + i * 3;
            frame[rgb] = r;
            frame[rgb + 1] = g;
            frame[rgb + 2] = b;
        }

        let output = env.byte_array_from_slice(&frame).ok()?;
        Some(output.into_raw())
    })();

    result.unwrap_or(std::ptr::null_mut())
}

/// Reports a stable ABI version so the app can reject an incompatible native library.
#[no_mangle]
pub extern "system" fn Java_dev_asciiwall_RustCore_nativeVersion(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    1
}
