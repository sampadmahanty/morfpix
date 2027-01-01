use morfpix_engine::{
    calculate_resize_dimensions, convert_with_base_dir, decode_image_with_format, detect_format,
    encode_image, encode_image_with_options, extract_exif, inject_exif, is_animated,
    normalize_exif_orientation, read_image_dimensions, resize_image, ConversionOptions,
    ConversionResult, ImageFormat, ResizeFilter,
};
use serde_json::json;
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::Read;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

/// Result returned by the core conversion helper before JNI marshaling.
#[derive(Debug)]
pub struct ConvertPayload {
    pub bytes: Option<Vec<u8>>,
    pub result_json: Option<String>,
    pub error: Option<String>,
}

/// Mobile-safe default thread cap so AVIF/JXL encoding doesn't starve the device
/// or spike thermal/memory usage when callers omit explicit thread counts.
const ANDROID_DEFAULT_THREADS: usize = 2;

/// Bounded header probe size for fast format/dimension sniffing without loading
/// multi-megabyte files into RAM during inspection.
const INSPECT_HEADER_BYTES: u64 = 64 * 1024;

/// Mobile-safe input size ceiling (64 MiB) to protect device RAM from OOM kills.
pub const ANDROID_MAX_INPUT_BYTES: usize = 64 * 1024 * 1024;

/// Error sentinel string returned when a cooperative cancel stops a job.
pub const CANCELLED_ERROR: &str = "Conversion cancelled";

const MAX_TRACKED_JOBS: usize = 64;

fn cancel_registry() -> &'static Mutex<HashMap<u64, Arc<AtomicBool>>> {
    static REGISTRY: OnceLock<Mutex<HashMap<u64, Arc<AtomicBool>>>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}

fn prune_job_registry(map: &mut HashMap<u64, Arc<AtomicBool>>) {
    if map.len() > MAX_TRACKED_JOBS {
        let mut keys: Vec<u64> = map.keys().copied().collect();
        keys.sort_unstable();
        let drop_count = map.len() - MAX_TRACKED_JOBS;
        for key in keys.into_iter().take(drop_count) {
            map.remove(&key);
        }
    }
}

pub fn begin_job_cancel_token(job_id: u64) -> Arc<AtomicBool> {
    let mut map = cancel_registry().lock().unwrap_or_else(|e| e.into_inner());
    let token = map
        .entry(job_id)
        .or_insert_with(|| Arc::new(AtomicBool::new(false)))
        .clone();
    prune_job_registry(&mut map);
    token
}

pub fn mark_job_cancelled(job_id: u64) {
    let mut map = cancel_registry().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(flag) = map.get(&job_id) {
        flag.store(true, Ordering::Release);
    } else {
        map.insert(job_id, Arc::new(AtomicBool::new(true)));
        prune_job_registry(&mut map);
    }
}

pub fn finish_job_cancel_token(job_id: u64) {
    let mut map = cancel_registry().lock().unwrap_or_else(|e| e.into_inner());
    map.remove(&job_id);
}

fn is_cancelled(flag: Option<&AtomicBool>) -> bool {
    flag.is_some_and(|f| f.load(Ordering::Acquire))
}

pub fn format_name(format: ImageFormat) -> &'static str {
    match format {
        ImageFormat::Jpeg => "jpeg",
        ImageFormat::Png => "png",
        ImageFormat::WebP => "webp",
        ImageFormat::Bmp => "bmp",
        ImageFormat::Gif => "gif",
        ImageFormat::Avif => "avif",
        ImageFormat::Jxl => "jxl",
        ImageFormat::Svg => "svg",
        ImageFormat::Unknown => "unknown",
    }
}

pub fn parse_options_for_mobile(options_json: &str) -> Result<ConversionOptions, String> {
    let trimmed = options_json.trim();
    let mut options: ConversionOptions = if trimmed.is_empty() {
        ConversionOptions::default()
    } else {
        serde_json::from_str(trimmed).map_err(|e| format!("Invalid conversion options: {e}"))?
    };

    if options.avif.threads == 0 {
        options.avif.threads = ANDROID_DEFAULT_THREADS;
    }
    if options.jxl.threads == 0 {
        options.jxl.threads = ANDROID_DEFAULT_THREADS;
    }

    Ok(options)
}

fn read_file_bounded(path: &str) -> Result<(Vec<u8>, u64), String> {
    let meta = fs::metadata(path).map_err(|e| format!("Could not read input file: {e}"))?;
    let size = meta.len();
    if size == 0 {
        return Err("Selected file is empty".to_string());
    }
    if size > ANDROID_MAX_INPUT_BYTES as u64 {
        let mb = size as f64 / (1024.0 * 1024.0);
        let max_mb = ANDROID_MAX_INPUT_BYTES / (1024 * 1024);
        return Err(format!(
            "File is too large for mobile processing ({mb:.1} MB; max {max_mb} MB)"
        ));
    }
    let bytes = fs::read(path).map_err(|e| format!("Could not read input file: {e}"))?;
    Ok((bytes, size))
}

fn read_header_bounded(path: &str, max_bytes: u64) -> Result<(Vec<u8>, u64), String> {
    let meta = fs::metadata(path).map_err(|e| format!("Could not read input file: {e}"))?;
    let size = meta.len();
    if size == 0 {
        return Err("Selected file is empty".to_string());
    }
    if size > ANDROID_MAX_INPUT_BYTES as u64 {
        let mb = size as f64 / (1024.0 * 1024.0);
        let max_mb = ANDROID_MAX_INPUT_BYTES / (1024 * 1024);
        return Err(format!(
            "File is too large for mobile processing ({mb:.1} MB; max {max_mb} MB)"
        ));
    }
    let file = File::open(path).map_err(|e| format!("Could not read input file: {e}"))?;
    let mut header = Vec::with_capacity(size.min(max_bytes) as usize);
    file.take(max_bytes)
        .read_to_end(&mut header)
        .map_err(|e| format!("Could not read input file: {e}"))?;
    Ok((header, size))
}

pub fn inspect_file_json(path: &str) -> String {
    let (header, size) = match read_header_bounded(path, INSPECT_HEADER_BYTES) {
        Ok(res) => res,
        Err(err) => {
            return json!({
                "format": "unknown",
                "width": serde_json::Value::Null,
                "height": serde_json::Value::Null,
                "animated": false,
                "size_bytes": 0,
                "error": err,
            })
            .to_string();
        }
    };

    let format = detect_format(&header);
    // JPEG and BMP are never animated; if their dimensions fit in the 64 KiB header probe,
    // skip reading the entire multi-megabyte file into RAM.
    if matches!(format, ImageFormat::Jpeg | ImageFormat::Bmp) {
        if let Some((w, h)) = read_image_dimensions(&header) {
            return json!({
                "format": format_name(format),
                "width": w,
                "height": h,
                "animated": false,
                "size_bytes": size,
                "error": serde_json::Value::Null,
            })
            .to_string();
        }
    }

    let bytes = if (header.len() as u64) >= size {
        header
    } else {
        match read_file_bounded(path) {
            Ok((full, _)) => full,
            Err(err) => {
                return json!({
                    "format": "unknown",
                    "width": serde_json::Value::Null,
                    "height": serde_json::Value::Null,
                    "animated": false,
                    "size_bytes": 0,
                    "error": err,
                })
                .to_string();
            }
        }
    };

    let format = detect_format(&bytes);
    let dims = read_image_dimensions(&bytes);
    let animated = if format.is_supported() {
        is_animated(&bytes, format)
    } else {
        false
    };
    json!({
        "format": format_name(format),
        "width": dims.map(|(w, _)| w),
        "height": dims.map(|(_, h)| h),
        "animated": animated,
        "size_bytes": size,
        "error": serde_json::Value::Null,
    })
    .to_string()
}

pub fn render_preview_bytes(input_path: &str, max_dim: u32) -> Result<Vec<u8>, String> {
    let (bytes, _) = read_file_bounded(input_path)?;
    let format = detect_format(&bytes);
    if !format.is_supported() {
        return Err("Unsupported image format".to_string());
    }
    let bound = max_dim.clamp(64, 1024);
    let img = decode_image_with_format(&bytes, format)?;
    let thumb = if img.width() > bound || img.height() > bound {
        let (target_w, target_h) = calculate_resize_dimensions(
            img.width(),
            img.height(),
            Some(bound),
            Some(bound),
        )
        .unwrap_or((img.width().min(bound), img.height().min(bound)));
        resize_image(img, target_w, target_h, ResizeFilter::Triangle)
    } else {
        img
    };
    encode_image(&thumb, ImageFormat::Png, 80)
}

pub fn render_preview_file(input_path: &str, output_path: &str, max_dim: u32) -> Result<(), String> {
    let png = render_preview_bytes(input_path, max_dim)?;
    if let Some(parent) = Path::new(output_path).parent() {
        fs::create_dir_all(parent).map_err(|e| format!("Failed to create preview dir: {e}"))?;
    }
    fs::write(output_path, &png).map_err(|e| format!("Failed to write preview: {e}"))?;
    Ok(())
}

fn convert_bytes_with_cancel(
    data: &[u8],
    options: &ConversionOptions,
    base_path: Option<&Path>,
    cancel_flag: Option<&AtomicBool>,
) -> Result<(Vec<u8>, ConversionResult), String> {
    if is_cancelled(cancel_flag) {
        return Err(CANCELLED_ERROR.to_string());
    }

    let input_format = detect_format(data);
    if input_format == ImageFormat::Svg {
        let result = convert_with_base_dir(data, options, base_path)?;
        if is_cancelled(cancel_flag) {
            return Err(CANCELLED_ERROR.to_string());
        }
        return Ok(result);
    }

    let start = std::time::Instant::now();
    let input_size = data.len();

    if options.resize.is_some() && is_animated(data, input_format) {
        return Err(
            "Resizing animated images is unsupported by the current architecture; cannot resize without dropping frames".to_string(),
        );
    }

    if is_cancelled(cancel_flag) {
        return Err(CANCELLED_ERROR.to_string());
    }

    let mut decoded = decode_image_with_format(data, input_format)?;

    if is_cancelled(cancel_flag) {
        return Err(CANCELLED_ERROR.to_string());
    }

    if let Some(ref resize_opts) = options.resize {
        let orig_w = decoded.width();
        let orig_h = decoded.height();
        let (target_w, target_h) =
            calculate_resize_dimensions(orig_w, orig_h, resize_opts.width, resize_opts.height)?;
        if target_w != orig_w || target_h != orig_h {
            decoded = resize_image(decoded, target_w, target_h, resize_opts.filter);
        }
    }

    if is_cancelled(cancel_flag) {
        return Err(CANCELLED_ERROR.to_string());
    }

    let width = decoded.width();
    let height = decoded.height();
    let output_format = options.format.unwrap_or(if input_format.can_encode() {
        input_format
    } else {
        ImageFormat::Png
    });

    if !output_format.can_encode() {
        return Err(if output_format == ImageFormat::Svg {
            "SVG output encoding is not supported; SVG is supported as an input format only"
                .to_string()
        } else {
            "Unsupported output format".to_string()
        });
    }

    let preserved_exif = if options.preserve_exif {
        extract_exif(data, input_format).map(|mut raw| {
            normalize_exif_orientation(&mut raw);
            raw
        })
    } else {
        None
    };

    let output = encode_image_with_options(
        &decoded,
        output_format,
        options.quality,
        &options.jpeg,
        &options.avif,
        &options.png,
        &options.webp,
        &options.jxl,
        &options.gif,
        &options.bmp,
    )?;

    let output = if let Some(ref tiff) = preserved_exif {
        inject_exif(output, output_format, tiff)
    } else {
        output
    };

    if is_cancelled(cancel_flag) {
        return Err(CANCELLED_ERROR.to_string());
    }

    let output_size = output.len();
    let saved_bytes = input_size as i64 - output_size as i64;
    let saved_percent = if input_size > 0 {
        (saved_bytes as f32 / input_size as f32) * 100.0
    } else {
        0.0
    };

    let result = ConversionResult {
        input_format,
        output_format,
        width,
        height,
        input_size_bytes: input_size,
        output_size_bytes: output_size,
        saved_bytes,
        saved_percent,
        duration_ms: start.elapsed().as_millis().max(1) as u32,
    };

    Ok((output, result))
}

pub fn convert_payload(data: &[u8], options_json: &str, base_dir: Option<&str>) -> ConvertPayload {
    convert_payload_with_cancel(data, options_json, base_dir, None)
}

pub fn convert_payload_with_cancel(
    data: &[u8],
    options_json: &str,
    base_dir: Option<&str>,
    cancel_flag: Option<&AtomicBool>,
) -> ConvertPayload {
    if is_cancelled(cancel_flag) {
        return ConvertPayload {
            bytes: None,
            result_json: None,
            error: Some(CANCELLED_ERROR.to_string()),
        };
    }

    if data.len() > ANDROID_MAX_INPUT_BYTES {
        let max_mb = ANDROID_MAX_INPUT_BYTES / (1024 * 1024);
        return ConvertPayload {
            bytes: None,
            result_json: None,
            error: Some(format!("File exceeds mobile limit ({max_mb} MB)")),
        };
    }

    let options = match parse_options_for_mobile(options_json) {
        Ok(opts) => opts,
        Err(err) => {
            return ConvertPayload {
                bytes: None,
                result_json: None,
                error: Some(err),
            };
        }
    };

    let base_path = base_dir
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(Path::new);

    match convert_bytes_with_cancel(data, &options, base_path, cancel_flag) {
        Ok((bytes, result)) => match serde_json::to_string(&result) {
            Ok(json) => ConvertPayload {
                bytes: Some(bytes),
                result_json: Some(json),
                error: None,
            },
            Err(err) => ConvertPayload {
                bytes: None,
                result_json: None,
                error: Some(format!("Failed to serialize conversion result: {err}")),
            },
        },
        Err(err) => ConvertPayload {
            bytes: None,
            result_json: None,
            error: Some(err),
        },
    }
}

pub fn convert_file_payload(
    input_path: &str,
    output_path: &str,
    options_json: &str,
    base_dir: Option<&str>,
) -> ConvertPayload {
    convert_file_payload_with_cancel(input_path, output_path, options_json, base_dir, None)
}

pub fn convert_file_payload_with_cancel(
    input_path: &str,
    output_path: &str,
    options_json: &str,
    base_dir: Option<&str>,
    cancel_flag: Option<&AtomicBool>,
) -> ConvertPayload {
    if is_cancelled(cancel_flag) {
        return ConvertPayload {
            bytes: None,
            result_json: None,
            error: Some(CANCELLED_ERROR.to_string()),
        };
    }

    let (bytes, _) = match read_file_bounded(input_path) {
        Ok(data) => data,
        Err(err) => {
            return ConvertPayload {
                bytes: None,
                result_json: None,
                error: Some(err),
            };
        }
    };

    let payload = convert_payload_with_cancel(&bytes, options_json, base_dir, cancel_flag);
    let Some(out_bytes) = payload.bytes else {
        return payload;
    };

    if is_cancelled(cancel_flag) {
        return ConvertPayload {
            bytes: None,
            result_json: None,
            error: Some(CANCELLED_ERROR.to_string()),
        };
    }

    if let Some(parent) = Path::new(output_path).parent() {
        if let Err(err) = fs::create_dir_all(parent) {
            return ConvertPayload {
                bytes: None,
                result_json: None,
                error: Some(format!("Failed to create output directory: {err}")),
            };
        }
    }

    if let Err(err) = fs::write(output_path, &out_bytes) {
        let _ = fs::remove_file(output_path);
        return ConvertPayload {
            bytes: None,
            result_json: None,
            error: Some(format!("Failed to write converted file: {err}")),
        };
    }

    // Do not marshal multi-megabyte output bytes back over JNI when writing to disk.
    ConvertPayload {
        bytes: None,
        result_json: payload.result_json,
        error: None,
    }
}

#[cfg(target_os = "android")]
mod android_jni {
    use super::*;
    use jni::objects::{JByteArray, JClass, JObject, JString, JValue};
    use jni::sys::{jboolean, jbyteArray, jint, jintArray, jlong, jobject, jstring, JNI_FALSE, JNI_TRUE};
    use jni::JNIEnv;
    use std::panic::{catch_unwind, AssertUnwindSafe};

    const RESPONSE_CLASS: &str = "com/morfpix/app/ConvertResponse";
    const RESPONSE_CTOR_SIG: &str = "([BLjava/lang/String;Ljava/lang/String;)V";

    fn panic_message(err: Box<dyn std::any::Any + Send>) -> String {
        if let Some(s) = err.downcast_ref::<&str>() {
            format!("Internal engine error: {s}")
        } else if let Some(s) = err.downcast_ref::<String>() {
            format!("Internal engine error: {s}")
        } else {
            "Internal engine error occurred".to_string()
        }
    }

    fn safe_jstring<'local>(env: &mut JNIEnv<'local>, value: &str) -> jstring {
        match env.new_string(value) {
            Ok(s) => s.into_raw(),
            Err(_) => {
                let _ = env.exception_clear();
                std::ptr::null_mut()
            }
        }
    }

    fn read_jstring(env: &mut JNIEnv<'_>, value: &JString<'_>) -> Result<String, String> {
        if value.is_null() {
            return Err("Required string argument was null".to_string());
        }
        env.get_string(value)
            .map(|s| s.to_string_lossy().into_owned())
            .map_err(|e| {
                let _ = env.exception_clear();
                format!("Failed to read string argument: {e}")
            })
    }

    fn build_response<'a>(env: &mut JNIEnv<'a>, payload: ConvertPayload) -> jobject {
        let bytes_obj = match payload.bytes {
            Some(ref data) => match env.byte_array_from_slice(data) {
                Ok(arr) => JObject::from(arr),
                Err(_) => {
                    let _ = env.exception_clear();
                    return build_error_response(
                        env,
                        "Out of memory while returning converted image",
                    );
                }
            },
            None => JObject::null(),
        };

        let result_obj = match payload.result_json {
            Some(ref json) => match env.new_string(json) {
                Ok(s) => JObject::from(s),
                Err(_) => {
                    let _ = env.exception_clear();
                    JObject::null()
                }
            },
            None => JObject::null(),
        };

        let error_obj = match payload.error {
            Some(ref msg) => match env.new_string(msg) {
                Ok(s) => JObject::from(s),
                Err(_) => {
                    let _ = env.exception_clear();
                    JObject::null()
                }
            },
            None => JObject::null(),
        };

        match env.new_object(
            RESPONSE_CLASS,
            RESPONSE_CTOR_SIG,
            &[
                JValue::Object(&bytes_obj),
                JValue::Object(&result_obj),
                JValue::Object(&error_obj),
            ],
        ) {
            Ok(obj) => obj.into_raw(),
            Err(_) => {
                let _ = env.exception_clear();
                std::ptr::null_mut()
            }
        }
    }

    fn build_error_response<'a>(env: &mut JNIEnv<'a>, msg: &str) -> jobject {
        let null_obj = JObject::null();
        let error_obj = match env.new_string(msg) {
            Ok(s) => JObject::from(s),
            Err(_) => {
                let _ = env.exception_clear();
                return std::ptr::null_mut();
            }
        };
        match env.new_object(
            RESPONSE_CLASS,
            RESPONSE_CTOR_SIG,
            &[
                JValue::Object(&null_obj),
                JValue::Object(&null_obj),
                JValue::Object(&error_obj),
            ],
        ) {
            Ok(obj) => obj.into_raw(),
            Err(_) => {
                let _ = env.exception_clear();
                std::ptr::null_mut()
            }
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_com_morfpix_app_MorfpixNative_version<'local>(
        mut env: JNIEnv<'local>,
        _class: JClass<'local>,
    ) -> jstring {
        safe_jstring(&mut env, env!("CARGO_PKG_VERSION"))
    }

    #[no_mangle]
    pub extern "system" fn Java_com_morfpix_app_MorfpixNative_inspectPath<'local>(
        mut env: JNIEnv<'local>,
        _class: JClass<'local>,
        input_path: JString<'local>,
    ) -> jstring {
        let path = match read_jstring(&mut env, &input_path) {
            Ok(p) => p,
            Err(err) => {
                let out = json!({
                    "format": "unknown",
                    "width": serde_json::Value::Null,
                    "height": serde_json::Value::Null,
                    "animated": false,
                    "size_bytes": 0,
                    "error": err,
                })
                .to_string();
                return safe_jstring(&mut env, &out);
            }
        };

        let result_json = match catch_unwind(AssertUnwindSafe(|| inspect_file_json(&path))) {
            Ok(json) => json,
            Err(err) => json!({
                "format": "unknown",
                "width": serde_json::Value::Null,
                "height": serde_json::Value::Null,
                "animated": false,
                "size_bytes": 0,
                "error": panic_message(err),
            })
            .to_string(),
        };

        safe_jstring(&mut env, &result_json)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_morfpix_app_MorfpixNative_renderPreviewFile<'local>(
        mut env: JNIEnv<'local>,
        _class: JClass<'local>,
        input_path: JString<'local>,
        output_path: JString<'local>,
        max_dim: jint,
    ) -> jboolean {
        let Ok(in_path) = read_jstring(&mut env, &input_path) else {
            return JNI_FALSE;
        };
        let Ok(out_path) = read_jstring(&mut env, &output_path) else {
            return JNI_FALSE;
        };
        let bound = max_dim.max(64) as u32;
        match catch_unwind(AssertUnwindSafe(|| {
            render_preview_file(&in_path, &out_path, bound)
        })) {
            Ok(Ok(())) => JNI_TRUE,
            _ => JNI_FALSE,
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_com_morfpix_app_MorfpixNative_renderPreviewBytes<'local>(
        mut env: JNIEnv<'local>,
        _class: JClass<'local>,
        input_path: JString<'local>,
        max_dim: jint,
    ) -> jbyteArray {
        let Ok(in_path) = read_jstring(&mut env, &input_path) else {
            return std::ptr::null_mut();
        };
        let bound = max_dim.max(64) as u32;
        let Ok(Ok(png)) = catch_unwind(AssertUnwindSafe(|| render_preview_bytes(&in_path, bound)))
        else {
            return std::ptr::null_mut();
        };
        match env.byte_array_from_slice(&png) {
            Ok(arr) => arr.into_raw(),
            Err(_) => {
                let _ = env.exception_clear();
                std::ptr::null_mut()
            }
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_com_morfpix_app_MorfpixNative_cancelJob<'local>(
        _env: JNIEnv<'local>,
        _class: JClass<'local>,
        job_id: jlong,
    ) {
        if job_id >= 0 {
            mark_job_cancelled(job_id as u64);
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_com_morfpix_app_MorfpixNative_convertFileWithJob<'local>(
        mut env: JNIEnv<'local>,
        _class: JClass<'local>,
        job_id: jlong,
        input_path: JString<'local>,
        output_path: JString<'local>,
        options_json: JString<'local>,
        base_dir: JString<'local>,
    ) -> jobject {
        let in_path = match read_jstring(&mut env, &input_path) {
            Ok(p) => p,
            Err(err) => return build_error_response(&mut env, &err),
        };
        let out_path = match read_jstring(&mut env, &output_path) {
            Ok(p) => p,
            Err(err) => return build_error_response(&mut env, &err),
        };
        let opts = match read_jstring(&mut env, &options_json) {
            Ok(o) => o,
            Err(err) => return build_error_response(&mut env, &err),
        };
        let base = if base_dir.is_null() {
            None
        } else {
            read_jstring(&mut env, &base_dir).ok()
        };

        let id = job_id.max(0) as u64;
        let cancel_token = begin_job_cancel_token(id);
        let payload = match catch_unwind(AssertUnwindSafe(|| {
            convert_file_payload_with_cancel(
                &in_path,
                &out_path,
                &opts,
                base.as_deref(),
                Some(&cancel_token),
            )
        })) {
            Ok(p) => p,
            Err(err) => ConvertPayload {
                bytes: None,
                result_json: None,
                error: Some(panic_message(err)),
            },
        };
        finish_job_cancel_token(id);

        build_response(&mut env, payload)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_morfpix_app_MorfpixNative_convertFile<'local>(
        mut env: JNIEnv<'local>,
        _class: JClass<'local>,
        input_path: JString<'local>,
        output_path: JString<'local>,
        options_json: JString<'local>,
        base_dir: JString<'local>,
    ) -> jobject {
        let in_path = match read_jstring(&mut env, &input_path) {
            Ok(p) => p,
            Err(err) => return build_error_response(&mut env, &err),
        };
        let out_path = match read_jstring(&mut env, &output_path) {
            Ok(p) => p,
            Err(err) => return build_error_response(&mut env, &err),
        };
        let opts = match read_jstring(&mut env, &options_json) {
            Ok(o) => o,
            Err(err) => return build_error_response(&mut env, &err),
        };
        let base = if base_dir.is_null() {
            None
        } else {
            read_jstring(&mut env, &base_dir).ok()
        };

        let payload = match catch_unwind(AssertUnwindSafe(|| {
            convert_file_payload(&in_path, &out_path, &opts, base.as_deref())
        })) {
            Ok(p) => p,
            Err(err) => ConvertPayload {
                bytes: None,
                result_json: None,
                error: Some(panic_message(err)),
            },
        };

        build_response(&mut env, payload)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_morfpix_app_MorfpixNative_detectFormat<'local>(
        mut env: JNIEnv<'local>,
        _class: JClass<'local>,
        input: JByteArray<'local>,
    ) -> jstring {
        let name = env
            .convert_byte_array(&input)
            .map(|bytes| {
                catch_unwind(AssertUnwindSafe(|| format_name(detect_format(&bytes))))
                    .unwrap_or("unknown")
            })
            .unwrap_or_else(|_| {
                let _ = env.exception_clear();
                "unknown"
            });

        safe_jstring(&mut env, name)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_morfpix_app_MorfpixNative_getDimensions<'local>(
        env: JNIEnv<'local>,
        _class: JClass<'local>,
        input: JByteArray<'local>,
    ) -> jintArray {
        let Ok(bytes) = env.convert_byte_array(&input) else {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        };
        let Some((w, h)) =
            catch_unwind(AssertUnwindSafe(|| read_image_dimensions(&bytes))).unwrap_or(None)
        else {
            return std::ptr::null_mut();
        };
        let Ok(arr) = env.new_int_array(2) else {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        };
        let vals: [jint; 2] = [w as jint, h as jint];
        if env.set_int_array_region(&arr, 0, &vals).is_err() {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        }
        arr.into_raw()
    }

    #[no_mangle]
    pub extern "system" fn Java_com_morfpix_app_MorfpixNative_convert<'local>(
        mut env: JNIEnv<'local>,
        _class: JClass<'local>,
        input: JByteArray<'local>,
        options_json: JString<'local>,
        base_dir: JString<'local>,
    ) -> jobject {
        let bytes = match env.convert_byte_array(&input) {
            Ok(b) => b,
            Err(err) => {
                let _ = env.exception_clear();
                return build_error_response(
                    &mut env,
                    &format!("Failed to read input bytes: {err}"),
                );
            }
        };

        let opts = match read_jstring(&mut env, &options_json) {
            Ok(s) => s,
            Err(err) => return build_error_response(&mut env, &err),
        };

        let base = if base_dir.is_null() {
            None
        } else {
            read_jstring(&mut env, &base_dir).ok()
        };

        let payload = match catch_unwind(AssertUnwindSafe(|| {
            convert_payload(&bytes, &opts, base.as_deref())
        })) {
            Ok(p) => p,
            Err(err) => ConvertPayload {
                bytes: None,
                result_json: None,
                error: Some(panic_message(err)),
            },
        };

        build_response(&mut env, payload)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_path(name: &str) -> std::path::PathBuf {
        let pid = std::process::id();
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        std::env::temp_dir().join(format!("morfpix_android_test_{pid}_{nanos}_{name}"))
    }

    #[test]
    fn mobile_options_cap_default_threads() {
        let opts = parse_options_for_mobile("{}").unwrap();
        assert_eq!(opts.avif.threads, ANDROID_DEFAULT_THREADS);
        assert_eq!(opts.jxl.threads, ANDROID_DEFAULT_THREADS);

        let explicit = parse_options_for_mobile(
            r#"{"avif":{"threads":1,"speed":8},"jxl":{"threads":4}}"#,
        )
        .unwrap();
        assert_eq!(explicit.avif.threads, 1);
        assert_eq!(explicit.avif.speed, 8);
        assert_eq!(explicit.jxl.threads, 4);
    }

    #[test]
    fn convert_payload_handles_svg_to_webp_and_errors() {
        let svg = br##"<svg xmlns="http://www.w3.org/2000/svg" width="32" height="16">
            <rect width="32" height="16" fill="#2563eb"/>
        </svg>"##;

        let ok = convert_payload(
            svg,
            r#"{"format":"webp","quality":85,"svg":{"scale":2.0}}"#,
            None,
        );
        assert!(ok.error.is_none());
        let bytes = ok.bytes.unwrap();
        assert_eq!(detect_format(&bytes), ImageFormat::WebP);
        assert_eq!(read_image_dimensions(&bytes), Some((64, 32)));
        let meta: serde_json::Value = serde_json::from_str(&ok.result_json.unwrap()).unwrap();
        assert_eq!(meta["output_format"], "webp");
        assert_eq!(meta["width"], 64);
        assert_eq!(meta["height"], 32);

        let bad_json = convert_payload(svg, "{bad json", None);
        assert!(bad_json.bytes.is_none());
        assert!(bad_json
            .error
            .unwrap()
            .contains("Invalid conversion options"));

        let bad_fmt = convert_payload(svg, r#"{"format":"svg"}"#, None);
        assert!(bad_fmt.bytes.is_none());
        assert!(bad_fmt.error.unwrap().contains("not supported"));
    }

    #[test]
    fn inspect_and_convert_file_payload_work_without_returning_bytes() {
        let svg = br##"<svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
            <rect width="40" height="20" fill="#10b981"/>
        </svg>"##;
        let in_path = temp_path("in.svg");
        let out_path = temp_path("out.webp");
        let preview_path = temp_path("preview.png");
        fs::write(&in_path, svg).unwrap();

        let inspect: serde_json::Value =
            serde_json::from_str(&inspect_file_json(in_path.to_str().unwrap())).unwrap();
        assert_eq!(inspect["format"], "svg");
        assert_eq!(inspect["width"], 40);
        assert_eq!(inspect["height"], 20);
        assert_eq!(inspect["animated"], false);
        assert!(inspect["error"].is_null());

        let converted = convert_file_payload(
            in_path.to_str().unwrap(),
            out_path.to_str().unwrap(),
            r#"{"format":"webp","quality":80,"svg":{"scale":2.0}}"#,
            None,
        );
        assert!(converted.error.is_none());
        assert!(converted.bytes.is_none());
        let meta: serde_json::Value =
            serde_json::from_str(&converted.result_json.unwrap()).unwrap();
        assert_eq!(meta["width"], 80);
        assert_eq!(meta["height"], 40);
        assert!(out_path.exists());

        render_preview_file(
            in_path.to_str().unwrap(),
            preview_path.to_str().unwrap(),
            64,
        )
        .unwrap();
        let preview_bytes = fs::read(&preview_path).unwrap();
        assert_eq!(detect_format(&preview_bytes), ImageFormat::Png);

        let _ = fs::remove_file(&in_path);
        let _ = fs::remove_file(&out_path);
        let _ = fs::remove_file(&preview_path);
    }

    #[test]
    fn render_preview_bounds_tall_portrait_images() {
        let svg = br##"<svg xmlns="http://www.w3.org/2000/svg" width="40" height="400">
            <rect width="40" height="400" fill="#ef4444"/>
        </svg>"##;
        let in_path = temp_path("tall.svg");
        let preview_path = temp_path("tall_preview.png");
        fs::write(&in_path, svg).unwrap();

        render_preview_file(
            in_path.to_str().unwrap(),
            preview_path.to_str().unwrap(),
            128,
        )
        .unwrap();
        let bytes = fs::read(&preview_path).unwrap();
        let (w, h) = read_image_dimensions(&bytes).unwrap();
        assert!(w <= 128 && h <= 128, "expected bounded preview, got {w}x{h}");

        let _ = fs::remove_file(&in_path);
        let _ = fs::remove_file(&preview_path);
    }

    #[test]
    fn inspect_missing_and_empty_file_returns_structured_error() {
        let missing: serde_json::Value =
            serde_json::from_str(&inspect_file_json("/nonexistent/morfpix_missing.png")).unwrap();
        assert!(missing["error"].is_string());

        let empty_path = temp_path("empty.bin");
        fs::write(&empty_path, []).unwrap();
        let empty: serde_json::Value =
            serde_json::from_str(&inspect_file_json(empty_path.to_str().unwrap())).unwrap();
        assert_eq!(empty["error"], "Selected file is empty");
        let _ = fs::remove_file(&empty_path);
    }

    #[test]
    fn cooperative_cancel_stops_before_writing_output() {
        let svg = br##"<svg xmlns="http://www.w3.org/2000/svg" width="32" height="32">
            <rect width="32" height="32" fill="#0f766e"/>
        </svg>"##;
        let in_path = temp_path("cancel_in.svg");
        let out_path = temp_path("cancel_out.webp");
        fs::write(&in_path, svg).unwrap();

        let job_id = 9001u64;
        mark_job_cancelled(job_id);
        let token = begin_job_cancel_token(job_id);
        let payload = convert_file_payload_with_cancel(
            in_path.to_str().unwrap(),
            out_path.to_str().unwrap(),
            r#"{"format":"webp","quality":80}"#,
            None,
            Some(&token),
        );
        finish_job_cancel_token(job_id);

        assert_eq!(payload.error.as_deref(), Some(CANCELLED_ERROR));
        assert!(!out_path.exists());
        let _ = fs::remove_file(&in_path);
    }

    #[test]
    fn mobile_json_avif_variants_parse_and_encode() {
        let svg = br##"<svg xmlns="http://www.w3.org/2000/svg" width="32" height="32">
            <rect width="32" height="32" fill="#0f766e"/>
        </svg>"##;

        for depth in ["auto", "8", "10", "eight", "ten"] {
            let json = format!(
                r#"{{"format":"avif","quality":62,"avif":{{"speed":8,"bit_depth":"{depth}","color_model":"ycbcr","alpha_mode":"clean","threads":2}}}}"#
            );
            let payload = convert_payload(svg, &json, None);
            assert!(
                payload.error.is_none(),
                "AVIF bit_depth={depth} failed: {:?}",
                payload.error
            );
            let bytes = payload.bytes.unwrap();
            assert_eq!(detect_format(&bytes), ImageFormat::Avif);
        }
    }

    #[test]
    fn render_preview_bytes_returns_png_without_temp_file() {
        let svg = br##"<svg xmlns="http://www.w3.org/2000/svg" width="64" height="32">
            <rect width="64" height="32" fill="#2563eb"/>
        </svg>"##;
        let in_path = temp_path("preview_bytes.svg");
        fs::write(&in_path, svg).unwrap();

        let png = render_preview_bytes(in_path.to_str().unwrap(), 64).unwrap();
        assert_eq!(detect_format(&png), ImageFormat::Png);
        assert_eq!(read_image_dimensions(&png), Some((64, 32)));
        let _ = fs::remove_file(&in_path);
    }
}
