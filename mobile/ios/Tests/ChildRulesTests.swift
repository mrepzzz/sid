import FamilyControls
import XCTest

final class ChildRulesTests: XCTestCase {
    func testBedtimeAcrossMidnight() {
        let b = Bedtime(on: true, from: 21 * 60, until: 6 * 60)
        XCTAssertTrue(Rules.inBedtime(b, minuteOfDay: 21 * 60))
        XCTAssertTrue(Rules.inBedtime(b, minuteOfDay: 2 * 60))
        XCTAssertFalse(Rules.inBedtime(b, minuteOfDay: 6 * 60))
        XCTAssertFalse(Rules.inBedtime(b, minuteOfDay: 12 * 60))
        var off = b
        off.on = false
        XCTAssertFalse(Rules.inBedtime(off, minuteOfDay: 2 * 60))
        XCTAssertTrue(Rules.inBedtime(Bedtime(on: true, from: 13 * 60, until: 15 * 60), minuteOfDay: 14 * 60))
    }

    func testWords() {
        XCTAssertEqual(Rules.clock(21 * 60), "9:00 PM")
        XCTAssertEqual(Rules.clock(30), "12:30 AM")
        XCTAssertEqual(Rules.duration(90), "1 hr 30 min")
        XCTAssertEqual(Rules.duration(45), "45 min")
    }

    func testThreshold() {
        XCTAssertEqual(Rules.threshold(90), DateComponents(hour: 1, minute: 30))
        XCTAssertEqual(Rules.threshold(30), DateComponents(hour: 0, minute: 30))
    }

    func testSavesAndLoads() throws {
        var c = ChildConfig()
        c.limits = [Limit(selection: FamilyActivitySelection(), minutes: 60)]
        c.bedtime = Bedtime(on: true, from: 20 * 60, until: 7 * 60)
        c.blockInstalls = true
        let back = try JSONDecoder().decode(ChildConfig.self, from: JSONEncoder().encode(c))
        XCTAssertEqual(back.limits.map(\.minutes), [60])
        XCTAssertEqual(back.limits.map(\.id), c.limits.map(\.id))
        XCTAssertEqual(back.bedtime, c.bedtime)
        XCTAssertTrue(back.blockInstalls)
        XCTAssertTrue(back.limits[0].activity.rawValue.hasPrefix("limit."))
    }
}
