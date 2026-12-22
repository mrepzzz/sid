import XCTest

final class GateTests: XCTestCase {
    let key = Data("12345678901234567890".utf8)
    let now: Int64 = 1_800_000_000

    func testAcceptsTheKeyOnce() {
        var g = Gate()
        XCTAssertEqual(g.attempt(key, Totp.code(key, at: now), at: now), .ok)
        XCTAssertEqual(g.attempt(key, Totp.code(key, at: now), at: now + 1), .wrong)
    }

    func testAcceptsTheKeyNextToNow() {
        var a = Gate(), b = Gate(), c = Gate()
        XCTAssertEqual(a.attempt(key, Totp.code(key, at: now - 30), at: now), .ok)
        XCTAssertEqual(b.attempt(key, Totp.code(key, at: now + 30), at: now), .ok)
        XCTAssertEqual(c.attempt(key, Totp.code(key, at: now - 90), at: now), .wrong)
    }

    func testSlowsDownGuessing() {
        var g = Gate()
        for _ in 0..<5 { XCTAssertEqual(g.attempt(key, "000000", at: now), .wrong) }
        XCTAssertEqual(g.attempt(key, Totp.code(key, at: now), at: now), .wait(seconds: 60))
        XCTAssertEqual(g.attempt(key, "000000", at: now + 60), .wrong)
        XCTAssertEqual(g.attempt(key, "000000", at: now + 60), .wait(seconds: 120))
        XCTAssertEqual(g.attempt(key, Totp.code(key, at: now + 180), at: now + 180), .ok)
        XCTAssertEqual(g.fails, 0)
    }

    func testPairingLinkRoundTrips() {
        XCTAssertEqual(Base32.encode(key), "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")
        XCTAssertEqual(Base32.encode(Data("foo".utf8)), "MZXW6")
        XCTAssertEqual(Pairing.parse(PairingLink.make(key, device: "Ana's iPhone")), .key(key))
    }
}
