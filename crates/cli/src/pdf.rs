use std::path::Path;

pub const DEFAULT_PDF_SCALE: f32 = 2.0; // 2x of 72 pt/in = 144 DPI
pub const MAX_PDF_SCALE: f32 = 20.0;

pub struct RenderedPage {
    pub width: u32,
    pub height: u32,
    pub rgba: Vec<u8>,
}

pub fn is_pdf_extension(path: &Path) -> bool {
    path.extension()
        .and_then(|e| e.to_str())
        .is_some_and(|e| e.eq_ignore_ascii_case("pdf"))
}

pub fn is_pdf_magic(data: &[u8]) -> bool {
    data.starts_with(b"%PDF-")
}

pub fn validate_pdf_scale(scale: f32) -> Result<f32, String> {
    if !scale.is_finite() || scale <= 0.0 {
        return Err("PDF scale factor must be a finite positive number".to_string());
    }
    if scale > MAX_PDF_SCALE {
        return Err(format!(
            "PDF scale factor ({}) exceeds maximum allowed limit ({})",
            scale, MAX_PDF_SCALE
        ));
    }
    Ok(scale)
}

/// Parses a 1-indexed page selection string such as `"all"`, `"1"`, `"1-3,5"`, `"2-"`, or `"-3"`.
/// Preserves requested order and removes duplicate page numbers.
pub fn parse_page_selection(spec: &str, total_pages: usize) -> Result<Vec<usize>, String> {
    if total_pages == 0 {
        return Err("PDF contains no pages".to_string());
    }

    let trimmed = spec.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("all") {
        return Ok((1..=total_pages).collect());
    }

    let mut pages = Vec::new();
    for raw_part in trimmed.split(',') {
        let part = raw_part.trim();
        if part.is_empty() {
            return Err(format!("Invalid empty entry in page selection '{}'", spec));
        }

        if let Some((start_str, end_str)) = part.split_once('-') {
            let start = if start_str.trim().is_empty() {
                1usize
            } else {
                start_str.trim().parse::<usize>().map_err(|_| {
                    format!("Invalid page number '{}' in '{}'", start_str.trim(), spec)
                })?
            };
            let end = if end_str.trim().is_empty() {
                total_pages
            } else {
                end_str.trim().parse::<usize>().map_err(|_| {
                    format!("Invalid page number '{}' in '{}'", end_str.trim(), spec)
                })?
            };

            if start == 0 || end == 0 {
                return Err("PDF page numbers are 1-indexed and must be >= 1".to_string());
            }
            if start > end {
                return Err(format!(
                    "Invalid page range '{}-{}': start exceeds end",
                    start, end
                ));
            }
            if end > total_pages {
                return Err(format!(
                    "Requested page {} exceeds document page count ({})",
                    end, total_pages
                ));
            }

            for p in start..=end {
                if !pages.contains(&p) {
                    pages.push(p);
                }
            }
        } else {
            let page = part
                .parse::<usize>()
                .map_err(|_| format!("Invalid page number '{}' in '{}'", part, spec))?;
            if page == 0 || page > total_pages {
                return Err(format!(
                    "Requested page {} is out of range (1..={})",
                    page, total_pages
                ));
            }
            if !pages.contains(&page) {
                pages.push(page);
            }
        }
    }

    if pages.is_empty() {
        return Err(format!("Page selection '{}' matched no pages", spec));
    }

    Ok(pages)
}

pub fn format_page_output_name(
    stem: &str,
    page: usize,
    total_pages: usize,
    extension: &str,
) -> String {
    let width = total_pages.to_string().len();
    format!("{stem}-page-{page:0width$}.{extension}")
}

#[cfg(target_os = "macos")]
mod backend {
    use super::RenderedPage;
    use morfpix_engine::{validate_dimensions, MAX_IMAGE_ALLOC, MAX_IMAGE_HEIGHT, MAX_IMAGE_WIDTH};
    use std::ffi::c_void;
    use std::os::unix::ffi::OsStrExt;
    use std::path::Path;

    type CFURLRef = *const c_void;
    type CGPDFDocumentRef = *const c_void;
    type CGPDFPageRef = *const c_void;
    type CGColorSpaceRef = *const c_void;
    type CGContextRef = *const c_void;

    const K_CG_PDF_MEDIA_BOX: i32 = 0;
    const K_CG_PDF_CROP_BOX: i32 = 1;
    // kCGImageAlphaPremultipliedLast (1) | kCGImageByteOrder32Big (4 << 12 = 0x4000)
    const K_CG_BITMAP_RGBA8: u32 = 1 | (4 << 12);

    #[repr(C)]
    #[derive(Clone, Copy, Debug)]
    struct CGPoint {
        x: f64,
        y: f64,
    }

    #[repr(C)]
    #[derive(Clone, Copy, Debug)]
    struct CGSize {
        width: f64,
        height: f64,
    }

    #[repr(C)]
    #[derive(Clone, Copy, Debug)]
    struct CGRect {
        origin: CGPoint,
        size: CGSize,
    }

    #[link(name = "CoreFoundation", kind = "framework")]
    extern "C" {
        fn CFURLCreateFromFileSystemRepresentation(
            allocator: *const c_void,
            buffer: *const u8,
            buf_len: isize,
            is_directory: bool,
        ) -> CFURLRef;
        fn CFRelease(cf: *const c_void);
    }

    #[link(name = "CoreGraphics", kind = "framework")]
    extern "C" {
        fn CGPDFDocumentCreateWithURL(url: CFURLRef) -> CGPDFDocumentRef;
        fn CGPDFDocumentRelease(document: CGPDFDocumentRef);
        fn CGPDFDocumentIsEncrypted(document: CGPDFDocumentRef) -> bool;
        fn CGPDFDocumentIsUnlocked(document: CGPDFDocumentRef) -> bool;
        fn CGPDFDocumentGetNumberOfPages(document: CGPDFDocumentRef) -> usize;
        fn CGPDFDocumentGetPage(document: CGPDFDocumentRef, page_number: usize) -> CGPDFPageRef;
        fn CGPDFPageGetBoxRect(page: CGPDFPageRef, box_type: i32) -> CGRect;
        fn CGPDFPageGetRotationAngle(page: CGPDFPageRef) -> i32;

        fn CGColorSpaceCreateDeviceRGB() -> CGColorSpaceRef;
        fn CGColorSpaceRelease(space: CGColorSpaceRef);

        fn CGBitmapContextCreate(
            data: *mut c_void,
            width: usize,
            height: usize,
            bits_per_component: usize,
            bytes_per_row: usize,
            space: CGColorSpaceRef,
            bitmap_info: u32,
        ) -> CGContextRef;
        fn CGContextRelease(c: CGContextRef);
        fn CGContextSetRGBFillColor(c: CGContextRef, r: f64, g: f64, b: f64, a: f64);
        fn CGContextFillRect(c: CGContextRef, rect: CGRect);
        fn CGContextTranslateCTM(c: CGContextRef, tx: f64, ty: f64);
        fn CGContextScaleCTM(c: CGContextRef, sx: f64, sy: f64);
        fn CGContextRotateCTM(c: CGContextRef, angle: f64);
        fn CGContextDrawPDFPage(c: CGContextRef, page: CGPDFPageRef);
    }

    struct PdfDoc(CGPDFDocumentRef);

    impl Drop for PdfDoc {
        fn drop(&mut self) {
            if !self.0.is_null() {
                unsafe { CGPDFDocumentRelease(self.0) };
            }
        }
    }

    struct ColorSpace(CGColorSpaceRef);

    impl Drop for ColorSpace {
        fn drop(&mut self) {
            if !self.0.is_null() {
                unsafe { CGColorSpaceRelease(self.0) };
            }
        }
    }

    struct BitmapCtx(CGContextRef);

    impl Drop for BitmapCtx {
        fn drop(&mut self) {
            if !self.0.is_null() {
                unsafe { CGContextRelease(self.0) };
            }
        }
    }

    fn open_document(path: &Path) -> Result<PdfDoc, String> {
        let bytes = path.as_os_str().as_bytes();
        if bytes.is_empty() {
            return Err("Empty PDF path".to_string());
        }

        let url = unsafe {
            CFURLCreateFromFileSystemRepresentation(
                std::ptr::null(),
                bytes.as_ptr(),
                bytes.len() as isize,
                false,
            )
        };
        if url.is_null() {
            return Err(format!("Failed to create URL for '{}'", path.display()));
        }

        let doc = unsafe { CGPDFDocumentCreateWithURL(url) };
        unsafe { CFRelease(url) };

        if doc.is_null() {
            return Err(format!("Failed to open PDF '{}'", path.display()));
        }

        let doc = PdfDoc(doc);
        if unsafe { CGPDFDocumentIsEncrypted(doc.0) && !CGPDFDocumentIsUnlocked(doc.0) } {
            return Err("Password-protected/encrypted PDFs are not supported".to_string());
        }

        Ok(doc)
    }

    pub fn page_count(path: &Path) -> Result<usize, String> {
        let doc = open_document(path)?;
        let count = unsafe { CGPDFDocumentGetNumberOfPages(doc.0) };
        if count == 0 {
            return Err(format!("PDF '{}' contains no pages", path.display()));
        }
        Ok(count)
    }

    pub fn render_page(
        path: &Path,
        page_number: usize,
        scale: f32,
        scale_max: bool,
        target_width: Option<u32>,
        target_height: Option<u32>,
    ) -> Result<RenderedPage, String> {
        let doc = open_document(path)?;
        let total = unsafe { CGPDFDocumentGetNumberOfPages(doc.0) };
        if page_number == 0 || page_number > total {
            return Err(format!(
                "PDF page {} is out of range (1..={})",
                page_number, total
            ));
        }

        let page = unsafe { CGPDFDocumentGetPage(doc.0, page_number) };
        if page.is_null() {
            return Err(format!("Failed to load PDF page {}", page_number));
        }

        let mut box_rect = unsafe { CGPDFPageGetBoxRect(page, K_CG_PDF_CROP_BOX) };
        if !box_rect.size.width.is_finite()
            || !box_rect.size.height.is_finite()
            || box_rect.size.width <= 0.0
            || box_rect.size.height <= 0.0
        {
            box_rect = unsafe { CGPDFPageGetBoxRect(page, K_CG_PDF_MEDIA_BOX) };
        }
        if !box_rect.size.width.is_finite()
            || !box_rect.size.height.is_finite()
            || box_rect.size.width <= 0.0
            || box_rect.size.height <= 0.0
        {
            return Err(format!(
                "PDF page {} has invalid or zero dimensions",
                page_number
            ));
        }

        let angle = unsafe { CGPDFPageGetRotationAngle(page) }.rem_euclid(360);
        let (logical_w, logical_h) = if angle == 90 || angle == 270 {
            (box_rect.size.height, box_rect.size.width)
        } else {
            (box_rect.size.width, box_rect.size.height)
        };

        let (pixel_w, pixel_h) = if target_width.is_some() || target_height.is_some() {
            let orig_w = logical_w.ceil().max(1.0) as u32;
            let orig_h = logical_h.ceil().max(1.0) as u32;
            morfpix_engine::calculate_resize_dimensions(
                orig_w,
                orig_h,
                target_width,
                target_height,
            )?
        } else if scale_max {
            morfpix_engine::calculate_max_scale_dimensions(
                logical_w,
                logical_h,
                super::MAX_PDF_SCALE as f64,
            )?
        } else {
            let valid_scale = super::validate_pdf_scale(scale)? as f64;
            let w = (logical_w * valid_scale)
                .round()
                .clamp(1.0, (MAX_IMAGE_WIDTH as f64) + 1.0) as u32;
            let h = (logical_h * valid_scale)
                .round()
                .clamp(1.0, (MAX_IMAGE_HEIGHT as f64) + 1.0) as u32;
            validate_dimensions(w, h)?;
            (w, h)
        };

        let bytes_per_row = (pixel_w as usize)
            .checked_mul(4)
            .ok_or_else(|| "PDF render buffer overflow".to_string())?;
        let total_bytes = bytes_per_row
            .checked_mul(pixel_h as usize)
            .ok_or_else(|| "PDF render buffer overflow".to_string())?;
        if (total_bytes as u64) > MAX_IMAGE_ALLOC {
            return Err(format!(
                "PDF page render buffer ({} bytes) exceeds maximum allowed allocation ({} bytes)",
                total_bytes, MAX_IMAGE_ALLOC
            ));
        }

        let mut rgba = vec![0u8; total_bytes];
        let cs = ColorSpace(unsafe { CGColorSpaceCreateDeviceRGB() });
        if cs.0.is_null() {
            return Err("Failed to create CoreGraphics RGB color space".to_string());
        }

        let ctx = BitmapCtx(unsafe {
            CGBitmapContextCreate(
                rgba.as_mut_ptr() as *mut c_void,
                pixel_w as usize,
                pixel_h as usize,
                8,
                bytes_per_row,
                cs.0,
                K_CG_BITMAP_RGBA8,
            )
        });
        if ctx.0.is_null() {
            return Err("Failed to create CoreGraphics bitmap context".to_string());
        }

        unsafe {
            // Paint an opaque white page background so text and transparent PDF layers
            // render predictably across all output formats (including JPEG/BMP).
            CGContextSetRGBFillColor(ctx.0, 1.0, 1.0, 1.0, 1.0);
            CGContextFillRect(
                ctx.0,
                CGRect {
                    origin: CGPoint { x: 0.0, y: 0.0 },
                    size: CGSize {
                        width: pixel_w as f64,
                        height: pixel_h as f64,
                    },
                },
            );

            let scale_x = pixel_w as f64 / logical_w;
            let scale_y = pixel_h as f64 / logical_h;
            CGContextScaleCTM(ctx.0, scale_x, scale_y);

            match angle {
                90 => {
                    // PDF /Rotate 90 means clockwise by 90°; CG's +Y is up so CW is -π/2.
                    CGContextTranslateCTM(ctx.0, 0.0, logical_h);
                    CGContextRotateCTM(ctx.0, -std::f64::consts::FRAC_PI_2);
                }
                180 => {
                    CGContextTranslateCTM(ctx.0, logical_w, logical_h);
                    CGContextRotateCTM(ctx.0, std::f64::consts::PI);
                }
                270 => {
                    // PDF /Rotate 270 means counter-clockwise by 90° (+π/2).
                    CGContextTranslateCTM(ctx.0, logical_w, 0.0);
                    CGContextRotateCTM(ctx.0, std::f64::consts::FRAC_PI_2);
                }
                _ => {}
            }

            CGContextTranslateCTM(ctx.0, -box_rect.origin.x, -box_rect.origin.y);
            CGContextDrawPDFPage(ctx.0, page);
        }

        Ok(RenderedPage {
            width: pixel_w,
            height: pixel_h,
            rgba,
        })
    }
}

#[cfg(not(target_os = "macos"))]
mod backend {
    use super::RenderedPage;
    use morfpix_engine::{decode_image, validate_dimensions};
    use std::path::Path;
    use std::process::Command;

    pub fn page_count(path: &Path) -> Result<usize, String> {
        let output = Command::new("pdfinfo")
            .arg(path)
            .output()
            .map_err(|_| {
                "Native PDF rendering is currently supported on macOS via CoreGraphics. Install poppler-utils (pdfinfo/pdftoppm) on this platform to convert PDFs.".to_string()
            })?;
        if !output.status.success() {
            return Err(format!(
                "pdfinfo failed: {}",
                String::from_utf8_lossy(&output.stderr).trim()
            ));
        }
        let stdout = String::from_utf8_lossy(&output.stdout);
        for line in stdout.lines() {
            if let Some(rest) = line.strip_prefix("Pages:") {
                let count = rest
                    .trim()
                    .parse::<usize>()
                    .map_err(|_| "Failed to parse page count from pdfinfo".to_string())?;
                if count == 0 {
                    return Err(format!("PDF '{}' contains no pages", path.display()));
                }
                return Ok(count);
            }
        }
        Err("Could not determine PDF page count from pdfinfo".to_string())
    }

    pub fn render_page(
        path: &Path,
        page_number: usize,
        scale: f32,
        scale_max: bool,
        target_width: Option<u32>,
        target_height: Option<u32>,
    ) -> Result<RenderedPage, String> {
        let valid_scale = if scale_max {
            super::MAX_PDF_SCALE
        } else {
            super::validate_pdf_scale(scale)?
        };
        let dpi = (72.0 * valid_scale).round().max(1.0) as u32;

        let mut cmd = Command::new("pdftoppm");
        cmd.arg("-png")
            .arg("-r")
            .arg(dpi.to_string())
            .arg("-f")
            .arg(page_number.to_string())
            .arg("-l")
            .arg(page_number.to_string())
            .arg("-singlefile");

        if let Some(w) = target_width {
            if target_height.is_none() {
                cmd.arg("-scale-to-x")
                    .arg(w.to_string())
                    .arg("-scale-to-y")
                    .arg("-1");
            }
        } else if let Some(h) = target_height {
            cmd.arg("-scale-to-x")
                .arg("-1")
                .arg("-scale-to-y")
                .arg(h.to_string());
        }

        let output = cmd
            .arg(path)
            .arg("-")
            .output()
            .map_err(|_| {
                "Native PDF rendering is currently supported on macOS via CoreGraphics. Install poppler-utils (pdftoppm) on this platform to convert PDFs.".to_string()
            })?;
        if !output.status.success() {
            return Err(format!(
                "pdftoppm failed: {}",
                String::from_utf8_lossy(&output.stderr).trim()
            ));
        }

        let img = decode_image(&output.stdout)?;
        let rgba = img.to_rgba8();
        let (width, height) = rgba.dimensions();
        validate_dimensions(width, height)?;
        Ok(RenderedPage {
            width,
            height,
            rgba: rgba.into_raw(),
        })
    }
}

pub use backend::{page_count, render_page};

#[cfg(test)]
mod tests {
    use super::*;

    /// Builds a minimal valid 2-page PDF in memory (page 1: red rect, page 2: blue rect).
    pub(crate) fn build_sample_two_page_pdf() -> Vec<u8> {
        let mut pdf = Vec::new();
        let mut offsets = vec![0usize];

        pdf.extend_from_slice(b"%PDF-1.4\n");

        let objects: Vec<Vec<u8>> = vec![
            b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n".to_vec(),
            b"2 0 obj\n<< /Type /Pages /Kids [3 0 R 5 0 R] /Count 2 >>\nendobj\n".to_vec(),
            b"3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 50] /Contents 4 0 R >>\nendobj\n".to_vec(),
            {
                let stream = b"1 0 0 rg 10 10 80 30 re f\n";
                let mut o = format!("4 0 obj\n<< /Length {} >>\nstream\n", stream.len()).into_bytes();
                o.extend_from_slice(stream);
                o.extend_from_slice(b"endstream\nendobj\n");
                o
            },
            b"5 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 60 80] /Contents 6 0 R >>\nendobj\n".to_vec(),
            {
                let stream = b"0 0 1 rg 5 5 50 70 re f\n";
                let mut o = format!("6 0 obj\n<< /Length {} >>\nstream\n", stream.len()).into_bytes();
                o.extend_from_slice(stream);
                o.extend_from_slice(b"endstream\nendobj\n");
                o
            },
        ];

        for obj in objects {
            offsets.push(pdf.len());
            pdf.extend_from_slice(&obj);
        }

        let xref_offset = pdf.len();
        pdf.extend_from_slice(format!("xref\n0 {}\n", offsets.len()).as_bytes());
        pdf.extend_from_slice(b"0000000000 65535 f \n");
        for off in offsets.iter().skip(1) {
            pdf.extend_from_slice(format!("{:010} 00000 n \n", off).as_bytes());
        }
        pdf.extend_from_slice(
            format!(
                "trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{}\n%%EOF\n",
                offsets.len(),
                xref_offset
            )
            .as_bytes(),
        );
        pdf
    }

    #[test]
    fn parses_page_selection_variants() {
        assert_eq!(parse_page_selection("all", 5).unwrap(), vec![1, 2, 3, 4, 5]);
        assert_eq!(parse_page_selection("", 3).unwrap(), vec![1, 2, 3]);
        assert_eq!(parse_page_selection("2", 5).unwrap(), vec![2]);
        assert_eq!(
            parse_page_selection("1-3,5,2", 5).unwrap(),
            vec![1, 2, 3, 5]
        );
        assert_eq!(parse_page_selection("-2", 5).unwrap(), vec![1, 2]);
        assert_eq!(parse_page_selection("4-", 5).unwrap(), vec![4, 5]);

        assert!(parse_page_selection("0", 5).is_err());
        assert!(parse_page_selection("6", 5).is_err());
        assert!(parse_page_selection("4-2", 5).is_err());
        assert!(parse_page_selection("abc", 5).is_err());
        assert!(parse_page_selection("1,,2", 5).is_err());
        assert!(parse_page_selection("all", 0).is_err());
    }

    #[test]
    fn formats_zero_padded_page_names() {
        assert_eq!(
            format_page_output_name("doc", 1, 5, "png"),
            "doc-page-1.png"
        );
        assert_eq!(
            format_page_output_name("doc", 2, 12, "webp"),
            "doc-page-02.webp"
        );
        assert_eq!(
            format_page_output_name("doc", 7, 120, "jpg"),
            "doc-page-007.jpg"
        );
    }

    #[test]
    fn detects_pdf_magic_and_extension() {
        assert!(is_pdf_extension(Path::new("report.PDF")));
        assert!(!is_pdf_extension(Path::new("report.png")));
        assert!(is_pdf_magic(b"%PDF-1.7\n"));
        assert!(!is_pdf_magic(b"\x89PNG"));
    }

    #[cfg(target_os = "macos")]
    #[test]
    fn renders_sample_two_page_pdf_with_coregraphics() {
        let dir = std::env::temp_dir().join("morfpix_pdf_unit_test");
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();

        let pdf_path = dir.join("sample.pdf");
        std::fs::write(&pdf_path, build_sample_two_page_pdf()).unwrap();

        assert_eq!(page_count(&pdf_path).unwrap(), 2);

        // Page 1: 100x50 pt at 2x scale -> 200x100 px with red center and white corner
        let p1 = render_page(&pdf_path, 1, 2.0, false, None, None).unwrap();
        assert_eq!((p1.width, p1.height), (200, 100));
        let center_idx = ((50 * p1.width + 100) * 4) as usize;
        assert!(p1.rgba[center_idx] > 230 && p1.rgba[center_idx + 1] < 20);
        let corner_idx = 0;
        assert!(p1.rgba[corner_idx] > 240 && p1.rgba[corner_idx + 1] > 240);

        // Page 2: 60x80 pt resized directly to width 120 -> 120x160 px with blue center
        let p2 = render_page(&pdf_path, 2, 1.0, false, Some(120), None).unwrap();
        assert_eq!((p2.width, p2.height), (120, 160));
        let center2 = ((80 * p2.width + 60) * 4) as usize;
        assert!(p2.rgba[center2 + 2] > 230 && p2.rgba[center2] < 20);

        // Page 1 at max scale: capped by MAX_PDF_SCALE (20x -> 2000x1000)
        let p1_max = render_page(&pdf_path, 1, 1.0, true, None, None).unwrap();
        assert_eq!((p1_max.width, p1_max.height), (2000, 1000));

        assert!(render_page(&pdf_path, 0, 1.0, false, None, None).is_err());
        assert!(render_page(&pdf_path, 3, 1.0, false, None, None).is_err());

        let _ = std::fs::remove_dir_all(&dir);
    }
}
