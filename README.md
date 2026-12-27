<div align="center">

# morfpix

A small command-line image compression and format conversion tool written in Rust.

**Repository:** [https://github.com/sampadmahanty/morfpix](https://github.com/sampadmahanty/morfpix)

</div>

## Scope

- Compress and convert images between JPEG, PNG, WebP, GIF, BMP, AVIF, and JPEG XL (JXL).
- Rasterize SVG, SVGZ, and PDF inputs to any supported raster format (defaults to PNG when `--format` is omitted).
- Process a single file or a directory of images (batch mode).
- Modular design with core image processing logic isolated in `crates/engine`.

## Installation

Pre-compiled standalone binaries are available for **macOS (Apple Silicon)** and **Windows** on the [Releases](https://github.com/sampadmahanty/morfpix/releases) page. No Rust toolchain or external dependencies required.

### macOS (Apple Silicon)

1. Download `morfpix-macos-arm64.tar.gz` from [Releases](https://github.com/sampadmahanty/morfpix/releases).
2. Extract and move the binaries to your `PATH` (e.g. `/usr/local/bin`):
   ```bash
   tar -xzf morfpix-macos-arm64.tar.gz
   sudo mv morfpix mpix /usr/local/bin/
   ```

### Windows

1. Download `morfpix-windows-x86_64.zip` from [Releases](https://github.com/sampadmahanty/morfpix/releases).
2. Extract `morfpix.exe` and `mpix.exe`.
3. Add the extracted directory to your `PATH` (or run them directly from PowerShell / Command Prompt).

*(Pre-compiled binaries for Linux will be provided in upcoming releases).*

### Build from Source (Cross-Platform)

Requires Rust 1.89 or newer.

```bash
cargo build --release
```

The binaries are written to `target/release/morfpix` and `target/release/mpix` (or `target/release/*.exe` on Windows).

## Usage

```text
morfpix [OPTIONS] <FILE...>
morfpix [OPTIONS] <DIRECTORY>

# Short command alias
mpix [OPTIONS] <FILE...>
mpix [OPTIONS] <DIRECTORY>
```

### Options

| Option                      | Description                                                                               |
| --------------------------- | ----------------------------------------------------------------------------------------- |
| `-o, --output <PATH>`     | Output file for a single input, or output directory for batch mode                        |
| `-f, --format <FORMAT>`   | Target format: `jpeg`, `png`, `webp`, `gif`, `bmp`, `avif`, `jxl`           |
| `-q, --quality <1-100>`   | Quality for JPEG, WebP, and AVIF (default: 80)                                            |
| `--baseline`              | Encode baseline (sequential) JPEG instead of progressive (default: false)                  |
| `--subsample <MODE>`      | Chroma subsampling for JPEG: `444`, `422`, `420`, `440`, `auto` (default: `auto`)          |
| `--smoothing <0-100>`     | Smoothing factor for JPEG (default: 0)                                                    |
| `-s, --speed <1-10>`      | AVIF encoding speed (default: 4)                                                          |
| `--alpha-quality <1-100>` | AVIF alpha quality (default: same as `--quality`)                                       |
| `--bit-depth <MODE>`      | AVIF bit depth: `8`, `10`, or `auto` (default: `auto`)                            |
| `--color <MODEL>`         | AVIF color model: `ycbcr` or `rgb` (default: `ycbcr`)                               |
| `-t, --threads <N>`       | Encoding threads for AVIF/JXL, `0` = auto (capped at 4 cores) (default: 0)                 |
| `--alpha-mode <MODE>`     | AVIF alpha mode: `clean`, `dirty`, or `premultiplied` (default: `clean`)          |
| `--optimize`              | Optimize PNG output using oxipng preset 2 (default: false)                                 |
| `--png-level <0-6>`       | PNG oxipng optimization level: `0` (none) to `6` (max) (default: `2`)                      |
| `--interlace`             | Enable PNG Adam7 interlacing (default: false)                                              |
| `--lossless`              | WebP lossless encoding mode (default: false)                                              |
| `-m, --method <0-6>`      | WebP compression method/effort: `0` (fastest) to `6` (smallest file) (default: `4`)        |
| `--exact`                 | Preserve RGB values under transparent pixels in WebP (default: false)                      |
| `-e, --effort <1-9>`      | JXL encoding effort: `1` (fastest) to `9` (smallest file) (default: `4`)                   |
| `--gif-repeat <MODE>`     | GIF repeat: `infinite`, `none`, or loop count `1`-`65535` (default: `infinite`)            |
| `--gif-speed <1-30>`      | GIF NeuQuant color quantization speed: `1` (highest quality) to `30` (fastest) (default: `10`) |
| `--bmp-bpp <MODE>`        | BMP bits per pixel: `8` (grayscale), `24` (RGB), `32` (RGBA), or `auto` (default: `auto`)  |
| `--width <PX>`            | Target width in pixels (preserves aspect ratio)                                           |
| `--height <PX>`           | Target height in pixels (preserves aspect ratio)                                          |
| `--filter <FILTER>`       | Resize filter: `lanczos3`, `catmullrom`, `triangle`, `nearest`, `gaussian` (default: `lanczos3`) |
| `--scale <FACTOR\|max>`   | SVG/PDF scale factor, or `max` for highest safe resolution (default: `1` SVG, `2` PDF)   |
| `--pages <SPEC>`          | PDF pages to convert: `all`, `1`, `1-3,5`, `2-`, or `-3` (default: `all`)                 |
| `-j, --jobs <N>`          | Concurrent jobs for batch mode, `0` = all cores (default: auto up to 4)                    |
| `-h, --help`              | Print help                                                                                |
| `-V, --version`           | Print version                                                                             |

When `--format` is omitted, raster inputs keep their original format while SVG/SVGZ inputs default to PNG. When `--output` is omitted, files are written next to their source as `<stem>.<new-extension>`, or `<stem>-compressed.<extension>` if the format is unchanged.

### Behavior notes

- EXIF orientation is applied before encoding, so rotated photos stay upright.
- Embedded ICC profiles are color-managed to sRGB during decoding, so the output uses standard sRGB color metadata.
- Images are re-encoded; EXIF and other metadata are not copied to the output.
- `--quality` affects JPEG, WebP, and AVIF only. PNG, GIF, BMP, and JXL ignore it.
- PNG-specific options (`--optimize`, `--png-level`, `--interlace`) optimize PNG output via oxipng and enable Adam7 interlacing.
- JPEG-specific options (`--baseline`, `--subsample`, `--smoothing`) apply only when encoding JPEG via MozJPEG. By default, MozJPEG creates progressive JPEGs with 4:2:0 subsampling.
- AVIF-specific options (`--speed`, `--alpha-quality`, `--bit-depth`, `--color`, `--threads`, `--alpha-mode`) apply only when encoding AVIF.
- WebP-specific options (`--lossless`, `-m, --method`, `--exact`) apply only when encoding WebP. In lossless mode, `--quality` controls compression effort rather than visual lossiness.
- JXL options (`-e, --effort <1-9>`, `-t, --threads`) control compression effort and threading. JXL output is lossless modular mode, so `--quality` has no effect on it.
- GIF options (`--gif-repeat`, `--gif-speed`) control repetition looping behavior and NeuQuant color quantization speed/quality.
- BMP options (`--bmp-bpp`) control bits per pixel: `8` (grayscale palette), `24` (RGB), `32` (RGBA with alpha), or `auto` (preserves alpha in 32-bit if present, otherwise 24-bit RGB or 8-bit grayscale).
- Resizing requires at least one dimension (`--width` or `--height`). Rejects zero, malformed, or unreasonable dimensions (exceeding 16,384 px per dimension or 100,000,000 total pixels).
- When only width or height is provided, input aspect ratio is preserved. When both are supplied, the image is fitted within the requested bounding box while preserving aspect ratio; it is never stretched.
- Default resize filter is Lanczos3 (`lanczos3`), providing high-quality sharp resampling; `catmullrom` (bicubic), `triangle` (bilinear), `nearest` (nearest neighbor), and `gaussian` are also supported via `--filter`.
- Resizing is applied after EXIF orientation is normalized (so rotated photos resize upright) and ICC profiles are color-managed to sRGB, and before encoding. Output metadata is omitted consistent with general conversions.
- SVG, SVGZ, and PDF are supported as input formats only; specifying `-f svg` or `-f pdf` as an output format is rejected.
- PDF rendering uses the OS-native renderer on macOS (`CoreGraphics.framework`, zero extra binary bloat) and falls back to `pdftoppm`/`pdfinfo` (Poppler) if installed on Linux or Windows.
- PDF inputs default to `2×` scale (144 DPI) over an opaque white page background, respect page rotation (`/Rotate`) and CropBox/MediaBox bounds, and reject encrypted/password-protected PDFs.
- Multi-page PDFs write zero-padded files named `<stem>-page-<N>.<ext>` (for example, `doc-page-01.png`). Selecting a single page with an explicit output file path writes directly to that file.
- SVG inputs are rasterized at their intrinsic size (`scale = 1`) by default. Use `--scale <FACTOR>` (alias: `--svg-scale`, range `(0, 100]`) to render at a higher resolution, or pass `--width`/`--height` to rasterize directly at the target vector dimensions (explicit dimensions take precedence over `--scale`).
- Relative external `<image href="...">` assets located alongside an input SVG are resolved automatically by the CLI (and via `convert_with_base_dir` in `morfpix-engine`).
- System fonts are loaded lazily only when an SVG contains `<text>` elements.
- SVG header detection scans the first 64 KiB, and SVGZ decompression is capped at 64 MiB. Non-SVG gzip files are rejected during format detection.
- Premultiplied RGBA8 output from the SVG rasterizer is converted to straight RGBA8 before encoding to preserve semi-transparent edges accurately.
- Animated GIF, WebP, AVIF, and JXL inputs are converted from their first frame only when converting without resize flags. When resizing is requested, animated inputs are rejected with a clear error rather than silently dropping animation frames.
- Existing behavior is unchanged when neither `--width` nor `--height` is supplied.
- Converting an image with transparency to JPEG drops the alpha channel. BMP preserves alpha by default in 32-bit mode unless 24-bit is forced via `--bmp-bpp 24`.
- In batch mode, prefer a separate output directory. Using the input directory as the output directory can cause previously generated files to be picked up on a later run.
- Directory scanning does not follow symlinked directories by default to prevent unexpected traversal outside selected folders.
- Output creation refuses to write to pre-existing symlinks to prevent accidental overwrites elsewhere.

### Codecs

- JPEG uses MozJPEG, PNG uses `image-rs` (with optional oxiPNG optimization and Adam7 interlacing), and WebP uses libwebp.
- AVIF encoding uses `ravif` (rav1e-based); AVIF decoding uses `oxideav-avif`.
- JXL uses `zune-jpegxl` for lossless encoding and `jxl-oxide` for decoding.
- SVG/SVGZ input rasterization uses `resvg` (pure Rust, with `tiny-skia` and `usvg`) and `flate2` for bounded gzip decompression.
- The AVIF, JXL, and SVG backends are pure Rust and do not require CMake, NASM, or Meson.

### Examples

```bash
# Convert one image to WebP
morfpix photo.png -f webp -q 80

# Convert one image to lossless WebP with maximum compression effort
morfpix photo.png -f webp --lossless -m 6

# Convert one image to AVIF
morfpix photo.png -f avif -q 60 -s 4 --bit-depth 10

# Convert one image to lossless JPEG XL with custom effort
morfpix photo.png -f jxl -e 7

# Convert one image to baseline JPEG with 4:4:4 chroma subsampling
morfpix photo.png -f jpeg -q 85 --baseline --subsample 444

# Convert a JPEG to PNG with high oxipng optimization and Adam7 interlacing
morfpix photo.jpg -f png --png-level 4 --interlace -o photo.png

# Convert an image to GIF with infinite loop and high-quality quantization
morfpix photo.png -f gif --gif-repeat infinite --gif-speed 5

# Convert an image to 24-bit RGB BMP (stripping alpha for legacy tools)
morfpix photo.png -f bmp --bmp-bpp 24

# Rasterize an SVG to PNG (default output format)
morfpix icon.svg

# Rasterize an SVG at 4x scale and optimize the PNG losslessly with oxipng
morfpix diagram.svg --scale 4 --optimize -o diagram.png

# Rasterize an SVG directly to WebP at 800px width
morfpix logo.svg -f webp --width 800 -q 85

# Rasterize a compressed SVGZ to AVIF
morfpix illustration.svgz -f avif -q 70 -o illustration.avif

# Render all pages of a PDF to PNG at default 2x scale (144 DPI)
morfpix report.pdf

# Render selected PDF pages to WebP at 3x scale
morfpix report.pdf --pages 1-3,5 --scale 3 -f webp -q 85 -o ./slides

# Render page 1 of a PDF directly to a single optimized PNG
morfpix report.pdf --pages 1 --optimize -o cover.png

# Resize an image to 800px width (preserving aspect ratio)
morfpix photo.png --width 800

# Fit an image within a 1280x720 box (preserving aspect ratio without stretching)
morfpix photo.png --width 1280 --height 720

# Resize an image with bilinear filter and convert to WebP
morfpix photo.png --width 640 --filter triangle -f webp -q 85

# Compress every image in a directory into another directory
morfpix ./images -f webp -q 82 -o ./compressed
```

## Testing

```bash
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cargo fmt --all -- --check
```

## License

Dual-licensed under either of:

- [Apache License, Version 2.0](LICENSE-APACHE) ([http://www.apache.org/licenses/LICENSE-2.0](http://www.apache.org/licenses/LICENSE-2.0))
- [MIT License](LICENSE-MIT) ([http://opensource.org/licenses/MIT](http://opensource.org/licenses/MIT))

at your option.
