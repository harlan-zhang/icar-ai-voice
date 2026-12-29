package com.icar03.localvoice

import com.icar03.localvoice.map.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLocationTest {
    @Test fun cityReferenceExpiresAndCannotBecomeATrafficOrigin() {
        val now = 1_800_000_000_000L
        val ip = UserLocation(23.0, 113.7, "广东省", "东莞市", source = "ip", timestampMs = now)
        assertTrue(ip.validIp(now + 899_999))
        assertFalse(ip.validIp(now + 900_000))
        assertFalse(ip.isRecentDeviceFix(now))
        assertFalse(ip.copy(source = "saved").isRecentDeviceFix(now))
        val gps = ip.copy(source = "gps")
        assertTrue(gps.isRecentDeviceFix(now))
        assertFalse(gps.isRecentDeviceFix(now + 300_001))
        assertTrue(isFreshFix(now, now + 1_800_000, 1_800_000))
        assertFalse(isFreshFix(now, now + 1_800_001, 1_800_000))
        assertTrue("上次定位" in gps.description(now + 400_000))
    }

    @Test fun voiceQueriesPreserveExplicitCityAndUseIpForImplicitRegion() {
        val ip = UserLocation(23.0, 113.7, "广东省", "东莞市", source = "ip")
        assertEquals("万达", voiceSearchIntent("最近的万达", ip).keyword)
        assertEquals("充电站", voiceSearchIntent("附近充电站", ip).keyword)
        assertEquals("东莞市", voiceSearchIntent("远大", ip).targetCity)
        assertEquals("深圳市", voiceSearchIntent("深圳市万达", ip).targetCity)
    }

    @Test fun freshFixAllowsOneMinuteOfGpsClockSkewAndFiveMinutesOfAge() {
        val now = 1_800_000_000_000L
        assertTrue(isFreshFix(now + 3_000, now))
        assertTrue(isFreshFix(now + 60_000, now))
        assertFalse(isFreshFix(now + 60_001, now))
        assertTrue(isFreshFix(now, now))
        assertTrue(isFreshFix(now - 300_000, now))
        assertFalse(isFreshFix(now - 300_001, now))
    }
}
