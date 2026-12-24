import Foundation
@testable import Caboose

/// An app of a test keeps its secrets in memory, so that no test depends on the Keychain of the simulator, which all of them share.
/// One that is about the Keychain names its `Secrets`.
extension AppModel {
    convenience init(store: Store) { self.init(store: store, defaults: .standard, secrets: Secrets(saved: false)) }
    convenience init(store: Store, defaults: UserDefaults) { self.init(store: store, defaults: defaults, secrets: Secrets(saved: false)) }
    convenience init(store: Store, defaults: UserDefaults, lock: AppLock?) { self.init(store: store, defaults: defaults, secrets: Secrets(saved: false), lock: lock) }
}
