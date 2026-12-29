import Foundation

/// Whether a received photo stays blurred until I touch it. My own photos are never blurred.
enum BrandPhotoBlur {
    static let key = "meshmo.blurPhotos"

    static func startsBlurred(isFromMe: Bool, settingOn: Bool) -> Bool {
        settingOn && !isFromMe
    }
}
