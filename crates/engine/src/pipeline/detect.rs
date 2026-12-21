use crate::types::ImageFormat;

pub fn detect_format(data: &[u8]) -> ImageFormat {
    if is_jxl(data) {
        return ImageFormat::Jxl;
    }
    if oxideav_avif::probe(data) {
        return ImageFormat::Avif;
    }
    if is_svg(data) {
        return ImageFormat::Svg;
    }
    image::guess_format(data)
        .map(ImageFormat::from)
        .unwrap_or(ImageFormat::Unknown)
}

pub(crate) fn is_jxl(data: &[u8]) -> bool {
    const CONTAINER_SIGNATURE: [u8; 12] = [
        0x00, 0x00, 0x00, 0x0C, b'J', b'X', b'L', b' ', 0x0D, 0x0A, 0x87, 0x0A,
    ];
    data.starts_with(&[0xFF, 0x0A]) || data.starts_with(&CONTAINER_SIGNATURE)
}

pub(crate) fn is_svg(data: &[u8]) -> bool {
    let trimmed = data
        .strip_prefix(&[0xEF, 0xBB, 0xBF])
        .unwrap_or(data)
        .trim_ascii_start();

    if trimmed.is_empty() || !trimmed.starts_with(b"<") {
        return false;
    }

    if let Some(rest) = trimmed.strip_prefix(b"<svg") {
        return rest
            .first()
            .is_some_and(|b| b.is_ascii_whitespace() || *b == b'>' || *b == b'/');
    }

    let starts_like_xml = trimmed.starts_with(b"<?xml")
        || trimmed.starts_with(b"<!--")
        || trimmed.starts_with(b"<!DOCTYPE svg")
        || trimmed.starts_with(b"<!doctype svg");

    if !starts_like_xml {
        return false;
    }

    let probe = &trimmed[..trimmed.len().min(4096)];
    probe.windows(4).enumerate().any(|(i, window)| {
        window == b"<svg"
            && probe
                .get(i + 4)
                .is_some_and(|b| b.is_ascii_whitespace() || *b == b'>' || *b == b'/')
    })
}
