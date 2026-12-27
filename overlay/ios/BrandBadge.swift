import Combine
import Foundation
#if os(iOS)
import UserNotifications
#endif

/// The number on the app's icon: the conversations marked unread on home, groups and antenna
/// included. iOS shows it only if the person allows badges, in the phone's settings.
@MainActor
final class BrandBadge {
    static let shared = BrandBadge()

    private let show: (Int) -> Void
    private var following: AnyCancellable?

    init(show: @escaping (Int) -> Void = BrandBadge.showOnIcon) {
        self.show = show
    }

    /// To call once the saved conversations are back: until then the icon keeps its number.
    func follow(_ list: PeerListModel) {
        list.refreshNow()
        follow(chats: list.$allChatRows, groups: list.$groupRows)
    }

    func follow(chats: some Publisher<[RecentChatRow], Never>, groups: some Publisher<[GroupChatRow], Never>) {
        following = chats.combineLatest(groups)
            .map { chats, groups in chats.filter(\.hasUnread).count + groups.filter(\.hasUnread).count }
            .removeDuplicates()
            .sink { [show] in show($0) }
    }

    /// Panic wipe, which may come before the saved conversations are back.
    func clear() {
        show(0)
    }

    private nonisolated static func showOnIcon(_ count: Int) {
        #if os(iOS)
        UNUserNotificationCenter.current().setBadgeCount(count) { _ in }
        #endif
    }
}
