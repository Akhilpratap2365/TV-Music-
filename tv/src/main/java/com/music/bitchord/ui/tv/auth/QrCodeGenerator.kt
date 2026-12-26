package com.music.bitchord.ui.tv.auth

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * ISO/IEC 18004 QR Code Generator backed by ZXing core (already bundled in tv/build.gradle.kts).
 * Replaces the hand-rolled encoder whose Version 4-7 codes lacked multi-block Reed-Solomon
 * interleaving and could not be scanned by phone cameras.
 */
object QrCodeGenerator {

    /**
     * Generates a 2D boolean array representing the QR code matrix (true = dark, false = light).
     */
    fun encode(text: String): Array<BooleanArray> {
        val matrix = QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            0,
            0,
            mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 0,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            ),
        )
        val width = matrix.width
        val height = matrix.height
        return Array(height) { y ->
            BooleanArray(width) { x ->
                matrix.get(x, y)
            }
        }
    }
}
