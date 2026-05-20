import Foundation
import ScreenCaptureKit
import CoreVideo
import CoreMedia
import CoreGraphics

// MARK: - C ABI surface
//
// The shim exposes a small C API that JNA can call without bridging Swift/ObjC
// classes or delegate protocols. Internally each opaque session pointer is an
// `Unmanaged<Session>` reference; callers must balance every successful open
// with `sck_close` to release it.

/// Frame callback signature. Pixel memory is BGRA (kCVPixelFormatType_32BGRA)
/// and only valid for the duration of the callback. The Java side must copy
/// (or schedule its own pool memcpy) before returning.
public typealias FrameCallback = @convention(c) (
    UnsafeMutableRawPointer?,  // ctx
    UnsafeRawPointer?,         // pixels (BGRA)
    Int32,                     // width
    Int32,                     // height
    Int32                      // bytesPerRow
) -> Void

// MARK: - Session

private enum SourceKind {
    case display(SCDisplay)
    case window(SCWindow)
}

private final class Session: NSObject, SCStreamOutput, SCStreamDelegate {

    private let kind: SourceKind
    private let fps: Int32
    private let cb: FrameCallback
    private let ctx: UnsafeMutableRawPointer?

    private var stream: SCStream?
    private let queue = DispatchQueue(label: "scshim.output", qos: .userInteractive)

    init(kind: SourceKind, fps: Int32, cb: @escaping FrameCallback, ctx: UnsafeMutableRawPointer?) {
        self.kind = kind
        self.fps = max(1, fps)
        self.cb = cb
        self.ctx = ctx
    }

    func start() -> Bool {
        let filter: SCContentFilter
        let config = SCStreamConfiguration()
        config.pixelFormat = kCVPixelFormatType_32BGRA
        config.minimumFrameInterval = CMTime(value: 1, timescale: CMTimeScale(fps))
        config.showsCursor = false
        config.queueDepth = 5

        switch kind {
        case .display(let display):
            filter = SCContentFilter(display: display, excludingWindows: [])
            // Deliver at full backing-store resolution. On the Java side the
            // worker scaler builds a HiDPI-aware target buffer, so the path
            // to a Retina-sharp preview needs every pixel the GPU can hand
            // us. Multi-step bilinear handles the case where the panel is
            // small enough to make this much data overkill.
            config.width  = display.width
            config.height = display.height
        case .window(let window):
            filter = SCContentFilter(desktopIndependentWindow: window)
            let frame = window.frame
            // Window frame is in logical points; multiply by 2 to request
            // backing-store pixels (same reasoning as above).
            config.width  = max(1, Int(frame.size.width) * 2)
            config.height = max(1, Int(frame.size.height) * 2)
        }

        do {
            let s = SCStream(filter: filter, configuration: config, delegate: self)
            try s.addStreamOutput(self, type: .screen, sampleHandlerQueue: queue)

            // SCK's startCapture is async; bridge to a blocking call so the
            // JNA open() invocation can return success/failure synchronously.
            let sem = DispatchSemaphore(value: 0)
            var ok = false
            Task {
                do {
                    try await s.startCapture()
                    ok = true
                } catch {
                    NSLog("SCShim: startCapture failed: \(error)")
                    ok = false
                }
                sem.signal()
            }
            sem.wait()
            if !ok { return false }
            self.stream = s
            return true
        } catch {
            NSLog("SCShim: SCStream setup failed: \(error)")
            return false
        }
    }

    func stop() {
        guard let s = stream else { return }
        let sem = DispatchSemaphore(value: 0)
        Task {
            try? await s.stopCapture()
            sem.signal()
        }
        _ = sem.wait(timeout: .now() + .seconds(2))
        stream = nil
    }

    // MARK: SCStreamOutput

    func stream(_ stream: SCStream,
                didOutputSampleBuffer sampleBuffer: CMSampleBuffer,
                of type: SCStreamOutputType) {
        guard type == .screen, sampleBuffer.isValid else { return }

        // Drop frames that aren't .complete (idle / blank / suspended deliver
        // status codes but no usable pixels).
        if let attachments = CMSampleBufferGetSampleAttachmentsArray(sampleBuffer, createIfNecessary: false) as? [[SCStreamFrameInfo: Any]],
           let statusRaw = attachments.first?[.status] as? Int,
           let status = SCFrameStatus(rawValue: statusRaw),
           status != .complete {
            return
        }

        guard let imgBuf = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        CVPixelBufferLockBaseAddress(imgBuf, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(imgBuf, .readOnly) }

        let base = CVPixelBufferGetBaseAddress(imgBuf)
        let bpr  = CVPixelBufferGetBytesPerRow(imgBuf)
        let w    = CVPixelBufferGetWidth(imgBuf)
        let h    = CVPixelBufferGetHeight(imgBuf)

        cb(ctx, base.map { UnsafeRawPointer($0) }, Int32(w), Int32(h), Int32(bpr))
    }

    // MARK: SCStreamDelegate

    func stream(_ stream: SCStream, didStopWithError error: Error) {
        NSLog("SCShim: stream stopped with error: \(error)")
    }
}

// MARK: - Content discovery helper (synchronous wrapper)

private func currentContent() -> SCShareableContent? {
    let sem = DispatchSemaphore(value: 0)
    var result: SCShareableContent?
    Task {
        do {
            result = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: true)
        } catch {
            NSLog("SCShim: SCShareableContent failed: \(error)")
        }
        sem.signal()
    }
    sem.wait()
    return result
}

// MARK: - Exports

@_cdecl("sck_open_display")
public func sck_open_display(_ displayId: UInt32,
                              _ fps: Int32,
                              _ cb: FrameCallback,
                              _ ctx: UnsafeMutableRawPointer?) -> UnsafeMutableRawPointer? {
    guard let content = currentContent() else { return nil }
    let target: SCDisplay?
    if displayId == 0 {
        target = content.displays.first(where: { $0.displayID == CGMainDisplayID() })
            ?? content.displays.first
    } else {
        target = content.displays.first(where: { $0.displayID == displayId })
    }
    guard let display = target else {
        NSLog("SCShim: no SCDisplay matches id=\(displayId)")
        return nil
    }
    let session = Session(kind: .display(display), fps: fps, cb: cb, ctx: ctx)
    if !session.start() { return nil }
    return Unmanaged.passRetained(session).toOpaque()
}

@_cdecl("sck_open_window")
public func sck_open_window(_ windowId: UInt32,
                             _ fps: Int32,
                             _ cb: FrameCallback,
                             _ ctx: UnsafeMutableRawPointer?) -> UnsafeMutableRawPointer? {
    guard let content = currentContent() else { return nil }
    guard let window = content.windows.first(where: { $0.windowID == windowId }) else {
        NSLog("SCShim: no SCWindow matches id=\(windowId)")
        return nil
    }
    let session = Session(kind: .window(window), fps: fps, cb: cb, ctx: ctx)
    if !session.start() { return nil }
    return Unmanaged.passRetained(session).toOpaque()
}

@_cdecl("sck_close")
public func sck_close(_ opaque: UnsafeMutableRawPointer) {
    let session = Unmanaged<Session>.fromOpaque(opaque).takeRetainedValue()
    session.stop()
}

// MARK: - Thumbnail (one-shot screenshot)
//
// Used by SourcePickerPanel to show a static preview tile per source. The
// callback receives BGRA pixels valid only during the call. Returns 0 on
// success, negative on failure (see numeric codes inline). macOS 14+ goes
// through SCScreenshotManager for a GPU-clean snapshot; macOS 13 falls back
// to CGWindowListCreateImage / CGDisplayCreateImage with a CGContext-based
// downscale.

@_cdecl("sck_capture_thumbnail")
public func sck_capture_thumbnail(_ sourceId: UInt32,
                                   _ isWindow: Int32,
                                   _ maxWidth: Int32,
                                   _ maxHeight: Int32,
                                   _ cb: FrameCallback,
                                   _ ctx: UnsafeMutableRawPointer?) -> Int32 {
    let useWindow = isWindow != 0

    if #available(macOS 14.0, *) {
        guard let content = currentContent() else { return -1 }

        let filter: SCContentFilter
        let nativeW: Int
        let nativeH: Int

        if useWindow {
            guard let w = content.windows.first(where: { $0.windowID == sourceId }) else { return -2 }
            filter = SCContentFilter(desktopIndependentWindow: w)
            nativeW = max(1, Int(w.frame.size.width) * 2)
            nativeH = max(1, Int(w.frame.size.height) * 2)
        } else {
            let target: SCDisplay?
            if sourceId == 0 {
                target = content.displays.first(where: { $0.displayID == CGMainDisplayID() })
                    ?? content.displays.first
            } else {
                target = content.displays.first(where: { $0.displayID == sourceId })
            }
            guard let d = target else { return -2 }
            filter = SCContentFilter(display: d, excludingWindows: [])
            nativeW = d.width
            nativeH = d.height
        }

        let scale = min(Double(maxWidth) / Double(nativeW), Double(maxHeight) / Double(nativeH))
        let outW = max(1, Int(Double(nativeW) * scale))
        let outH = max(1, Int(Double(nativeH) * scale))

        let config = SCStreamConfiguration()
        config.width = outW
        config.height = outH
        config.pixelFormat = kCVPixelFormatType_32BGRA
        config.scalesToFit = true
        config.showsCursor = false

        var resultImage: CGImage?
        let sem = DispatchSemaphore(value: 0)
        Task {
            do {
                resultImage = try await SCScreenshotManager.captureImage(
                    contentFilter: filter,
                    configuration: config,
                )
            } catch {
                NSLog("SCShim: thumbnail (SCK) capture failed: \(error)")
            }
            sem.signal()
        }
        _ = sem.wait(timeout: .now() + .seconds(2))

        guard let cgImage = resultImage else { return -3 }
        return deliverCGImageBgra(cgImage, cb: cb, ctx: ctx)
    } else {
        // macOS 13 path. SCScreenshotManager is unavailable, so we fall back
        // to the deprecated CG family. The CG image comes out at native
        // resolution; downscale via CGContext to honour maxWidth/maxHeight.
        let raw: CGImage?
        if useWindow {
            raw = CGWindowListCreateImage(.null,
                                          .optionIncludingWindow,
                                          sourceId,
                                          [.boundsIgnoreFraming, .bestResolution])
        } else {
            let displayId = sourceId == 0 ? CGMainDisplayID() : CGDirectDisplayID(sourceId)
            raw = CGDisplayCreateImage(displayId)
        }
        guard let srcImage = raw else { return -3 }

        let nativeW = srcImage.width
        let nativeH = srcImage.height
        let scale = min(Double(maxWidth) / Double(nativeW), Double(maxHeight) / Double(nativeH))
        let outW = max(1, Int(Double(nativeW) * scale))
        let outH = max(1, Int(Double(nativeH) * scale))

        let cs = CGColorSpaceCreateDeviceRGB()
        let bpr = outW * 4
        let bitmapInfo = CGImageAlphaInfo.premultipliedFirst.rawValue
            | CGBitmapInfo.byteOrder32Little.rawValue
        guard let resizeCtx = CGContext(data: nil,
                                         width: outW,
                                         height: outH,
                                         bitsPerComponent: 8,
                                         bytesPerRow: bpr,
                                         space: cs,
                                         bitmapInfo: bitmapInfo) else {
            return -4
        }
        resizeCtx.interpolationQuality = .medium
        resizeCtx.draw(srcImage, in: CGRect(x: 0, y: 0, width: outW, height: outH))
        guard let resized = resizeCtx.makeImage() else { return -5 }
        return deliverCGImageBgra(resized, cb: cb, ctx: ctx)
    }
}

private func deliverCGImageBgra(_ image: CGImage,
                                 cb: FrameCallback,
                                 ctx: UnsafeMutableRawPointer?) -> Int32 {
    guard let dataProvider = image.dataProvider,
          let data = dataProvider.data,
          CFDataGetLength(data) > 0,
          let bytePtr = CFDataGetBytePtr(data) else {
        return -6
    }
    cb(ctx,
       UnsafeRawPointer(bytePtr),
       Int32(image.width),
       Int32(image.height),
       Int32(image.bytesPerRow))
    return 0
}

@_cdecl("sck_version")
public func sck_version() -> Int32 {
    return 2
}
