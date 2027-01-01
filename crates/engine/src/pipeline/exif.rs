use crate::types::ImageFormat;

const EXIF_HEADER: &[u8; 6] = b"Exif\0\0";

/// Strips a leading `Exif\0\0` header if present, returning raw TIFF bytes.
fn strip_exif_header(bytes: &[u8]) -> &[u8] {
    bytes.strip_prefix(EXIF_HEADER).unwrap_or(bytes)
}

/// Extracts raw TIFF EXIF bytes from JPEG, PNG, WebP, AVIF, or JXL containers.
pub fn extract_exif(data: &[u8], format: ImageFormat) -> Option<Vec<u8>> {
    match format {
        ImageFormat::Jpeg => extract_jpeg_exif(data),
        ImageFormat::Png => extract_png_exif(data),
        ImageFormat::WebP => extract_webp_exif(data),
        ImageFormat::Avif => extract_avif_exif(data),
        ImageFormat::Jxl => extract_jxl_exif(data),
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

/// Injects raw TIFF EXIF bytes into encoded JPEG, PNG, WebP, AVIF, or JXL output.
/// Other formats (GIF, BMP) are returned unchanged.
pub fn inject_exif(output: Vec<u8>, format: ImageFormat, exif_tiff: &[u8]) -> Vec<u8> {
    if exif_tiff.is_empty() {
        return output;
    }
    match format {
        ImageFormat::Jpeg => inject_jpeg_exif(output, exif_tiff),
        ImageFormat::Png => inject_png_exif(output, exif_tiff),
        ImageFormat::WebP => inject_webp_exif(output, exif_tiff),
        ImageFormat::Avif => inject_avif_exif(output, exif_tiff),
        ImageFormat::Jxl => inject_jxl_exif(output, exif_tiff),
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

// ---------------------------------------------------------------------------
// ISOBMFF helpers for AVIF (HEIF §A.2.1) and JXL (ISO/IEC 18181-2)
// ---------------------------------------------------------------------------

struct BmffBox {
    fourcc: [u8; 4],
    start: usize,
    payload_start: usize,
    end: usize,
}

fn read_be_u16(buf: &[u8], off: usize) -> Option<u16> {
    let s = buf.get(off..off + 2)?;
    Some(u16::from_be_bytes([s[0], s[1]]))
}

fn read_be_u32(buf: &[u8], off: usize) -> Option<u32> {
    let s = buf.get(off..off + 4)?;
    Some(u32::from_be_bytes([s[0], s[1], s[2], s[3]]))
}

fn read_be_uint(buf: &[u8], off: usize, size: usize) -> Option<u64> {
    match size {
        0 => Some(0),
        4 => read_be_u32(buf, off).map(u64::from),
        8 => {
            let s = buf.get(off..off + 8)?;
            Some(u64::from_be_bytes([s[0], s[1], s[2], s[3], s[4], s[5], s[6], s[7]]))
        }
        _ => None,
    }
}

fn iter_bmff_boxes(data: &[u8], start: usize, end: usize) -> Vec<BmffBox> {
    let mut boxes = Vec::new();
    let mut pos = start;
    while pos + 8 <= end {
        let Some(size32) = read_be_u32(data, pos) else {
            break;
        };
        let fourcc = [data[pos + 4], data[pos + 5], data[pos + 6], data[pos + 7]];
        let (box_size, header_len) = match size32 {
            0 => (end - pos, 8usize),
            1 => {
                let Some(s64) = read_be_uint(data, pos + 8, 8) else {
                    break;
                };
                let Ok(s) = usize::try_from(s64) else {
                    break;
                };
                (s, 16usize)
            }
            n => (n as usize, 8usize),
        };
        if box_size < header_len || pos + box_size > end {
            break;
        }
        boxes.push(BmffBox {
            fourcc,
            start: pos,
            payload_start: pos + header_len,
            end: pos + box_size,
        });
        pos += box_size;
    }
    boxes
}

fn parse_heif_exif_body(body: &[u8]) -> Option<Vec<u8>> {
    let offset = read_be_u32(body, 0)? as usize;
    let start = 4usize.checked_add(offset)?;
    let tiff = strip_exif_header(body.get(start..)?);
    if tiff.is_empty() {
        None
    } else {
        Some(tiff.to_vec())
    }
}

fn extract_avif_exif(data: &[u8]) -> Option<Vec<u8>> {
    let top = iter_bmff_boxes(data, 0, data.len());
    let meta = top.iter().find(|b| &b.fourcc == b"meta")?;
    // `meta` is a FullBox (4-byte version/flags header).
    if meta.payload_start + 4 > meta.end {
        return None;
    }
    let children = iter_bmff_boxes(data, meta.payload_start + 4, meta.end);

    // 1. Find `Exif` item ID in `iinf`.
    let iinf = children.iter().find(|b| &b.fourcc == b"iinf")?;
    let iinf_ver = *data.get(iinf.payload_start)?;
    let (count, entries_start) = if iinf_ver == 0 {
        (read_be_u16(data, iinf.payload_start + 4)? as usize, iinf.payload_start + 6)
    } else {
        (read_be_u32(data, iinf.payload_start + 4)? as usize, iinf.payload_start + 8)
    };
    let mut exif_item_id: Option<u32> = None;
    for infe in iter_bmff_boxes(data, entries_start, iinf.end).into_iter().take(count) {
        if &infe.fourcc != b"infe" || infe.payload_start + 12 > infe.end {
            continue;
        }
        let ver = data[infe.payload_start];
        let (id, typ_off) = if ver == 2 {
            (read_be_u16(data, infe.payload_start + 4)? as u32, infe.payload_start + 8)
        } else if ver == 3 {
            (read_be_u32(data, infe.payload_start + 4)?, infe.payload_start + 10)
        } else {
            continue;
        };
        if data.get(typ_off..typ_off + 4) == Some(b"Exif") {
            exif_item_id = Some(id);
            break;
        }
    }
    let exif_id = exif_item_id?;

    // 2. Locate the extent bytes for `exif_id` in `iloc`.
    let iloc = children.iter().find(|b| &b.fourcc == b"iloc")?;
    let p = iloc.payload_start;
    let ver = *data.get(p)?;
    if ver > 2 {
        return None;
    }
    let b4 = *data.get(p + 4)?;
    let b5 = *data.get(p + 5)?;
    let offset_size = (b4 >> 4) as usize;
    let length_size = (b4 & 0x0F) as usize;
    let base_offset_size = (b5 >> 4) as usize;
    let index_size = if ver == 1 || ver == 2 {
        (b5 & 0x0F) as usize
    } else {
        0
    };
    let (item_count, mut cur) = if ver < 2 {
        (read_be_u16(data, p + 6)? as usize, p + 8)
    } else {
        (read_be_u32(data, p + 6)? as usize, p + 10)
    };

    for _ in 0..item_count {
        let id = if ver < 2 {
            let v = read_be_u16(data, cur)? as u32;
            cur += 2;
            v
        } else {
            let v = read_be_u32(data, cur)?;
            cur += 4;
            v
        };
        let construction_method = if ver == 1 || ver == 2 {
            let cm = read_be_u16(data, cur)? & 0x0F;
            cur += 2;
            cm
        } else {
            0
        };
        cur += 2; // data_reference_index
        let base_offset = read_be_uint(data, cur, base_offset_size)?;
        cur += base_offset_size;
        let extent_count = read_be_u16(data, cur)? as usize;
        cur += 2;
        for _ in 0..extent_count {
            cur += index_size;
            let ext_offset = read_be_uint(data, cur, offset_size)?;
            cur += offset_size;
            let ext_len = read_be_uint(data, cur, length_size)?;
            cur += length_size;
            if id == exif_id && construction_method == 0 && ext_len >= 4 {
                let start = usize::try_from(base_offset.checked_add(ext_offset)?).ok()?;
                let len = usize::try_from(ext_len).ok()?;
                let end = start.checked_add(len)?;
                let body = data.get(start..end)?;
                return parse_heif_exif_body(body);
            }
        }
    }
    None
}

fn inject_avif_exif(output: Vec<u8>, exif_tiff: &[u8]) -> Vec<u8> {
    let top = iter_bmff_boxes(&output, 0, output.len());
    // Expect standard avif-serialize layout: [ftyp, meta, mdat] (all 32-bit sizes).
    let (Some(meta), Some(mdat)) = (
        top.iter().find(|b| &b.fourcc == b"meta"),
        top.iter().find(|b| &b.fourcc == b"mdat"),
    ) else {
        return output;
    };
    if meta.end > mdat.start || mdat.payload_start - mdat.start != 8 || meta.payload_start + 4 > meta.end {
        return output;
    }

    let children = iter_bmff_boxes(&output, meta.payload_start + 4, meta.end);
    let (Some(pitm), Some(iinf), Some(iloc)) = (
        children.iter().find(|b| &b.fourcc == b"pitm"),
        children.iter().find(|b| &b.fourcc == b"iinf"),
        children.iter().find(|b| &b.fourcc == b"iloc"),
    ) else {
        return output;
    };
    let iref_opt = children.iter().find(|b| &b.fourcc == b"iref");

    // Primary item ID from `pitm`.
    let pitm_ver = output[pitm.payload_start];
    let Some(primary_id) = (if pitm_ver == 0 {
        read_be_u16(&output, pitm.payload_start + 4).map(u32::from)
    } else {
        read_be_u32(&output, pitm.payload_start + 4)
    }) else {
        return output;
    };

    // Only rewrite simple `iinf` v0 and `iloc` v0 (offset_size=4, length_size=4, base_offset_size=0).
    if output[iinf.payload_start] != 0 || output[iloc.payload_start] != 0 {
        return output;
    }
    if output[iloc.payload_start + 4] != 0x44 || output[iloc.payload_start + 5] != 0x00 {
        return output;
    }
    let Some(iinf_count) = read_be_u16(&output, iinf.payload_start + 4) else {
        return output;
    };
    let Some(iloc_count) = read_be_u16(&output, iloc.payload_start + 6) else {
        return output;
    };

    // Find highest existing item ID so our `Exif` item ID is unique.
    let mut max_id = primary_id;
    for infe in iter_bmff_boxes(&output, iinf.payload_start + 6, iinf.end) {
        if &infe.fourcc == b"infe" && infe.payload_start + 6 <= infe.end {
            let ver = output[infe.payload_start];
            let id = if ver == 2 {
                read_be_u16(&output, infe.payload_start + 4).map(u32::from)
            } else if ver == 3 {
                read_be_u32(&output, infe.payload_start + 4)
            } else {
                None
            };
            if let Some(id) = id {
                max_id = max_id.max(id);
            }
        }
    }
    let Ok(exif_id) = u16::try_from(max_id.saturating_add(1)) else {
        return output;
    };
    let Ok(primary_id_u16) = u16::try_from(primary_id) else {
        return output;
    };

    // Prepare HEIF A.2.1 Exif item payload: 4-byte `exif_tiff_header_offset = 0` + TIFF bytes.
    let exif_body_len = match exif_tiff.len().checked_add(4) {
        Some(n) if n <= u32::MAX as usize => n,
        _ => return output,
    };

    // New `infe` v2 box for Exif item (25 bytes).
    let mut infe_box = Vec::with_capacity(25);
    infe_box.extend_from_slice(&25u32.to_be_bytes());
    infe_box.extend_from_slice(b"infe");
    infe_box.push(2); // version 2
    infe_box.extend_from_slice(&[0u8; 3]); // flags
    infe_box.extend_from_slice(&exif_id.to_be_bytes());
    infe_box.extend_from_slice(&0u16.to_be_bytes()); // protection index
    infe_box.extend_from_slice(b"Exif");
    infe_box.extend_from_slice(b"Exif\0");

    // New `cdsc` single-item reference box (14 bytes).
    let mut cdsc_box = Vec::with_capacity(14);
    cdsc_box.extend_from_slice(&14u32.to_be_bytes());
    cdsc_box.extend_from_slice(b"cdsc");
    cdsc_box.extend_from_slice(&exif_id.to_be_bytes()); // from_item_id
    cdsc_box.extend_from_slice(&1u16.to_be_bytes()); // reference_count
    cdsc_box.extend_from_slice(&primary_id_u16.to_be_bytes()); // to_item_id

    let infe_delta = infe_box.len(); // 25
    let iref_delta = if iref_opt.is_some() {
        cdsc_box.len() // 14
    } else {
        12 + cdsc_box.len() // 26 (FullBox header + cdsc)
    };
    let iloc_entry_len = 14usize; // id(2) + dat_ref(2) + ext_count(2) + offset(4) + len(4)
    let delta_meta = infe_delta + iref_delta + iloc_entry_len;

    // Validate `iloc` extent records and shift every existing offset by `+delta_meta`.
    let mut cur = iloc.payload_start + 8;
    let mut new_iloc_items = Vec::with_capacity(iloc.end - cur + iloc_entry_len);
    for _ in 0..iloc_count {
        if cur + 6 > iloc.end {
            return output;
        }
        new_iloc_items.extend_from_slice(&output[cur..cur + 6]); // id, data_ref_idx, extent_count
        let ext_count = read_be_u16(&output, cur + 4).unwrap_or(0) as usize;
        cur += 6;
        for _ in 0..ext_count {
            let (Some(old_off), Some(old_len)) =
                (read_be_u32(&output, cur), read_be_u32(&output, cur + 4))
            else {
                return output;
            };
            let Some(new_off) = old_off.checked_add(delta_meta as u32) else {
                return output;
            };
            new_iloc_items.extend_from_slice(&new_off.to_be_bytes());
            new_iloc_items.extend_from_slice(&old_len.to_be_bytes());
            cur += 8;
        }
    }
    let Some(exif_offset) = mdat.end.checked_add(delta_meta).and_then(|v| u32::try_from(v).ok())
    else {
        return output;
    };
    new_iloc_items.extend_from_slice(&exif_id.to_be_bytes());
    new_iloc_items.extend_from_slice(&0u16.to_be_bytes()); // data_ref_idx
    new_iloc_items.extend_from_slice(&1u16.to_be_bytes()); // extent_count
    new_iloc_items.extend_from_slice(&exif_offset.to_be_bytes());
    new_iloc_items.extend_from_slice(&(exif_body_len as u32).to_be_bytes());

    let new_iloc_size = 16 + new_iloc_items.len(); // header(8) + ver/flags(4) + sizes(2) + count(2)
    let new_iinf_size = (iinf.end - iinf.start) + infe_box.len();
    let new_meta_size = (meta.end - meta.start) + delta_meta;
    let new_mdat_size = (mdat.end - mdat.start) + exif_body_len;

    let mut out = Vec::with_capacity(output.len() + delta_meta + exif_body_len);
    // Everything before `meta` (e.g. `ftyp`).
    out.extend_from_slice(&output[..meta.start]);

    // Updated `meta` FullBox header.
    out.extend_from_slice(&(new_meta_size as u32).to_be_bytes());
    out.extend_from_slice(b"meta");
    out.extend_from_slice(&output[meta.payload_start..meta.payload_start + 4]);

    // Emit all child boxes inside `meta`, updating `iloc`, `iinf`, and `iref`.
    for child in &children {
        if child.start == iloc.start {
            out.extend_from_slice(&(new_iloc_size as u32).to_be_bytes());
            out.extend_from_slice(b"iloc");
            out.extend_from_slice(&output[iloc.payload_start..iloc.payload_start + 6]);
            out.extend_from_slice(&(iloc_count + 1).to_be_bytes());
            out.extend_from_slice(&new_iloc_items);
        } else if child.start == iinf.start {
            out.extend_from_slice(&(new_iinf_size as u32).to_be_bytes());
            out.extend_from_slice(b"iinf");
            out.extend_from_slice(&output[iinf.payload_start..iinf.payload_start + 4]);
            out.extend_from_slice(&(iinf_count + 1).to_be_bytes());
            out.extend_from_slice(&output[iinf.payload_start + 6..iinf.end]);
            out.extend_from_slice(&infe_box);
        } else if iref_opt.is_some_and(|r| r.start == child.start) {
            let new_iref_size = (child.end - child.start) + cdsc_box.len();
            out.extend_from_slice(&(new_iref_size as u32).to_be_bytes());
            out.extend_from_slice(b"iref");
            out.extend_from_slice(&output[child.payload_start..child.end]);
            out.extend_from_slice(&cdsc_box);
        } else {
            out.extend_from_slice(&output[child.start..child.end]);
        }
    }
    if iref_opt.is_none() {
        let new_iref_size = 12 + cdsc_box.len();
        out.extend_from_slice(&(new_iref_size as u32).to_be_bytes());
        out.extend_from_slice(b"iref");
        out.extend_from_slice(&[0u8; 4]); // version 0, flags 0
        out.extend_from_slice(&cdsc_box);
    }

    // Any top-level boxes between `meta` and `mdat` (none in standard avif-serialize output).
    out.extend_from_slice(&output[meta.end..mdat.start]);

    // Updated `mdat` with appended HEIF Exif item body.
    out.extend_from_slice(&(new_mdat_size as u32).to_be_bytes());
    out.extend_from_slice(b"mdat");
    out.extend_from_slice(&output[mdat.payload_start..mdat.end]);
    out.extend_from_slice(&0u32.to_be_bytes()); // exif_tiff_header_offset = 0
    out.extend_from_slice(exif_tiff);

    // Any trailing top-level boxes after `mdat`.
    out.extend_from_slice(&output[mdat.end..]);
    out
}

const JXL_CONTAINER_SIG: &[u8; 12] = b"\x00\x00\x00\x0cJXL \x0d\x0a\x87\x0a";
const JXL_FTYP_BOX: &[u8; 20] = b"\x00\x00\x00\x14ftypjxl \x00\x00\x00\x00jxl ";

fn extract_jxl_exif(data: &[u8]) -> Option<Vec<u8>> {
    if !data.starts_with(JXL_CONTAINER_SIG) {
        return None;
    }
    for b in iter_bmff_boxes(data, 0, data.len()) {
        if &b.fourcc == b"Exif" {
            let body = data.get(b.payload_start..b.end)?;
            return parse_heif_exif_body(body);
        }
    }
    None
}

fn inject_jxl_exif(output: Vec<u8>, exif_tiff: &[u8]) -> Vec<u8> {
    let exif_box_len = match exif_tiff.len().checked_add(12) {
        Some(n) if n <= u32::MAX as usize => n as u32,
        _ => return output,
    };

    if output.starts_with(JXL_CONTAINER_SIG) {
        let mut out = output;
        out.extend_from_slice(&exif_box_len.to_be_bytes());
        out.extend_from_slice(b"Exif");
        out.extend_from_slice(&0u32.to_be_bytes()); // exif_tiff_header_offset = 0
        out.extend_from_slice(exif_tiff);
        return out;
    }

    // Wrap raw codestream (from zune-jpegxl) in a valid ISO/IEC 18181-2 JXL container.
    let jxlc_len = match output.len().checked_add(8) {
        Some(n) if n <= u32::MAX as usize => n as u32,
        _ => return output,
    };
    let mut out = Vec::with_capacity(
        JXL_CONTAINER_SIG.len() + JXL_FTYP_BOX.len() + jxlc_len as usize + exif_box_len as usize,
    );
    out.extend_from_slice(JXL_CONTAINER_SIG);
    out.extend_from_slice(JXL_FTYP_BOX);
    out.extend_from_slice(&jxlc_len.to_be_bytes());
    out.extend_from_slice(b"jxlc");
    out.extend_from_slice(&output);
    out.extend_from_slice(&exif_box_len.to_be_bytes());
    out.extend_from_slice(b"Exif");
    out.extend_from_slice(&0u32.to_be_bytes());
    out.extend_from_slice(exif_tiff);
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

    #[test]
    fn roundtrips_exif_for_avif_and_alpha_avif() {
        let rgb = DynamicImage::ImageRgb8(RgbImage::new(16, 12));
        let rgba = DynamicImage::ImageRgba8(image::RgbaImage::from_pixel(
            16,
            12,
            image::Rgba([20, 120, 220, 180]),
        ));
        let mut tiff = minimal_tiff_with_orientation(6, true);
        normalize_exif_orientation(&mut tiff);

        for img in [rgb, rgba] {
            let encoded = crate::codec::encode_image(&img, ImageFormat::Avif, 65).unwrap();
            let with_exif = inject_exif(encoded, ImageFormat::Avif, &tiff);
            let extracted = extract_exif(&with_exif, ImageFormat::Avif).expect("AVIF exif roundtrip");
            assert_eq!(extracted, tiff);
            let decoded =
                crate::pipeline::decode_image_with_format(&with_exif, ImageFormat::Avif).unwrap();
            assert_eq!(decoded.width(), 16);
            assert_eq!(decoded.height(), 12);
        }
    }

    #[test]
    fn roundtrips_exif_for_jxl() {
        let img = DynamicImage::ImageRgb8(RgbImage::new(16, 12));
        let mut tiff = minimal_tiff_with_orientation(6, true);
        normalize_exif_orientation(&mut tiff);

        let encoded = crate::codec::encode_image(&img, ImageFormat::Jxl, 80).unwrap();
        let with_exif = inject_exif(encoded, ImageFormat::Jxl, &tiff);
        let extracted = extract_exif(&with_exif, ImageFormat::Jxl).expect("JXL exif roundtrip");
        assert_eq!(extracted, tiff);
        let decoded =
            crate::pipeline::decode_image_with_format(&with_exif, ImageFormat::Jxl).unwrap();
        assert_eq!(decoded.width(), 16);
        assert_eq!(decoded.height(), 12);
    }
}
