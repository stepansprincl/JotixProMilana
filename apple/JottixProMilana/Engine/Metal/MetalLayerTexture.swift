import Foundation
import Metal
import UIKit
import CoreGraphics

/// Wrapper around an offscreen premultiplied RGBA8 `MTLTexture` (top-down row order).
final class MetalLayerTexture {
    let device: MTLDevice
    let width: Int
    let height: Int
    let texture: MTLTexture

    init?(device: MTLDevice, width: Int, height: Int) {
        guard width > 0, height > 0 else { return nil }
        self.device = device
        self.width = width
        self.height = height

        let desc = MTLTextureDescriptor.texture2DDescriptor(
            pixelFormat: .rgba8Unorm,
            width: width,
            height: height,
            mipmapped: false
        )
        desc.usage = [.shaderRead, .renderTarget]
        desc.storageMode = .shared
        guard let tex = device.makeTexture(descriptor: desc) else { return nil }
        self.texture = tex
        clear()
    }

    func clear() {
        let zeros = [UInt8](repeating: 0, count: width * height * 4)
        uploadRGBA(zeros)
    }

    func fill(r: UInt8, g: UInt8, b: UInt8, a: UInt8) {
        let pa = Int(a)
        let pr = UInt8((Int(r) * pa + 127) / 255)
        let pg = UInt8((Int(g) * pa + 127) / 255)
        let pb = UInt8((Int(b) * pa + 127) / 255)
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        var i = 0
        while i < bytes.count {
            bytes[i] = pr
            bytes[i + 1] = pg
            bytes[i + 2] = pb
            bytes[i + 3] = a
            i += 4
        }
        uploadRGBA(bytes)
    }

    func uploadRGBA(_ rgba: [UInt8]) {
        guard rgba.count >= width * height * 4 else { return }
        rgba.withUnsafeBytes { ptr in
            guard let base = ptr.baseAddress else { return }
            texture.replace(
                region: MTLRegionMake2D(0, 0, width, height),
                mipmapLevel: 0,
                withBytes: base,
                bytesPerRow: width * 4
            )
        }
    }

    func readAllRGBA() -> [UInt8] {
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        bytes.withUnsafeMutableBytes { ptr in
            if let base = ptr.baseAddress {
                texture.getBytes(
                    base,
                    bytesPerRow: width * 4,
                    from: MTLRegionMake2D(0, 0, width, height),
                    mipmapLevel: 0
                )
            }
        }
        return bytes
    }

    func readSubRegion(x: Int, y: Int, regionWidth: Int, regionHeight: Int) -> [UInt8] {
        guard regionWidth > 0, regionHeight > 0,
              x >= 0, y >= 0,
              x + regionWidth <= width, y + regionHeight <= height else {
            return []
        }
        var bytes = [UInt8](repeating: 0, count: regionWidth * regionHeight * 4)
        bytes.withUnsafeMutableBytes { ptr in
            if let base = ptr.baseAddress {
                texture.getBytes(
                    base,
                    bytesPerRow: regionWidth * 4,
                    from: MTLRegionMake2D(x, y, regionWidth, regionHeight),
                    mipmapLevel: 0
                )
            }
        }
        return bytes
    }

    func writeSubRegion(x: Int, y: Int, regionWidth: Int, regionHeight: Int, rgba: [UInt8]) {
        guard regionWidth > 0, regionHeight > 0,
              x >= 0, y >= 0,
              x + regionWidth <= width, y + regionHeight <= height,
              rgba.count >= regionWidth * regionHeight * 4 else {
            return
        }
        rgba.withUnsafeBytes { ptr in
            guard let base = ptr.baseAddress else { return }
            texture.replace(
                region: MTLRegionMake2D(x, y, regionWidth, regionHeight),
                mipmapLevel: 0,
                withBytes: base,
                bytesPerRow: regionWidth * 4
            )
        }
    }

    func uploadCGImage(_ cgImage: CGImage) {
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        if let ctx = CGContext(
            data: &bytes,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) {
            ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            uploadRGBA(bytes)
        }
    }

    func toCGImage() -> CGImage? {
        var bytes = readAllRGBA()
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        guard let provider = CGDataProvider(data: Data(bytes) as CFData) else {
            _ = bytes.count
            return nil
        }
        return CGImage(
            width: width,
            height: height,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: CGBitmapInfo(rawValue: bitmapInfo),
            provider: provider,
            decode: nil,
            shouldInterpolate: true,
            intent: .defaultIntent
        )
    }

    func toUIImage() -> UIImage? {
        guard let cg = toCGImage() else { return nil }
        return UIImage(cgImage: cg)
    }
}
