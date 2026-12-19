import LocalAuthentication
import SwiftUI
import Combine

// Face ID / Touch ID lock for the app (off by default, switched on from the landing screen).
// It locks when the app starts and when you come back after more than `awayLimit` away.
// Playback carries on underneath: the lock only covers the screen. The phone's passcode
// always works too, so a failed face scan never locks you out of your books.
@MainActor
final class AppLock: ObservableObject {
    @Published private(set) var locked = false
    @Published private(set) var enabled: Bool

    private let key = "chronicler.appLock"
    private let awayLimit: TimeInterval = 5 * 60
    private var leftAt: Date?
    private var asking = false

    init() {
        enabled = UserDefaults.standard.bool(forKey: key)
        locked = enabled && Self.available
    }

    /// False when the phone has no Face ID, Touch ID or passcode set up: then there's nothing to lock with.
    static var available: Bool {
        LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil)
    }

    /// "Face ID", "Touch ID" or "Passcode", for the switch's label.
    static var kind: String {
        let c = LAContext()
        _ = c.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil)
        switch c.biometryType {
        case .faceID: return "Face ID"
        case .touchID: return "Touch ID"
        case .opticID: return "Optic ID"
        default: return "Passcode"
        }
    }

    func scenePhaseChanged(_ phase: ScenePhase) {
        switch phase {
        case .background:
            leftAt = Date()
        case .active:
            if let left = leftAt, enabled, Self.available, Date().timeIntervalSince(left) > awayLimit {
                locked = true
            }
            leftAt = nil
        default:
            break
        }
    }

    /// Switching it on asks once, to prove it works on this phone.
    func setEnabled(_ on: Bool) async {
        if on {
            guard await ask("Lock Chronicler with \(Self.kind)") else { return }
        }
        enabled = on
        UserDefaults.standard.set(on, forKey: key)
    }

    func unlock() async {
        if await ask("Unlock Chronicler") { locked = false }
    }

    private func ask(_ reason: String) async -> Bool {
        guard !asking else { return false }
        asking = true
        defer { asking = false }
        return (try? await LAContext().evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)) ?? false
    }
}

/// Covers the whole app while locked. Asks straight away, and again on a tap.
struct LockView: View {
    @EnvironmentObject var lock: AppLock
    @EnvironmentObject var themeStore: ThemeStore

    var body: some View {
        ZStack {
            Theme.bg.ignoresSafeArea()
            ThemedBackground(intensity: 1.0)
            VStack(spacing: 4) {
                if themeStore.mode == .ransom {
                    RansomWordmark(text: "Chronicler", size: 34)
                } else {
                    Text("Chronicler")
                        .font(Theme.display(48))
                        .foregroundStyle(Theme.brassGradient)
                        .lineLimit(1)
                        .minimumScaleFactor(0.4)
                        .glowVerdigris()
                }
                Text("🔒 Locked").font(Theme.serif(15)).foregroundColor(Theme.parchmentDim)
                Text("Tap to unlock with \(AppLock.kind)")
                    .font(Theme.serif(16)).foregroundColor(Theme.brassPale)
                    .padding(.top, 16)
                    .glowVerdigris()
            }
            .padding(.horizontal, 34)
            .padding(.vertical, 30)
            .electricPanel(bg: Theme.surface, corner: 6, alpha: 0.8, glowRadius: 20)
        }
        .contentShape(Rectangle())
        .onTapGesture { Task { await lock.unlock() } }
        .task { await lock.unlock() }
    }
}
