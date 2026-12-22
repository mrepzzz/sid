import XCTest

/// The same values as SID on the computer (src/remote.rs), so the two agree.
final class RemoteTests: XCTestCase {
    let link = RemoteLink(relay: "https://relay.example", key: Data(0..<32))

    func testMatchesTheComputer() {
        XCTAssertEqual(link.text, "https://relay.example#AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQTCQKRMFYYDENBWHA5DYPQ")
        XCTAssertEqual(link.mailbox, "0226413f066eee9c7a3fc31361a69804")
        let sealed = link.seal("rules", Data(#"{"seq":1}"#.utf8), nonce: Data(repeating: 7, count: 12))
        XCTAssertEqual(sealed, "BwcHBwcHBwcHBwcHolSsa1/Fssb8hpdcrReMtPi/+LxE/Jheag==")
        XCTAssertEqual(link.open("rules", sealed!), Data(#"{"seq":1}"#.utf8))
    }

    func testRefusesTheWrongKindOrKey() {
        let sealed = link.seal("rules", Data("hello".utf8))!
        XCTAssertNil(link.open("status", sealed))
        XCTAssertNil(RemoteLink(relay: link.relay, key: Data(repeating: 9, count: 32)).open("rules", sealed))
    }

    func testParsesLinks() {
        XCTAssertEqual(RemoteLink.parse(" https://relay.example/ # aaaqeayeaudaocajbifqydiob4ibceqtcqkrmfyydenbwha5dypq "), link)
        XCTAssertNil(RemoteLink.parse("https://relay.example"))
        XCTAssertNil(RemoteLink.parse("http://relay.example#AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQTCQKRMFYYDENBWHA5DYPQ"))
    }
}
