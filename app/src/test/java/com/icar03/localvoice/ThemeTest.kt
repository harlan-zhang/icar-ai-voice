package com.icar03.localvoice

import com.icar03.localvoice.ui.AppTheme
import com.icar03.localvoice.ui.ThemeMode
import com.icar03.localvoice.ui.resolveDayTheme
import java.io.File
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class ThemeTest {
    @Test fun automaticUsesHalfOpenDaytimeWindow() {
        assertFalse(resolveDayTheme(6, 29))
        assertTrue(resolveDayTheme(6, 30))
        assertTrue(resolveDayTheme(18, 29))
        assertFalse(resolveDayTheme(18, 30))
        assertFalse(ThemeMode.AUTO.isDay(LocalTime.MIDNIGHT))
        assertTrue(ThemeMode.AUTO.isDay(LocalTime.NOON))
    }

    @Test fun fixedModesIgnoreDeviceTime() {
        for (hour in 0..23) {
            assertTrue(ThemeMode.DAY.isDay(LocalTime.of(hour, 0)))
            assertFalse(ThemeMode.NIGHT.isDay(LocalTime.of(hour, 0)))
        }
    }

    @Test fun semanticColorPairsFollowFigma() {
        fun colors(p: com.icar03.localvoice.ui.Palette) = with(p) {
            listOf(canvas, card, secondary, rail, selected, ink, muted, action, from, to,
                onAction, ready, success, mint, sun, honey, danger, rose, blue, sky, shadow, glow, clear, wash, white)
                .joinToString(" ") { it.toUInt().toString(16).padStart(8, '0') }
        }
        assertEquals("fff2f6fb ffffffff ffebf1f8 fffcfdff ffe0f2fe ff0f172a ff64748b ff036bb1 ff0284c7 ff2563eb ffffffff ff0f997f ff07735f ffe4f8f2 ffc7710d fffff2dc ffc34151 fffff0f2 ff226be4 ffe7f1ff 0f234d83 388cd9ff 0059c9fa fff6faff ffffffff", colors(AppTheme.day))
        assertEquals("ff09111e ff121e30 ff18273d ff0f1929 ff16334a fff1f7ff ff8fa6be ff69dff9 ff5be2f8 ff3b82f6 ff061a33 ff47ddb6 ff59dab6 ff123939 ffffc071 ff3a2b20 ffff8a93 ff361e2b ff72abff ff192f50 42030812 2e0b82bd 000b82bd ff152337 ffffffff", colors(AppTheme.night))
    }

    @Test fun primaryDestinationsKeepTheDrivingGroupFirst() {
        assertEquals(listOf("语音助手", "快捷组合", "常用地点", "设置", "赞助支持"), Tab.entries.map { it.title })
        assertEquals(R.drawable.ic_sponsor, Tab.SPONSOR.symbol)
    }

    @Test fun sponsorChannelsReferenceDistinctPackagedImages() {
        val files = listOf("sponsor_qr.jpg", "sponsor_alipay_qr.jpg")
        assertEquals(listOf(R.drawable.sponsor_qr, R.drawable.sponsor_alipay_qr), SponsorChannel.entries.map { it.qr })
        val images = files.map { File("src/main/res/drawable-nodpi", it).readBytes() }
        assertFalse(images.first().contentEquals(images.last()))
        for (image in images) {
            assertTrue(image.size > 1024)
            assertEquals(0xFF, image[0].toInt() and 255)
            assertEquals(0xD8, image[1].toInt() and 255)
        }
    }
}
