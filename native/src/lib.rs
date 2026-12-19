use jni::objects::{JByteArray, JClass, JIntArray, JString};
use jni::sys::{jboolean, jbyteArray, jcharArray, jint, JNI_FALSE};
use jni::JNIEnv;

/// Converts Android ARGB pixels into the clip's packed layout:
/// [luma: cells][RGB: cells * 3].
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
        Some(env.byte_array_from_slice(&frame).ok()?.into_raw())
    })();
    result.unwrap_or(std::ptr::null_mut())
}

/// Maps luma to UTF-16 glyphs. Unicode ramps remain compatible with Android Canvas.
#[no_mangle]
pub extern "system" fn Java_dev_asciiwall_RustCore_nativeMapGlyphs(
    mut env: JNIEnv,
    _class: JClass,
    luma: JByteArray,
    ramp: JString,
    contrast: f32,
    brightness: f32,
    invert: jboolean,
) -> jcharArray {
    let result = (|| {
        let values = env.convert_byte_array(luma).ok()?;
        let ramp_text: String = env.get_string(&ramp).ok()?.into();
        let glyphs: Vec<u16> = ramp_text.encode_utf16().collect();
        if glyphs.is_empty() {
            return None;
        }
        let last = glyphs.len() - 1;
        let mut output = Vec::with_capacity(values.len());
        for value in values {
            let mut level = (value as u8) as f32 / 255.0;
            level = ((level - 0.5) * contrast + 0.5 + brightness).clamp(0.0, 1.0);
            if invert != JNI_FALSE {
                level = 1.0 - level;
            }
            let index = (level * last as f32 + 0.5) as usize;
            output.push(glyphs[index.min(last)]);
        }
        let array = env.new_char_array(output.len() as i32).ok()?;
        env.set_char_array_region(&array, 0, &output).ok()?;
        Some(array.into_raw())
    })();
    result.unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_dev_asciiwall_RustCore_nativeVersion(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    1
}
