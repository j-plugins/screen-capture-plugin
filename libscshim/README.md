# libscshim — ScreenCaptureKit JNA shim

Swift package producing `libscshim.dylib`, a tiny C-ABI wrapper around
`ScreenCaptureKit`. Loaded from the IntelliJ plugin via JNA
(`SCShimLib.kt`) to bypass the deprecated `CGWindowListCreateImage` /
`CGDisplayCreateImage` path and run at the display's native refresh rate.

The compiled dylib is checked in under
`../src/main/resources/native/macos/libscshim.dylib` so the plugin can
ship without a Swift toolchain on the consumer side.

## Build

```bash
cd libscshim
swift build -c release
cp .build/release/libSCShim.dylib ../src/main/resources/native/macos/libscshim.dylib
```

The release directory may be arch-suffixed depending on toolchain
(`.build/arm64-apple-macosx/release/libSCShim.dylib` on Apple Silicon).

## Universal binary (release builds)

The committed dylib is single-arch (Apple Silicon by default — produced
on whichever machine last ran `swift build`). For Marketplace builds
produce a universal binary instead:

```bash
swift build -c release --arch arm64
swift build -c release --arch x86_64
lipo -create \
  .build/arm64-apple-macosx/release/libSCShim.dylib \
  .build/x86_64-apple-macosx/release/libSCShim.dylib \
  -output ../src/main/resources/native/macos/libscshim.dylib
```

## Verify

```bash
nm -gU ../src/main/resources/native/macos/libscshim.dylib | grep _sck_
```

Should list the five C exports: `_sck_open_display`, `_sck_open_window`,
`_sck_close`, `_sck_capture_thumbnail`, `_sck_version`.

## ABI

See the `@_cdecl` declarations in `Sources/SCShim/SCShim.swift`.

| sck_version() | Surface added |
|---|---|
| 1 | `sck_open_display`, `sck_open_window`, `sck_close` |
| 2 | `sck_capture_thumbnail` (one-shot screenshot for picker thumbnails) |

Bump `sck_version()` whenever the C ABI gains or changes a symbol so the
Kotlin side can guard against version mismatch on load.
