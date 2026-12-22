import Foundation
import Security

/// The MyHyundai account, as one Keychain item. Read once, then kept in memory.
final class Keychain: AccountStore {
    private let query: [CFString: Any] = [
        kSecClass: kSecClassGenericPassword,
        kSecAttrService: "com.charliepup.myioniq5",
        kSecAttrAccount: "MyHyundai",
    ]
    private lazy var cached: Account? = read()

    var account: Account? {
        get { cached }
        set { cached = newValue; write(newValue) }
    }

    private func read() -> Account? {
        var out: CFTypeRef?
        let q = query.merging([kSecReturnData: true, kSecMatchLimit: kSecMatchLimitOne]) { $1 }
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return nil }
        return try? JSONDecoder().decode(Account.self, from: data)
    }

    private func write(_ account: Account?) {
        guard let account, let data = try? JSONEncoder().encode(account) else {
            SecItemDelete(query as CFDictionary)
            return
        }
        if SecItemUpdate(query as CFDictionary, [kSecValueData: data] as CFDictionary) == errSecItemNotFound {
            SecItemAdd(query.merging([kSecValueData: data, kSecAttrLabel: "My IONIQ 5"]) { $1 } as CFDictionary, nil)
        }
    }
}
