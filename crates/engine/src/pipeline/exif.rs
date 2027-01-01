use crate::types::ImageFormat;

const EXIF_HEADER: &[u8; 6] = b"Exif\0\0";

/// Strips a leading `Exif\0\0` header if present, returning raw TIFF bytes.
fn strip_exif_header(bytes: &[u8]) -> &[u8] {
    bytes.strip_prefix(EXIF_HEADER).unwrap_or(bytes)
}

/// Extracts raw TIFF EXIF bytes from JPEG, PNG, or WebP containers.
pub fn extract_exif(data: &[u8], format: ImageFormat) -> Option<Vec<u8>> {
    match format {
        ImageFormat::Jpeg => extract_jpeg_exif(data),
        ImageFormat::Png => extract_png_exif(data),
        ImageFormat::WebP => extract_webp_exif(data),
        _ => None,
    }
}

/// Resets TIFF IFD0 Orientation tag (`0x0112`) to `1` (Normal) so viewers do not
/// double-rotate images that were already orientation-normalized during decode.
pub fn normalize_exif_orientation(exif: &mut [u8]) {
    if exif.len() < 8 {
        return;
    }
    let le = match &exif[0..2] {
        b"II" => true,
        b"MM" => false,
        _ => return,
    };

    let read_u16 = |buf: &[u8], off: usize| -> Option<u16> {
        let slice = buf.get(off..off + 2)?;
        Some(if le {
            u16::from_le_bytes([slice[0], slice[1]])
        } else {
            u16::from_be_bytes([slice[0], slice[1]])
        })
    };
    let read_u32 = |buf: &[u8], off: usize| -> Option<u32> {
        let slice = buf.get(off..off + 4)?;
        Some(if le {
            u32::from_le_bytes([slice[0], slice[1], slice[2], slice[3]])
        } else {
            u32::from_be_bytes([slice[0], slice[1], slice[2], slice[3]])
        })
    };

    if read_u16(exif, 2) != Some(42) {
        return;
    }
    let Some(ifd0_off) = read_u32(exif, 4).map(|v| v as usize) else {
        return;
    };
    let Some(entry_count) = read_u16(exif, ifd0_off).map(|v| v as usize) else {
        return;
    };

    for i in 0..entry_count {
        let entry_off = match ifd0_off.checked_add(2).and_then(|o| o.checked_add(i * 12)) {
            Some(o) => o,
            None => return,
        };
        if entry_off + 12 > exif.len() {
            return;
        }
        let tag = read_u16(exif, entry_off);
        let field_type = read_u16(exif, entry_off + 2);
        let count = read_u32(exif, entry_off + 4);
        if tag == Some(0x0112) && field_type == Some(3) && count == Some(1) {
            let val_bytes = if le { 1u16.to_le_bytes() } else { 1u16.to_be_bytes() };
            exif[entry_off + 8] = val_bytes[0];
            exif[entry_off + 9] = val_bytes[1];
            return;
        }
    }
}

/// Injects raw TIFF EXIF bytes into encoded JPEG, PNG, or WebP output.
/// Other formats (AVIF, JXL, GIF, BMP) are returned unchanged.
pub fn inject_exif(output: Vec<u8>, format: ImageFormat, exif_tiff: &[u8]) -> Vec<u8> {
    if exif_tiff.is_empty() {
        return output;
    }
    match format {
        ImageFormat::Jpeg => inject_jpeg_exif(output, exif_tiff),
        ImageFormat::Png => inject_png_exif(output, exif_tiff),
        ImageFormat::WebP => inject_webp_exif(output, exif_tiff),
        _ => output,
    }
}

fn extract_jpeg_exif(data: &[u8]) -> Option<Vec<u8>> {
    if data.len() < 4 || data[0] != 0xFF || data[1] != 0xD8 {
        return None;
    }
    let mut pos = 2usize;
    while pos + 3 < data.len() {
        if data[pos] != 0xFF {
            return None;
        }
        while pos < data.len() && data[pos] == 0xFF {
            pos += 1;
        }
        if pos >= data.len() {
            return None;
        }
        let marker = data[pos];
        pos += 1;
        if marker == 0xDA || marker == 0xD9 {
            return None; // SOS or EOI
        }
        if marker == 0x01 || (0xD0..=0xD7).contains(&marker) {
            continue;
        }
        if pos + 2 > data.len() {
            return None;
        }
        let seg_len = u16::from_be_bytes([data[pos], data[pos + 1]]) as usize;
        if seg_len < 2 || pos + seg_len > data.len() {
            return None;
        }
        let payload = &data[pos + 2..pos + seg_len];
        if marker == 0xE1 && payload.starts_with(EXIF_HEADER) {
            let tiff = &payload[EXIF_HEADER.len()..];
            if !tiff.is_empty() {
                return Some(tiff.to_vec());
            }
        }
        pos += seg_len;
    }
    None
}

fn inject_jpeg_exif(output: Vec<u8>, exif_tiff: &[u8]) -> Vec<u8> {
    if output.len() < 4 || output[0] != 0xFF || output[1] != 0xD8 {
        return output;
    }
    // JPEG APP1 segment length field is 16-bit and includes the 2 length bytes + 6-byte header.
    let seg_len = match exif_tiff.len().checked_add(2 + EXIF_HEADER.len()) {
        Some(len) if len <= u16::MAX as usize => len as u16,
        _ => return output,
    };

    let mut insert_at = 2usize;
    // Keep JFIF APP0 first if present so legacy decoders stay happy.
    if output.len() >= 6 && output[2] == 0xFF && output[3] == 0xE0 {
        let app0_len = u16::from_be_bytes([output[4], output[5]]) as usize;
        if app0_len >= 2 && 4 + app0_len <= output.len() {
            insert_at = 4 + app0_len;
        }
    }

    let mut out = Vec::with_capacity(output.len() + 2 + seg_len as usize);
    out.extend_from_slice(&output[..insert_at]);
    out.push(0xFF);
    out.push(0xE1);
    out.extend_from_slice(&seg_len.to_be_bytes());
    out.extend_from_slice(EXIF_HEADER);
    out.extend_from_slice(exif_tiff);
    out.extend_from_slice(&output[insert_at..]);
    out
}

fn extract_png_exif(data: &[u8]) -> Option<Vec<u8>> {
    const PNG_SIG: &[u8] = b"\x89PNG\r\n\x1a\n";
    if !data.starts_with(PNG_SIG) {
        return None;
    }
    let mut pos = PNG_SIG.len();
    while pos + 12 <= data.len() {
        let chunk_len =
            u32::from_be_bytes([data[pos], data[pos + 1], data[pos + 2], data[pos + 3]]) as usize;
        let chunk_type = &data[pos + 4..pos + 8];
        let payload_start = pos + 8;
        let payload_end = payload_start.checked_add(chunk_len)?;
        if payload_end + 4 > data.len() {
            return None;
        }
        if chunk_type == b"eXIf" {
            let tiff = strip_exif_header(&data[payload_start..payload_end]);
            if !tiff.is_empty() {
                return Some(tiff.to_vec());
            }
        }
        if chunk_type == b"IEND" {
            return None;
        }
        pos = payload_end + 4;
    }
    None
}

fn inject_png_exif(output: Vec<u8>, exif_tiff: &[u8]) -> Vec<u8> {
    const PNG_SIG: &[u8] = b"\x89PNG\r\n\x1a\n";
    if !output.starts_with(PNG_SIG) || exif_tiff.len() > u32::MAX as usize {
        return output;
    }
    let mut insert_at = None;
    let mut pos = PNG_SIG.len();
    while pos + 12 <= output.len() {
        let chunk_len =
            u32::from_be_bytes([output[pos], output[pos + 1], output[pos + 2], output[pos + 3]])
                as usize;
        let chunk_type = &output[pos + 4..pos + 8];
        if chunk_type == b"IDAT" || chunk_type == b"IEND" {
            insert_at = Some(pos);
            break;
        }
        let next = match pos.checked_add(12).and_then(|o| o.checked_add(chunk_len)) {
            Some(n) if n <= output.len() => n,
            _ => return output,
        };
        pos = next;
    }
    let Some(insert_at) = insert_at else {
        return output;
    };

    let mut hasher = crc32fast::Hasher::new();
    hasher.update(b"eXIf");
    hasher.update(exif_tiff);
    let crc = hasher.finalize();

    let mut out = Vec::with_capacity(output.len() + 12 + exif_tiff.len());
    out.extend_from_slice(&output[..insert_at]);
    out.extend_from_slice(&(exif_tiff.len() as u32).to_be_bytes());
    out.extend_from_slice(b"eXIf");
    out.extend_from_slice(exif_tiff);
    out.extend_from_slice(&crc.to_be_bytes());
    out.extend_from_slice(&output[insert_at..]);
    out
}

fn extract_webp_exif(data: &[u8]) -> Option<Vec<u8>> {
    if data.len() < 12 || &data[0..4] != b"RIFF" || &data[8..12] != b"WEBP" {
        return None;
    }
    let mut pos = 12usize;
    while pos + 8 <= data.len() {
        let fourcc = &data[pos..pos + 4];
        let chunk_size =
            u32::from_le_bytes([data[pos + 4], data[pos + 5], data[pos + 6], data[pos + 7]])
                as usize;
        let payload_start = pos + 8;
        let payload_end = payload_start.checked_add(chunk_size)?;
        if payload_end > data.len() {
            return None;
        }
        if fourcc == b"EXIF" {
            let tiff = strip_exif_header(&data[payload_start..payload_end]);
            if !tiff.is_empty() {
                return Some(tiff.to_vec());
            }
        }
        let padded = chunk_size + (chunk_size & 1);
        pos = payload_start.checked_add(padded)?;
    }
    None
}

fn read_webp_dimensions(data: &[u8]) -> Option<(u32, u32, bool)> {
    let mut pos = 12usize;
    while pos + 8 <= data.len() {
        let fourcc = &data[pos..pos + 4];
        let chunk_size =
            u32::from_le_bytes([data[pos + 4], data[pos + 5], data[pos + 6], data[pos + 7]])
                as usize;
        let payload_start = pos + 8;
        let payload_end = payload_start.checked_add(chunk_size)?;
        if payload_end > data.len() {
            return None;
        }
        let p = &data[payload_start..payload_end];
        if fourcc == b"VP8 " && p.len() >= 10 && p[3] == 0x9D && p[4] == 0x01 && p[5] == 0x2A {
            let w = (u16::from_le_bytes([p[6], p[7]]) & 0x3FFF) as u32;
            let h = (u16::from_le_bytes([p[8], p[9]]) & 0x3FFF) as u32;
            return Some((w, h, false));
        }
        if fourcc == b"VP8L" && p.len() >= 5 && p[0] == 0x2F {
            let bits = u32::from_le_bytes([p[1], p[2], p[3], p[4]]);
            let w = (bits & 0x3FFF) + 1;
            let h = ((bits >> 14) & 0x3FFF) + 1;
            let has_alpha = ((bits >> 28) & 1) == 1;
            return Some((w, h, has_alpha));
        }
        let padded = chunk_size + (chunk_size & 1);
        pos = payload_start.checked_add(padded)?;
    }
    None
}

fn inject_webp_exif(output: Vec<u8>, exif_tiff: &[u8]) -> Vec<u8> {
    if output.len() < 20 || &output[0..4] != b"RIFF" || &output[8..12] != b"WEBP" {
        return output;
    }

    let exif_len = exif_tiff.len();
    let pad = exif_len & 1;

    // Build chunks: either update existing VP8X flags or prepend a valid VP8X chunk.
    let mut body = Vec::with_capacity(output.len() + 26 + exif_len + pad);
    if &output[12..16] == b"VP8X" && output.len() >= 30 {
        body.extend_from_slice(&output[12..]);
        // Set EXIF bit (0x08) in VP8X flags byte (offset 8 within body).
        body[8] |= 0x08;
    } else {
        let Some((w, h, has_alpha)) = read_webp_dimensions(&output) else {
            return output;
        };
        if w == 0 || h == 0 || w > 0x100_0000 || h > 0x100_0000 {
            return output;
        }
        let flags: u8 = 0x08 | if has_alpha { 0x10 } else { 0x00 };
        let w_m1 = (w - 1).to_le_bytes();
        let h_m1 = (h - 1).to_le_bytes();
        body.extend_from_slice(b"VP8X");
        body.extend_from_slice(&10u32.to_le_bytes());
        body.push(flags);
        body.extend_from_slice(&[0u8; 3]);
        body.extend_from_slice(&w_m1[0..3]);
        body.extend_from_slice(&h_m1[0..3]);
        body.extend_from_slice(&output[12..]);
    }

    body.extend_from_slice(b"EXIF");
    body.extend_from_slice(&(exif_len as u32).to_le_bytes());
    body.extend_from_slice(exif_tiff);
    if pad == 1 {
        body.push(0);
    }

    let riff_size = match body.len().checked_add(4) {
        Some(n) if n <= u32::MAX as usize => n as u32,
        _ => return output,
    };

    let mut out = Vec::with_capacity(12 + body.len());
    out.extend_from_slice(b"RIFF");
    out.extend_from_slice(&riff_size.to_le_bytes());
    out.extend_from_slice(b"WEBP");
    out.extend_from_slice(&body);
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::{DynamicImage, RgbImage};

    fn minimal_tiff_with_orientation(orientation: u16, little_endian: bool) -> Vec<u8> {
        let mut buf = Vec::new();
        if little_endian {
            buf.extend_from_slice(b"II");
            buf.extend_from_slice(&42u16.to_le_bytes());
            buf.extend_from_slice(&8u32.to_le_bytes());
            buf.extend_from_slice(&1u16.to_le_bytes()); // 1 IFD entry
            buf.extend_from_slice(&0x0112u16.to_le_bytes()); // Orientation
            buf.extend_from_slice(&3u16.to_le_bytes()); // SHORT
            buf.extend_from_slice(&1u32.to_le_bytes()); // count = 1
            buf.extend_from_slice(&orientation.to_le_bytes());
            buf.extend_from_slice(&0u16.to_le_bytes());
            buf.extend_from_slice(&0u32.to_le_bytes()); // next IFD = 0
        } else {
            buf.extend_from_slice(b"MM");
            buf.extend_from_slice(&42u16.to_be_bytes());
            buf.extend_from_slice(&8u32.to_be_bytes());
            buf.extend_from_slice(&1u16.to_be_bytes());
            buf.extend_from_slice(&0x0112u16.to_be_bytes());
            buf.extend_from_slice(&3u16.to_be_bytes());
            buf.extend_from_slice(&1u32.to_be_bytes());
            buf.extend_from_slice(&orientation.to_be_bytes());
            buf.extend_from_slice(&0u16.to_be_bytes());
            buf.extend_from_slice(&0u32.to_be_bytes());
        }
        buf
    }

    #[test]
    fn normalizes_orientation_le_and_be() {
        let mut le = minimal_tiff_with_orientation(6, true);
        normalize_exif_orientation(&mut le);
        assert_eq!(u16::from_le_bytes([le[18], le[19]]), 1);

        let mut be = minimal_tiff_with_orientation(8, false);
        normalize_exif_orientation(&mut be);
        assert_eq!(u16::from_be_bytes([be[18], be[19]]), 1);
    }

    #[test]
    fn malformed_exif_does_not_panic() {
        let mut tiny = vec![b'I', b'I', 42];
        normalize_exif_orientation(&mut tiny);
        let mut garbage = vec![0xFF; 32];
        normalize_exif_orientation(&mut garbage);
    }

    #[test]
    fn roundtrips_exif_for_jpeg_png_and_webp() {
        let img = DynamicImage::ImageRgb8(RgbImage::new(16, 12));
        let mut tiff = minimal_tiff_with_orientation(6, true);
        normalize_exif_orientation(&mut tiff);

        for fmt in [ImageFormat::Jpeg, ImageFormat::Png, ImageFormat::WebP] {
            let encoded = crate::codec::encode_image(&img, fmt, 80).unwrap();
            let with_exif = inject_exif(encoded, fmt, &tiff);
            let extracted = extract_exif(&with_exif, fmt).expect("exif should roundtrip");
            assert_eq!(extracted, tiff);
            let decoded = crate::pipeline::decode_image_with_format(&with_exif, fmt).unwrap();
            assert_eq!(decoded.width(), 16);
            assert_eq!(decoded.height(), 12);
        }
    }
}
