use std::path::Path;

pub const DEFAULT_PDF_SCALE: f32 = 2.0; // 2x of 72 pt/in = 144 DPI
pub const MAX_PDF_SCALE: f32 = 20.0;
const PDF_MAGIC_PROBE_BYTES: usize = 1024;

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

/// Checks for the `%PDF-` signature within the first 1,024 bytes per the PDF specification.
pub fn is_pdf_magic(data: &[u8]) -> bool {
    let probe = &data[..data.len().min(PDF_MAGIC_PROBE_BYTES)];
    probe.windows(5).any(|w| w == b"%PDF-")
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
            let start_trimmed = start_str.trim();
            let end_trimmed = end_str.trim();
            if start_trimmed.is_empty() && end_trimmed.is_empty() {
                return Err(format!(
                    "Invalid page range '{}' in '{}'; use 'all' for every page",
                    part, spec
                ));
            }

            let start = if start_trimmed.is_empty() {
                1usize
            } else {
                start_trimmed
                    .parse::<usize>()
                    .map_err(|_| format!("Invalid page number '{}' in '{}'", start_trimmed, spec))?
            };
            let end = if end_trimmed.is_empty() {
                total_pages
            } else {
                end_trimmed
                    .parse::<usize>()
                    .map_err(|_| format!("Invalid page number '{}' in '{}'", end_trimmed, spec))?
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

/// Computes target `(pixel_w, pixel_h)` for a PDF page given its logical `(width, height)` in points.
pub fn compute_pdf_pixel_dimensions(
    logical_w: f64,
    logical_h: f64,
    scale: f32,
    scale_max: bool,
    target_width: Option<u32>,
    target_height: Option<u32>,
) -> Result<(u32, u32), String> {
    use morfpix_engine::{
        calculate_max_scale_dimensions, calculate_resize_dimensions, validate_dimensions,
        MAX_IMAGE_ALLOC, MAX_IMAGE_HEIGHT, MAX_IMAGE_WIDTH,
    };

    if !logical_w.is_finite() || !logical_h.is_finite() || logical_w <= 0.0 || logical_h <= 0.0 {
        return Err("PDF page has invalid or zero dimensions".to_string());
    }

    let (pixel_w, pixel_h) = if target_width.is_some() || target_height.is_some() {
        let orig_w = logical_w.ceil().max(1.0) as u32;
        let orig_h = logical_h.ceil().max(1.0) as u32;
        calculate_resize_dimensions(orig_w, orig_h, target_width, target_height)?
    } else if scale_max {
        calculate_max_scale_dimensions(logical_w, logical_h, MAX_PDF_SCALE as f64)?
    } else {
        let valid_scale = validate_pdf_scale(scale)? as f64;
        let w = (logical_w * valid_scale)
            .round()
            .clamp(1.0, (MAX_IMAGE_WIDTH as f64) + 1.0) as u32;
        let h = (logical_h * valid_scale)
            .round()
            .clamp(1.0, (MAX_IMAGE_HEIGHT as f64) + 1.0) as u32;
        validate_dimensions(w, h)?;
        (w, h)
    };

    let bytes = (pixel_w as u64)
        .saturating_mul(pixel_h as u64)
        .saturating_mul(4);
    if bytes > MAX_IMAGE_ALLOC {
        return Err(format!(
            "PDF page render buffer ({} bytes) exceeds maximum allowed allocation ({} bytes)",
            bytes, MAX_IMAGE_ALLOC
        ));
    }

    Ok((pixel_w, pixel_h))
}

#[cfg(any(not(target_os = "macos"), test))]
pub(crate) fn parse_pdfinfo_page_size(stdout: &str) -> Option<(f64, f64)> {
    for line in stdout.lines() {
        if let Some(rest) = line.strip_prefix("Page size:") {
            let mut parts = rest.split_whitespace();
            let w: f64 = parts.next()?.parse().ok()?;
            let x = parts.next()?;
            if x != "x" {
                return None;
            }
            let h: f64 = parts.next()?.parse().ok()?;
            if w.is_finite() && h.is_finite() && w > 0.0 && h > 0.0 {
                return Some((w, h));
            }
        }
    }
    None
}

#[cfg(target_os = "macos")]
mod backend {
    use super::{compute_pdf_pixel_dimensions, RenderedPage};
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
    #[derive(Clone, Copy, Debug, PartialEq)]
    pub(super) struct CGPoint {
        pub(super) x: f64,
        pub(super) y: f64,
    }

    #[repr(C)]
    #[derive(Clone, Copy, Debug, PartialEq)]
    pub(super) struct CGSize {
        pub(super) width: f64,
        pub(super) height: f64,
    }

    #[repr(C)]
    #[derive(Clone, Copy, Debug, PartialEq)]
    pub(super) struct CGRect {
        pub(super) origin: CGPoint,
        pub(super) size: CGSize,
    }

    pub(super) fn standardize_rect(rect: CGRect) -> CGRect {
        let (x, width) = if rect.size.width < 0.0 {
            (rect.origin.x + rect.size.width, -rect.size.width)
        } else {
            (rect.origin.x, rect.size.width)
        };
        let (y, height) = if rect.size.height < 0.0 {
            (rect.origin.y + rect.size.height, -rect.size.height)
        } else {
            (rect.origin.y, rect.size.height)
        };
        CGRect {
            origin: CGPoint { x, y },
            size: CGSize { width, height },
        }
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

    /// Reusable handle around an open CoreGraphics PDF document so multi-page
    /// conversions parse the document once instead of once per page.
    pub struct PdfDocument {
        doc: CGPDFDocumentRef,
        total_pages: usize,
    }

    // CoreGraphics documents are read sequentially per PdfDocument owner; each
    // worker opens its own handle when batching across threads.
    unsafe impl Send for PdfDocument {}

    impl Drop for PdfDocument {
        fn drop(&mut self) {
            if !self.doc.is_null() {
                unsafe { CGPDFDocumentRelease(self.doc) };
            }
        }
    }

    impl PdfDocument {
        pub fn open(path: &Path) -> Result<Self, String> {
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

            let handle = Self {
                doc,
                total_pages: 0,
            };
            if unsafe {
                CGPDFDocumentIsEncrypted(handle.doc) && !CGPDFDocumentIsUnlocked(handle.doc)
            } {
                return Err("Password-protected/encrypted PDFs are not supported".to_string());
            }

            let count = unsafe { CGPDFDocumentGetNumberOfPages(handle.doc) };
            if count == 0 {
                return Err(format!("PDF '{}' contains no pages", path.display()));
            }

            let transferred = handle.doc;
            std::mem::forget(handle);
            Ok(Self {
                doc: transferred,
                total_pages: count,
            })
        }

        pub fn page_count(&self) -> usize {
            self.total_pages
        }

        fn page_geometry(
            &self,
            page_number: usize,
        ) -> Result<(CGPDFPageRef, CGRect, i32, f64, f64), String> {
            if page_number == 0 || page_number > self.total_pages {
                return Err(format!(
                    "PDF page {} is out of range (1..={})",
                    page_number, self.total_pages
                ));
            }

            let page = unsafe { CGPDFDocumentGetPage(self.doc, page_number) };
            if page.is_null() {
                return Err(format!("Failed to load PDF page {}", page_number));
            }

            let mut box_rect =
                standardize_rect(unsafe { CGPDFPageGetBoxRect(page, K_CG_PDF_CROP_BOX) });
            if !box_rect.size.width.is_finite()
                || !box_rect.size.height.is_finite()
                || box_rect.size.width <= 0.0
                || box_rect.size.height <= 0.0
            {
                box_rect =
                    standardize_rect(unsafe { CGPDFPageGetBoxRect(page, K_CG_PDF_MEDIA_BOX) });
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

            Ok((page, box_rect, angle, logical_w, logical_h))
        }

        pub fn estimate_page_memory(
            &self,
            page_number: usize,
            scale: f32,
            scale_max: bool,
            target_width: Option<u32>,
            target_height: Option<u32>,
            file_size: usize,
        ) -> Result<usize, String> {
            let (_, _, _, logical_w, logical_h) = self.page_geometry(page_number)?;
            let (pixel_w, pixel_h) = compute_pdf_pixel_dimensions(
                logical_w,
                logical_h,
                scale,
                scale_max,
                target_width,
                target_height,
            )?;
            let pixels = (pixel_w as usize).saturating_mul(pixel_h as usize);
            // RGBA8 raster buffer + codec working headroom (16 bytes/px matches engine estimate).
            Ok(file_size.saturating_add(pixels.saturating_mul(16)))
        }

        pub fn render_page(
            &self,
            page_number: usize,
            scale: f32,
            scale_max: bool,
            target_width: Option<u32>,
            target_height: Option<u32>,
        ) -> Result<RenderedPage, String> {
            let (page, box_rect, angle, logical_w, logical_h) = self.page_geometry(page_number)?;
            let (pixel_w, pixel_h) = compute_pdf_pixel_dimensions(
                logical_w,
                logical_h,
                scale,
                scale_max,
                target_width,
                target_height,
            )?;

            let bytes_per_row = (pixel_w as usize)
                .checked_mul(4)
                .ok_or_else(|| "PDF render buffer overflow".to_string())?;
            let total_bytes = bytes_per_row
                .checked_mul(pixel_h as usize)
                .ok_or_else(|| "PDF render buffer overflow".to_string())?;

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

    #[cfg(test)]
    pub(super) fn test_standardize_rect(rect: CGRect) -> CGRect {
        standardize_rect(rect)
    }
}

#[cfg(not(target_os = "macos"))]
mod backend {
    use super::{compute_pdf_pixel_dimensions, parse_pdfinfo_page_size, RenderedPage};
    use morfpix_engine::{decode_image, validate_dimensions};
    use std::path::{Path, PathBuf};
    use std::process::Command;

    pub struct PdfDocument {
        path: PathBuf,
        total_pages: usize,
    }

    fn query_pdfinfo(path: &Path, page_number: Option<usize>) -> Result<String, String> {
        let mut cmd = Command::new("pdfinfo");
        if let Some(p) = page_number {
            cmd.arg("-f")
                .arg(p.to_string())
                .arg("-l")
                .arg(p.to_string());
        }
        let output = cmd.arg(path).output().map_err(|_| {
            "Native PDF rendering is currently supported on macOS via CoreGraphics. Install poppler-utils (pdfinfo/pdftoppm) on this platform to convert PDFs.".to_string()
        })?;
        if !output.status.success() {
            return Err(format!(
                "pdfinfo failed: {}",
                String::from_utf8_lossy(&output.stderr).trim()
            ));
        }
        Ok(String::from_utf8_lossy(&output.stdout).into_owned())
    }

    impl PdfDocument {
        pub fn open(path: &Path) -> Result<Self, String> {
            let stdout = query_pdfinfo(path, None)?;
            for line in stdout.lines() {
                if let Some(rest) = line.strip_prefix("Pages:") {
                    let count = rest
                        .trim()
                        .parse::<usize>()
                        .map_err(|_| "Failed to parse page count from pdfinfo".to_string())?;
                    if count == 0 {
                        return Err(format!("PDF '{}' contains no pages", path.display()));
                    }
                    return Ok(Self {
                        path: path.to_path_buf(),
                        total_pages: count,
                    });
                }
            }
            Err("Could not determine PDF page count from pdfinfo".to_string())
        }

        pub fn page_count(&self) -> usize {
            self.total_pages
        }

        fn target_pixel_dimensions(
            &self,
            page_number: usize,
            scale: f32,
            scale_max: bool,
            target_width: Option<u32>,
            target_height: Option<u32>,
        ) -> Result<(u32, u32), String> {
            if page_number == 0 || page_number > self.total_pages {
                return Err(format!(
                    "PDF page {} is out of range (1..={})",
                    page_number, self.total_pages
                ));
            }
            let info = query_pdfinfo(&self.path, Some(page_number))?;
            let (logical_w, logical_h) = parse_pdfinfo_page_size(&info).ok_or_else(|| {
                format!("Could not determine page size for PDF page {}", page_number)
            })?;
            compute_pdf_pixel_dimensions(
                logical_w,
                logical_h,
                scale,
                scale_max,
                target_width,
                target_height,
            )
        }

        pub fn estimate_page_memory(
            &self,
            page_number: usize,
            scale: f32,
            scale_max: bool,
            target_width: Option<u32>,
            target_height: Option<u32>,
            file_size: usize,
        ) -> Result<usize, String> {
            let (pixel_w, pixel_h) = self.target_pixel_dimensions(
                page_number,
                scale,
                scale_max,
                target_width,
                target_height,
            )?;
            let pixels = (pixel_w as usize).saturating_mul(pixel_h as usize);
            Ok(file_size.saturating_add(pixels.saturating_mul(16)))
        }

        pub fn render_page(
            &self,
            page_number: usize,
            scale: f32,
            scale_max: bool,
            target_width: Option<u32>,
            target_height: Option<u32>,
        ) -> Result<RenderedPage, String> {
            let (pixel_w, pixel_h) = self.target_pixel_dimensions(
                page_number,
                scale,
                scale_max,
                target_width,
                target_height,
            )?;

            // Use exact computed pixel dimensions (respecting both bounding-box resize
            // and --scale max memory/dimension caps) when invoking pdftoppm.
            let output = Command::new("pdftoppm")
                .arg("-png")
                .arg("-f")
                .arg(page_number.to_string())
                .arg("-l")
                .arg(page_number.to_string())
                .arg("-singlefile")
                .arg("-scale-to-x")
                .arg(pixel_w.to_string())
                .arg("-scale-to-y")
                .arg(pixel_h.to_string())
                .arg(&self.path)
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
}

pub use backend::PdfDocument;

#[cfg(test)]
mod tests {
    use super::*;

    fn build_pdf_from_objects(objects: Vec<Vec<u8>>) -> Vec<u8> {
        let mut pdf = Vec::new();
        let mut offsets = vec![0usize];
        pdf.extend_from_slice(b"%PDF-1.4\n");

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

    /// Builds a minimal valid 2-page PDF in memory (page 1: red rect, page 2: blue rect).
    pub(crate) fn build_sample_two_page_pdf() -> Vec<u8> {
        build_pdf_from_objects(vec![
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
        ])
    }

    #[test]
    fn parses_page_selection_variants_and_rejects_bare_dash() {
        assert_eq!(parse_page_selection("all", 5).unwrap(), vec![1, 2, 3, 4, 5]);
        assert_eq!(parse_page_selection("", 3).unwrap(), vec![1, 2, 3]);
        assert_eq!(parse_page_selection("2", 5).unwrap(), vec![2]);
        assert_eq!(
            parse_page_selection("1-3,5,2", 5).unwrap(),
            vec![1, 2, 3, 5]
        );
        assert_eq!(parse_page_selection("-2", 5).unwrap(), vec![1, 2]);
        assert_eq!(parse_page_selection("4-", 5).unwrap(), vec![4, 5]);

        // Regression (Bug 7): bare "-" must be rejected, not treated as "all"
        assert!(parse_page_selection("-", 5).is_err());
        assert!(parse_page_selection(" - ", 5).is_err());
        assert!(parse_page_selection("1,-,3", 5).is_err());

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
    fn detects_pdf_magic_within_preamble_limit() {
        assert!(is_pdf_extension(Path::new("report.PDF")));
        assert!(!is_pdf_extension(Path::new("report.png")));
        assert!(is_pdf_magic(b"%PDF-1.7\n"));
        assert!(!is_pdf_magic(b"\x89PNG"));

        // Regression (Bug 9): %PDF- within first 1,024 bytes is valid; beyond 1,024 bytes is not
        let mut preamble = vec![b' '; 100];
        preamble.extend_from_slice(b"%PDF-1.5\n");
        assert!(is_pdf_magic(&preamble));

        let mut too_late = vec![b' '; 1024];
        too_late.extend_from_slice(b"%PDF-1.5\n");
        assert!(!is_pdf_magic(&too_late));
    }

    #[test]
    fn parses_pdfinfo_page_size_and_computes_bounded_dimensions() {
        // Regression (Bug 2): bounding-box resize and --scale max stay strictly bounded
        let info = "Title: Test\nPages: 2\nPage size:      612 x 792 pts (letter)\n";
        assert_eq!(parse_pdfinfo_page_size(info), Some((612.0, 792.0)));
        assert_eq!(parse_pdfinfo_page_size("Pages: 1\n"), None);

        // Bounding-box fit preserves aspect ratio (612x792 into 300x300 -> 232x300)
        assert_eq!(
            compute_pdf_pixel_dimensions(612.0, 792.0, 2.0, false, Some(300), Some(300)).unwrap(),
            (232, 300)
        );
        // --scale max on US Letter caps strictly within MAX_IMAGE_ALLOC (256 MiB RGBA8)
        let (mw, mh) = compute_pdf_pixel_dimensions(612.0, 792.0, 2.0, true, None, None).unwrap();
        assert!((mw as u64) * (mh as u64) * 4 <= morfpix_engine::MAX_IMAGE_ALLOC);
    }

    #[cfg(target_os = "macos")]
    #[test]
    fn standardizes_negative_pdf_box_rects() {
        // Regression (Bug 8)
        let raw = backend::CGRect {
            origin: backend::CGPoint { x: 100.0, y: 80.0 },
            size: backend::CGSize {
                width: -100.0,
                height: -60.0,
            },
        };
        let norm = backend::test_standardize_rect(raw);
        assert_eq!(norm.origin.x, 0.0);
        assert_eq!(norm.origin.y, 20.0);
        assert_eq!(norm.size.width, 100.0);
        assert_eq!(norm.size.height, 60.0);
    }

    #[cfg(target_os = "macos")]
    #[test]
    fn renders_sample_two_page_pdf_and_handles_rotation_and_inverted_box() {
        let dir = std::env::temp_dir().join("morfpix_pdf_unit_test");
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();

        let pdf_path = dir.join("sample.pdf");
        std::fs::write(&pdf_path, build_sample_two_page_pdf()).unwrap();

        // Regression (Bug 6): single open handle reused across pages
        let doc = PdfDocument::open(&pdf_path).unwrap();
        assert_eq!(doc.page_count(), 2);

        let p1 = doc.render_page(1, 2.0, false, None, None).unwrap();
        assert_eq!((p1.width, p1.height), (200, 100));
        let center_idx = ((50 * p1.width + 100) * 4) as usize;
        assert!(p1.rgba[center_idx] > 230 && p1.rgba[center_idx + 1] < 20);
        assert!(p1.rgba[0] > 240 && p1.rgba[1] > 240);

        let p2 = doc.render_page(2, 1.0, false, Some(120), None).unwrap();
        assert_eq!((p2.width, p2.height), (120, 160));
        let center2 = ((80 * p2.width + 60) * 4) as usize;
        assert!(p2.rgba[center2 + 2] > 230 && p2.rgba[center2] < 20);

        let p1_max = doc.render_page(1, 1.0, true, None, None).unwrap();
        assert_eq!((p1_max.width, p1_max.height), (2000, 1000));

        assert!(doc.render_page(0, 1.0, false, None, None).is_err());
        assert!(doc.render_page(3, 1.0, false, None, None).is_err());

        // Rotated 90° page with inverted MediaBox [100 50 0 0] -> logical 50x100 px
        // Red rect drawn in PDF left half (x: 0..50, y: 0..50) rotates CW 90° to TOP half.
        let rotated_pdf = build_pdf_from_objects(vec![
            b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n".to_vec(),
            b"2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n".to_vec(),
            b"3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [100 50 0 0] /Rotate 90 /Contents 4 0 R >>\nendobj\n".to_vec(),
            {
                let stream = b"1 0 0 rg 0 0 50 50 re f\n";
                let mut o = format!("4 0 obj\n<< /Length {} >>\nstream\n", stream.len()).into_bytes();
                o.extend_from_slice(stream);
                o.extend_from_slice(b"endstream\nendobj\n");
                o
            },
        ]);
        let rot_path = dir.join("rotated.pdf");
        std::fs::write(&rot_path, rotated_pdf).unwrap();
        let rot_doc = PdfDocument::open(&rot_path).unwrap();
        let rp = rot_doc.render_page(1, 1.0, false, None, None).unwrap();
        assert_eq!((rp.width, rp.height), (50, 100));
        // Top half (row 20, col 25) should be red; bottom half (row 80, col 25) should be white.
        let top_idx = ((20 * rp.width + 25) * 4) as usize;
        let bot_idx = ((80 * rp.width + 25) * 4) as usize;
        assert!(rp.rgba[top_idx] > 230 && rp.rgba[top_idx + 1] < 20);
        assert!(rp.rgba[bot_idx] > 230 && rp.rgba[bot_idx + 1] > 230);

        let _ = std::fs::remove_dir_all(&dir);
    }
}
