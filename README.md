# FrameAI Pro

Production Android computational photography camera application optimized for **Xiaomi Redmi Note 15 Pro 5G (`arm64-v8a`)**.

## Key Features
- **AI Shot Finder (100% Offline, On-Device)**:
  - Runs at **640px YUV** (~6.5 fps) to prevent lag & overheating.
  - Combines bundled **ML Kit Object Detection**, **Image Labeling**, **Face Detection**, multi-cue **Visual Saliency** (luminance contrast, chroma/neon pop, Sobel edge energy), and **Sensor + Image-Space Horizon Detection**.
  - Scores every candidate frame across **8 photographic metrics**: Rule of Thirds, Golden Ratio, Symmetry, Leading Lines, Subject Isolation, Light Contrast, Color Harmony, and Negative Space.
  - Exact live HUD states: **`LOOKING...`** → **`Found a shot`** → animated corner framing box + smooth auto-zoom + **`TAKE THE PHOTO`** button.
  - Tap to create your own custom frame, cancel suggestion, or swipe horizontally to cycle alternative shots.
  - After 4 seconds without a strong shot, displays subtle rule-of-thirds composition guides.
- **Pro Camera Hardware Engine (CameraX 1.4.2 + Camera2 Interop)**:
  - Dynamic physical & logical multi-camera discovery (`0.5x`, `1x`, `2x`, `3x`, `MACRO` if exposed, `FRONT`).
  - Smoothly animated zoom transitions (`PathInterpolator` ease-out).
  - Maximum capture resolution, **JPEG quality 100**, **Zero Shutter Lag (ZSL)** when supported, **CameraX Extensions** (`HDR`, `NIGHT`, `BOKEH`), **10-bit Ultra HDR** detection with graceful fallback, and true **RAW/DNG** capture via Camera2 `DngCreator`.
  - Manual Pro panel: **ISO**, **Shutter Speed**, **EV**, **White Balance (Kelvin RGGB gains)**, **Focus Distance**, tap-to-focus, and real-time **Sobel Focus Peaking**.
- **Real-Time OpenGL ES 3.0 3D LUT Film Engine**:
  - Zero-copy `SurfaceTexture` → `samplerExternalOES` → hardware-interpolated `sampler3D` LUT shader pipeline at 1080p preview.
  - Includes **22 film & cinema looks** (+ Original): Kodak Portra 400/800, Kodak Gold 200, Ektar 100, Tri-X 400, Fujifilm 400H, Velvia 50, Classic Chrome, CineStill 800T (with red highlight halation!), CineStill 50D, Leica Monochrome, Ilford HP5 Plus, Teal & Orange, Moody Street, Golden Hour, Clean Portrait, Vintage 90s, Tokyo Neon, Nordic Minimal, Desert Warm, Bleach Bypass, Emerald Night.
  - Ships real Adobe `.cube` assets (`kodak_portra_400.cube`, `cinestill_800t.cube`) + procedural 17×17×17 LUT generators.
  - Filter intensity slider (`0–100%`) and **hold-to-compare** original.
- **Full-Resolution Post-Capture Pipeline**:
  - YCbCr + ML Kit face-region **skin-tone protection** (never over-smooths faces).
  - Edge-preserving bilateral denoise, local tone mapping (shadow lift + highlight roll-off), halo-free unsharp mask sharpening, gentle gray-world color balance, and identical 3D LUT grading + film grain + optical vignette.
  - Saves to **`DCIM/FrameAI`** with full EXIF metadata.

## Build Requirements
- **JDK 17**
- **Android SDK API 35** & Build Tools `35.0.0`
- **Gradle 8.8+**

## Build Locally
```bash
./gradlew assembleDebug
```
The output APK will be written to:
```
app/build/outputs/apk/debug/app-debug.apk
```

## Automated CI Build (GitHub Actions)
Push to `main` or `master`. The workflow in `.github/workflows/build-apk.yml` automatically sets up JDK 17 + Android SDK 35, builds the debug APK, and uploads `FrameAIPro-debug-apk` as a downloadable artifact.

## Optional: Custom `.cube` 3D LUTs & TFLite Saliency Model
- Place additional standard `.cube` files in `app/src/main/assets/luts/` and register them in `FilmLookCatalog.kt`.
- The app keeps `.cube`, `.tflite`, and `.onnx` uncompressed via `androidResources.noCompress`.
