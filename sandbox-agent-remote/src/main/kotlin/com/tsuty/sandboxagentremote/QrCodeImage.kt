package com.tsuty.sandboxagentremote

import io.nayuki.qrcodegen.QrCode
import java.awt.Color
import java.awt.image.BufferedImage

/** The QR code of the pairing address, black on white whatever the theme, so every camera reads it. */
object QrCodeImage {

    /** The quiet zone around the code, in modules, as the standard asks. */
    const val BORDER = 4

    fun of(text: String, moduleSize: Int): BufferedImage {
        val code = QrCode.encodeText(text, QrCode.Ecc.MEDIUM)
        val size = (code.size + BORDER * 2) * moduleSize
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, size, size)
            graphics.color = Color.BLACK
            for (y in 0 until code.size) {
                for (x in 0 until code.size) {
                    if (code.getModule(x, y)) {
                        graphics.fillRect((x + BORDER) * moduleSize, (y + BORDER) * moduleSize, moduleSize, moduleSize)
                    }
                }
            }
        } finally {
            graphics.dispose()
        }
        return image
    }
}
