import Foundation
import os
import Testing
@testable import PubkyApp

private let viewer = SDKFixtures.pubky
private let author = NexusFixtures.author

/// A notification stream with `total` entries, newest first, `perPage` per request, served like Nexus does:
/// `start` is the newest timestamp to return and `end` the oldest, both included, so `end` alone gives the newest page
/// again. `type(index)` picks each entry's type, `time(index)` its timestamp. Two types stand for faults that take up a
/// place in the page: "malformed" has no body, and "repeated" is the entry before it once more.
private final class NotificationStream: @unchecked Sendable {
    let total: Int
    private let type: @Sendable (Int) -> String
    private let time: @Sendable (Int) -> Int64
    private let followedBy: String

    init(total: Int, type: @escaping @Sendable (Int) -> String = { _ in "follow" }, time: @escaping @Sendable (Int) -> Int64 = { NotificationStream.timestamp($0) }, followedBy: String = author) {
        self.total = total
        self.type = type
        self.time = time
        self.followedBy = followedBy
    }

    static func timestamp(_ index: Int) -> Int64 { 1_789_600_000_000 - Int64(index) * 1_000 }

    private func entry(_ index: Int) -> [String: Any] {
        let kind = type(index)
        switch kind {
        case "malformed": return ["timestamp": time(index)]
        case "repeated": return entry(index - 1)
        case "follow": return ["timestamp": time(index), "body": ["type": kind, "followed_by": followedBy]]
        default: return ["timestamp": time(index), "body": ["type": kind, "mentioned_by": author, "post_uri": "pubky://\(viewer)/pub/pubky.app/posts/P\(index)", "post_kind": "short"]]
        }
    }

    func page(start: Int64?, end: Int64?) -> Data {
        let rows = (0..<total).filter { time($0) <= start ?? .max && time($0) >= end ?? .min }.prefix(NexusPolicy.notificationsPerPage)
        return NexusFixtures.data(rows.map(entry))
    }

    func responder() -> @Sendable (URLRequest) -> FakeHTTPClient.Response {
        let base = NexusFixtures.responder()
        return { request in
            guard let url = request.url, url.path.hasSuffix("/notifications") else { return base(request) }
            return .http(status: 200, body: self.page(start: timestampParameter(request, "start"), end: timestampParameter(request, "end")))
        }
    }
}

private func timestampParameter(_ request: URLRequest, _ name: String) -> Int64? {
    request.url.flatMap { URLComponents(url: $0, resolvingAgainstBaseURL: false) }?.queryItems?.first { $0.name == name }?.value.flatMap { Int64($0) }
}

private func notificationRequests(_ http: FakeHTTPClient) -> Int {
    http.requests.filter { $0.url?.path.hasSuffix("/notifications") == true }.count
}

private func actorRequests(_ http: FakeHTTPClient) -> Int {
    requestedActorIDs(http).count
}

/// The `user_ids` of each `users/by_ids` request, in order.
private func requestedActorIDs(_ http: FakeHTTPClient) -> [[String]] {
    http.requests
        .filter { $0.url?.path.hasSuffix("/v1/stream/users/by_ids") == true }
        .map { request in
            let body = request.httpBody.flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] }
            return body?["user_ids"] as? [String] ?? []
        }
}

@MainActor
private func makeModel(_ http: any HTTPClient, cache: NexusCache = .inMemoryOnly()) -> NotificationsModel {
    let repository = NexusRepository(client: NexusClient(http: http), endpoints: NexusEndpoints(configuration: .production), cache: cache)
    return NotificationsModel(repository: repository, pubky: viewer, defaults: nil)
}

@MainActor
struct NotificationsPagingTests {
    private let perPage = NexusPolicy.notificationsPerPage

    /// What `pages` pages list: each one after the first starts with the last one listed.
    private func listed(pages: Int) -> Int { pages * perPage - (pages - 1) }

    @Test func pagingReachesTheEndWithEachNotificationOnceAndInOrder() async {
        let total = 3 * perPage + 5
        let http = FakeHTTPClient(NotificationStream(total: total).responder())
        let model = makeModel(http)
        await model.onAppear()
        for _ in 0..<10 { await model.loadMore() }

        #expect(model.items.map(\.timestamp) == (0..<total).map(NotificationStream.timestamp))
        #expect(model.reachedEnd)
        #expect(model.pagingError == nil)
        #expect(notificationRequests(http) == 4, "one request a page, none after the end")
    }

    @Test func notificationsOfOneMillisecondAcrossAPageBoundaryAreAllListed() async {
        // Five share a time: two end the first page, three did not fit on it.
        let total = 2 * perPage
        let tied = (perPage - 2)...(perPage + 2)
        let stream = NotificationStream(total: total, type: { _ in "mention" }, time: { NotificationStream.timestamp(tied.contains($0) ? tied.lowerBound : $0) })
        let model = makeModel(FakeHTTPClient(stream.responder()))
        await model.onAppear()
        for _ in 0..<10 { await model.loadMore() }

        #expect(model.items.map(\.body.postURI) == (0..<total).map { "pubky://\(viewer)/pub/pubky.app/posts/P\($0)" }, "none skipped, none twice")
        #expect(model.reachedEnd)
    }

    /// The fault is in the first page or in the second.
    @Test(arguments: ["malformed", "repeated"], [5, NexusPolicy.notificationsPerPage + 10])
    func aFaultyEntryInAFullPageDoesNotEndTheList(fault: String, at faulty: Int) async {
        let total = 3 * perPage + 5
        let model = makeModel(FakeHTTPClient(NotificationStream(total: total, type: { $0 == faulty ? fault : "follow" }).responder()))
        await model.onAppear()
        for _ in 0..<10 { await model.loadMore() }

        #expect(model.items.map(\.timestamp) == (0..<total).filter { $0 != faulty }.map(NotificationStream.timestamp), "every readable one, once")
        #expect(model.reachedEnd)
    }

    @Test(arguments: ["malformed", "repeated"])
    func aFaultyEntryInACachedFullPageDoesNotEndTheList(fault: String) async {
        let total = 2 * perPage
        let http = FakeHTTPClient(NotificationStream(total: total, type: { $0 == 5 ? fault : "follow" }).responder())
        let cache = NexusCache.inMemoryOnly()
        await makeModel(http, cache: cache).onAppear()

        let model = makeModel(http, cache: cache)
        await model.onAppear()
        #expect(notificationRequests(http) == 1, "the first page came from the cache")
        for _ in 0..<10 { await model.loadMore() }

        #expect(model.items.map(\.timestamp) == (0..<total).filter { $0 != 5 }.map(NotificationStream.timestamp))
        #expect(model.reachedEnd)
    }

    @Test func aCachedShortPageIsTheEnd() async {
        let http = FakeHTTPClient(NotificationStream(total: 5).responder())
        let cache = NexusCache.inMemoryOnly()
        await makeModel(http, cache: cache).onAppear()

        let model = makeModel(http, cache: cache)
        await model.onAppear()
        await model.loadMore()
        #expect(model.items.count == 5)
        #expect(model.reachedEnd)
        #expect(notificationRequests(http) == 1, "nothing is asked for again")
    }

    /// Builds before `NotificationsPage` cached the entries alone.
    @Test func aPageCachedByAnOlderBuildIsReadAgainFromNexus() async throws {
        let stream = NotificationStream(total: perPage)
        let cache = NexusCache.inMemoryOnly()
        let old = try JSONDecoder().decode([NexusNotification].self, from: stream.page(start: nil, end: nil))
        await cache.write(old, key: NexusRepository.Key.notifications(viewer))
        await cache.trimMemory() // a new launch: only the file is left

        let http = FakeHTTPClient(stream.responder())
        let model = makeModel(http, cache: cache)
        await model.onAppear()
        #expect(model.phase == .loaded)
        #expect(model.items == old)
        #expect(notificationRequests(http) == 1, "a miss, not an error")
    }

    /// What becomes of the page that was under way when a refresh replaced the list.
    enum OvertakenPage: CaseIterable, Sendable { case full, short, failed }

    @Test(arguments: OvertakenPage.allCases)
    func aPageOvertakenByARefreshIsDroppedAndTheNewListPages(overtaken: OvertakenPage) async throws {
        let total = overtaken == .short ? perPage + 5 : 3 * perPage
        // More than a page arrives before the refresh, so the old page does not continue the new list.
        let arrived = perPage + 10
        let refreshed = NotificationStream(total: total + arrived, time: { NotificationStream.timestamp($0 - arrived) })
        let all = (0..<total + arrived).map { NotificationStream.timestamp($0 - arrived) }
        let oldCursor = NotificationStream.timestamp(perPage - 1)
        let stream = OSAllocatedUnfairLock(initialState: NotificationStream(total: total))
        let http = HoldingHTTPClient(FakeHTTPClient { request in
            if overtaken == .failed, timestampParameter(request, "start") == oldCursor { return .failure }
            return stream.withLock { $0 }.responder()(request)
        })
        let model = makeModel(http)
        await model.onAppear()

        http.holdNotificationPages = true
        defer { http.release() }
        let old = Task { await model.loadMore() }
        try await http.waitUntilHeld()
        stream.withLock { $0 = refreshed }
        await model.refresh()
        #expect(model.items.map(\.timestamp) == Array(all.prefix(perPage)))
        #expect(!model.isLoadingMore, "the page under way does not hold up the new list")

        let new = Task { await model.loadMore() }
        try await http.waitUntilHeld(2)
        http.releaseFirst()
        await old.value
        #expect(model.items.map(\.timestamp) == Array(all.prefix(perPage)), "the old page was dropped")
        #expect(!model.reachedEnd)
        #expect(model.pagingError == nil)
        #expect(model.isLoadingMore, "the new list's own page is still under way")

        http.release()
        await new.value
        #expect(!model.isLoadingMore)
        for _ in 0..<10 { await model.loadMore() }
        #expect(model.items.map(\.timestamp) == all, "no gap")
        #expect(model.reachedEnd)
    }

    /// The page has landed, with the first row the filter shows, and only its actors are still loading.
    @Test(.timeLimit(.minutes(1))) func aFilteredLoadStopsWhenARefreshReplacesTheListWhileActorsLoad() async {
        let answers = NotificationStream(total: 3 * perPage, type: { $0 == NexusPolicy.notificationsPerPage + 5 ? "follow" : "mention" }).responder()
        let olderPagesFail = OSAllocatedUnfairLock(initialState: false)
        let http = FakeHTTPClient { request in
            if timestampParameter(request, "start") != nil, olderPagesFail.withLock({ $0 }) { return .failure }
            return answers(request)
        }
        let model = makeModel(http)
        model.typeFilter = "follow"
        await model.onAppear()

        http.hold { $0.url?.path.hasSuffix("/v1/stream/users/by_ids") == true }
        let old = Task { await model.loadMore() }
        await http.waitUntilHeld(1)
        #expect(model.visible.count == 1)
        await model.refresh()
        #expect(model.visible.isEmpty, "as many as when the old load began")

        olderPagesFail.withLock { $0 = true }
        await model.loadMore()
        #expect(model.pagingError == .network)
        let requests = notificationRequests(http)

        olderPagesFail.withLock { $0 = false }
        http.releaseHeld()
        await old.value
        #expect(model.pagingError == .network, "the new list's own error stays")
        #expect(notificationRequests(http) == requests, "the old load asks for nothing more")
        #expect(model.items.count == perPage)
    }

    @Test func aFailedRefreshLeavesTheListAndThePageUnderWay() async throws {
        let answers = NotificationStream(total: 3 * perPage).responder()
        let isDown = OSAllocatedUnfairLock(initialState: false)
        let http = HoldingHTTPClient(FakeHTTPClient { request in isDown.withLock { $0 } ? .failure : answers(request) })
        let model = makeModel(http)
        await model.onAppear()

        http.holdNotificationPages = true
        defer { http.release() }
        let paging = Task { await model.loadMore() }
        try await http.waitUntilHeld()
        isDown.withLock { $0 = true }
        await model.refresh()
        #expect(model.items.count == perPage)
        #expect(model.isLoadingMore)

        isDown.withLock { $0 = false }
        http.release()
        await paging.value
        #expect(model.items.count == listed(pages: 2), "the page still landed")
        #expect(!model.isLoadingMore)
    }

    @Test func onlyTheLastVisibleRowPages() async {
        let http = FakeHTTPClient(NotificationStream(total: 3 * perPage).responder())
        let model = makeModel(http)
        await model.onAppear()
        #expect(model.items.count == perPage)
        #expect(notificationRequests(http) == 1)

        for item in model.items.dropLast() { await model.loadMoreIfNeeded(currentItem: item) }
        #expect(notificationRequests(http) == 1, "rows above the last one never page")
        #expect(model.items.count == perPage)

        await model.loadMoreIfNeeded(currentItem: model.items[model.items.count - 1])
        #expect(notificationRequests(http) == 2)
        #expect(model.items.count == listed(pages: 2))
        #expect(!model.reachedEnd)
    }

    @Test func aFilteredViewPagesFromItsOwnLastRowNotFromTheLoadedTail() async throws {
        // Every 4th entry is a follow; the loaded tail (a mention) is hidden by the follow filter.
        let http = FakeHTTPClient(NotificationStream(total: 3 * perPage, type: { $0 % 4 == 0 ? "follow" : "mention" }).responder())
        let model = makeModel(http)
        await model.onAppear()
        model.typeFilter = "follow"
        let lastVisible = try #require(model.visible.last)
        let tail = try #require(model.items.last)
        #expect(tail.id != lastVisible.id && tail.body.type == "mention")

        await model.loadMoreIfNeeded(currentItem: tail)
        #expect(notificationRequests(http) == 1, "a row the filter hides never asks for a page")
        await model.loadMoreIfNeeded(currentItem: model.visible[0])
        #expect(notificationRequests(http) == 1, "nor does a visible row above the last one")

        await model.loadMoreIfNeeded(currentItem: lastVisible)
        #expect(notificationRequests(http) == 2, "the last visible row does, so a filtered list keeps going")
        #expect(model.items.count == listed(pages: 2))
        #expect(model.visible.count == model.items.filter { $0.body.type == "follow" }.count)
    }

    @Test func aFilteredRowKeepsFetchingPastPagesThatShowNothingNew() async throws {
        // Follows only at the very top and at index 50; pages 2 and 3 hold one page of nothing, then the match.
        let http = FakeHTTPClient(NotificationStream(total: 4 * perPage, type: { $0 < 4 || $0 == 2 * perPage + 10 ? "follow" : "mention" }).responder())
        let model = makeModel(http)
        await model.onAppear()
        model.typeFilter = "follow"
        #expect(model.visible.count == 4)

        await model.loadMoreIfNeeded(currentItem: try #require(model.visible.last))
        #expect(model.visible.count == 5, "it went on until the next row the filter shows")
        #expect(notificationRequests(http) == 3, "page 2 added nothing visible, page 3 brought the follow; then it stopped")
        #expect(!model.reachedEnd)
    }

    @Test func aFilterThatShowsNothingYetPagesOnByItselfUntilARowLands() async {
        // One "repost", in the third page; nothing before it matches the filter.
        let http = FakeHTTPClient(NotificationStream(total: 4 * perPage, type: { $0 == 2 * perPage + 5 ? "repost" : "mention" }).responder())
        let model = makeModel(http)
        await model.onAppear()
        model.typeFilter = "repost"
        #expect(model.visible.isEmpty)

        await model.fillVisibleRows()
        #expect(model.visible.count == 1)
        #expect(model.items.count == listed(pages: 3))
        #expect(notificationRequests(http) == 3)

        await model.fillVisibleRows()
        #expect(notificationRequests(http) == 3, "with a row on screen the rows page, not the fill")
    }

    @Test func aFilterThatMatchesNothingStopsAtTheEndOfTheStream() async {
        let http = FakeHTTPClient(NotificationStream(total: 3 * perPage).responder())
        let model = makeModel(http)
        await model.onAppear()
        model.typeFilter = "repost"

        await model.fillVisibleRows()
        #expect(model.visible.isEmpty)
        #expect(model.reachedEnd)
        #expect(model.items.count == 3 * perPage)
        let requests = notificationRequests(http)
        #expect(requests == 4, "three full pages and the short one that ends the stream")

        await model.fillVisibleRows()
        #expect(notificationRequests(http) == requests, "the end is final")
    }

    @Test func aFilterThatStillShowsRowsLeavesPagingToTheRows() async {
        let http = FakeHTTPClient(NotificationStream(total: 3 * perPage, type: { $0 % 4 == 0 ? "follow" : "mention" }).responder())
        let model = makeModel(http)
        await model.onAppear()
        model.typeFilter = "follow"
        await model.fillVisibleRows()
        #expect(notificationRequests(http) == 1, "nothing fetches on its own while the list has rows")
        #expect(model.items.count == perPage)
    }

    @Test func noFilterNeverFetchesWithoutARow() async {
        let http = FakeHTTPClient(NotificationStream(total: 5 * perPage).responder())
        let model = makeModel(http)
        await model.onAppear()
        await model.fillVisibleRows()
        await model.fillVisibleRows()
        #expect(notificationRequests(http) == 1, "opening the tab loads one page, not the history")
    }

    @Test func reachedEndStopsPaging() async {
        let http = FakeHTTPClient(NotificationStream(total: perPage + 5).responder())
        let model = makeModel(http)
        await model.onAppear()
        #expect(!model.reachedEnd, "a full first page may have more")

        await model.loadMoreIfNeeded(currentItem: model.items[model.items.count - 1])
        #expect(model.items.count == perPage + 5)
        #expect(model.reachedEnd, "a short page is the end")
        let requests = notificationRequests(http)

        await model.loadMoreIfNeeded(currentItem: model.items[model.items.count - 1])
        await model.loadMore()
        await model.fillVisibleRows()
        #expect(notificationRequests(http) == requests, "nothing more is requested once the stream ended")
    }

    @Test func aPageWithNothingNewAfterTheLastOneEndsPagingToo() async {
        let http = FakeHTTPClient(NotificationStream(total: perPage).responder())
        let model = makeModel(http)
        await model.onAppear()
        await model.loadMore()
        #expect(model.reachedEnd)
        #expect(model.items.count == perPage)
    }

    @Test func aRowThatScrollsAwayMidRequestDoesNotEndPagingOrLoseThePage() async throws {
        let stream = NotificationStream(total: 3 * perPage)
        let http = HoldingHTTPClient(FakeHTTPClient(stream.responder()))
        let repository = NexusRepository(client: NexusClient(http: http), endpoints: NexusEndpoints(configuration: .production), cache: .inMemoryOnly())
        let model = NotificationsModel(repository: repository, pubky: viewer, defaults: nil)
        await model.onAppear()

        http.holdNotificationPages = true
        defer { http.release() }
        let last = model.items[model.items.count - 1]
        let rowTask = Task { await model.loadMoreIfNeeded(currentItem: last) }
        try await http.waitUntilHeld()
        rowTask.cancel() // the lazy row left the screen
        http.release()
        await rowTask.value

        #expect(model.items.count == listed(pages: 2), "the page still landed")
        #expect(!model.reachedEnd, "a cancelled row is not the end of the stream")
        #expect(!model.isLoadingMore)
    }

    @Test func actorsAreLoadedOncePerNewActorNotOncePerPage() async {
        let http = FakeHTTPClient(NotificationStream(total: 4 * perPage).responder())
        let model = makeModel(http)
        await model.onAppear()
        #expect(actorRequests(http) == 1)
        #expect(model.actors[author]?.name == "Fixture Author")

        await model.loadMore()
        await model.loadMore()
        #expect(model.items.count == listed(pages: 3))
        #expect(actorRequests(http) == 1, "every page shows the same actor: no further request")
    }

    @Test func anActorNexusDoesNotKnowIsNotAskedForAgain() async {
        let unknown = "zm5a38z6ijwqhwmhgbnt91a8bb5hg9fir39rqmxmi1jc5uitezxy"
        let base = NotificationStream(total: 3 * perPage).responder()
        let http = FakeHTTPClient { request in
            guard let url = request.url else { return base(request) }
            if url.path.hasSuffix("/notifications") {
                // The same unknown actor on every entry.
                guard case .http(let status, let body) = base(request), var rows = (try? JSONSerialization.jsonObject(with: body)) as? [[String: Any]] else { return base(request) }
                for index in rows.indices { rows[index]["body"] = ["type": "follow", "followed_by": unknown] }
                return .http(status: status, body: NexusFixtures.data(rows))
            }
            if url.path.hasSuffix("/v1/stream/users/by_ids") { return .http(status: 200, body: NexusFixtures.data([Any]())) }
            return base(request)
        }
        let model = makeModel(http)
        await model.onAppear()
        await model.loadMore()
        await model.loadMore()
        #expect(actorRequests(http) == 1)
        #expect(model.items.count == listed(pages: 3))
    }

    @Test func actorsAreLoadedForTheRowsTheFilterShowsAndLaterForTheOthers() async {
        let stream = NotificationStream(total: perPage, type: { $0 % 2 == 0 ? "follow" : "mention" }, followedBy: viewer).responder()
        // Answer only the users asked for, as Nexus does.
        let http = FakeHTTPClient { request in
            guard request.url?.path.hasSuffix("/v1/stream/users/by_ids") == true,
                  let body = request.httpBody.flatMap({ try? JSONSerialization.jsonObject(with: $0) as? [String: Any] }),
                  let ids = body["user_ids"] as? [String]
            else { return stream(request) }
            return .http(status: 200, body: NexusFixtures.data(ids.map { NexusFixtures.userJSON(id: $0, name: "User \($0.prefix(4))") }))
        }
        let model = makeModel(http)
        model.typeFilter = "follow"
        await model.onAppear()
        #expect(requestedActorIDs(http) == [[viewer]], "hidden mentions are by another actor, not asked for yet")

        model.typeFilter = nil
        await model.fillVisibleRows()
        #expect(requestedActorIDs(http) == [[viewer], [author]], "showing everything asks for the rest once")
        await model.fillVisibleRows()
        #expect(actorRequests(http) == 2)
    }

    @Test func markSeenDoesNotMoveWhenOnlyOlderPagesArrive() async {
        let defaults = UserDefaults(suiteName: "notifications-paging-\(UUID().uuidString)")
        let repository = NexusRepository(client: NexusClient(http: FakeHTTPClient(NotificationStream(total: 3 * perPage).responder())), endpoints: NexusEndpoints(configuration: .production), cache: .inMemoryOnly())
        let model = NotificationsModel(repository: repository, pubky: viewer, defaults: defaults)
        await model.onAppear()
        model.markSeen()
        let seen = model.lastSeen
        #expect(seen == NotificationStream.timestamp(0))

        await model.loadMore()
        model.markSeen()
        #expect(model.lastSeen == seen)
        #expect(model.unreadCount == 0, "older pages are never unread")
    }
}

/// Holds the requests for older notification pages until released, so a test can cancel the caller or refresh the list
/// while one is in flight. Like `URLSession`, a cancelled caller sees `URLError.cancelled`.
private final class HoldingHTTPClient: HTTPClient, @unchecked Sendable {
    private let inner: FakeHTTPClient
    private let lock = NSLock()
    private var continuations: [CheckedContinuation<Void, Never>] = []
    private var hold = false

    init(_ inner: FakeHTTPClient) { self.inner = inner }

    var holdNotificationPages: Bool {
        get { lock.withLock { hold } }
        set { lock.withLock { hold = newValue } }
    }

    func data(for request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        if holdNotificationPages, request.url?.path.hasSuffix("/notifications") == true, timestampParameter(request, "start") != nil {
            await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
                // Checked again under the lock that registers it: after a `release()` nothing would resume it.
                let isHeld = lock.withLock { () -> Bool in
                    if hold { continuations.append(continuation) }
                    return hold
                }
                if !isHeld { continuation.resume() }
            }
            if Task.isCancelled { throw URLError(.cancelled) }
        }
        return try await inner.data(for: request)
    }

    /// The expected requests never reached the client.
    struct NeverHeld: Error {}

    func waitUntilHeld(_ count: Int = 1) async throws {
        for _ in 0..<400 {
            if lock.withLock({ continuations.count >= count }) { return }
            try await Task.sleep(for: .milliseconds(5))
        }
        throw NeverHeld()
    }

    /// Lets the request held longest go on; later ones are still held.
    func releaseFirst() {
        let first = lock.withLock { () -> CheckedContinuation<Void, Never>? in
            continuations.isEmpty ? nil : continuations.removeFirst()
        }
        first?.resume()
    }

    func release() {
        let held = lock.withLock { () -> [CheckedContinuation<Void, Never>] in
            hold = false
            defer { continuations = [] }
            return continuations
        }
        for continuation in held { continuation.resume() }
    }
}
