package com.tsuty.sandboxagentremote

import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QrCodeImageTest {

    @Test
    fun `a pairing address fits a small code with its quiet zone`() {
        val url = "http://192.168.100.200:65535/pair#" + "A".repeat(43)
        val image = QrCodeImage.of(url, moduleSize = 3)
        assertEquals(image.width, image.height)
        val modules = image.width / 3
        // Version 6 at most (41 modules) for an address like this, plus the border on both sides.
        assertEquals(0, image.width % 3)
        assertTrue(modules <= 41 + QrCodeImage.BORDER * 2)
        assertEquals(Color.WHITE.rgb, image.getRGB(0, 0), "the quiet zone is white")
        // The top left finder pattern starts right after the quiet zone.
        assertEquals(Color.BLACK.rgb, image.getRGB(QrCodeImage.BORDER * 3, QrCodeImage.BORDER * 3))
    }
}
