import Foundation

enum L10n {
    static func str(_ key: String) -> String {
        NSLocalizedString(key, tableName: nil, bundle: .main, value: key, comment: "")
    }

    static func fmt(_ key: String, _ args: CVarArg...) -> String {
        let format = str(key)
        return String(format: format, locale: Locale.current, arguments: args)
    }
}
