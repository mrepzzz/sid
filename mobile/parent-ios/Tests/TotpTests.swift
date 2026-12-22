@testable import SIDParent
import XCTest

final class TotpTests: XCTestCase {
    let rfc = Data("12345678901234567890".utf8)

    func testRfc6238Vectors() {
        // RFC 6238 appendix B, SHA-1, last 6 of the 8 digits.
        XCTAssertEqual(Totp.code(rfc, at: 59), "287082")
        XCTAssertEqual(Totp.code(rfc, at: 1111111109), "081804")
        XCTAssertEqual(Totp.code(rfc, at: 1111111111), "050471")
        XCTAssertEqual(Totp.code(rfc, at: 1234567890), "005924")
        XCTAssertEqual(Totp.code(rfc, at: 2000000000), "279037")
        XCTAssertEqual(Totp.code(rfc, at: 20000000000), "353130")
    }

    func testCountdown() {
        XCTAssertEqual(Totp.secondsLeft(at: 60), 30)
        XCTAssertEqual(Totp.secondsLeft(at: 89), 1)
    }

    func testReadsSidsQrCode() {
        // The same link SID's setup shows (src/totp.rs, uri).
        let p = Pairing.parse("otpauth://totp/SID:Parent%20key?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=SID&algorithm=SHA1&digits=6&period=30")
        XCTAssertEqual(p, .key(rfc))
    }

    func testReadsATypedKey() {
        XCTAssertEqual(Pairing.parse("gezd gnbv gy3t qojq gezd gnbv gy3t qojq"), .key(rfc))
    }

    func testRefusesOtherCodes() {
        for bad in ["https://example.com", "otpauth://totp/X?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&digits=8",
                    "otpauth://hotp/X?secret=GEZDGNBVGY3TQOJQ", "ABC"] {
            if case .key = Pairing.parse(bad) { XCTFail(bad) }
        }
    }
}
