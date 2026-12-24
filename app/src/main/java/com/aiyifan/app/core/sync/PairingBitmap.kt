package com.aiyifan.app.core.sync

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

internal fun pairingBitmap(value: String, side: Int): Bitmap {
    val pixels = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, side, side)
    val colors = IntArray(side * side) { index ->
        if (pixels[index % side, index / side]) Color.BLACK else Color.WHITE
    }
    return Bitmap.createBitmap(colors, side, side, Bitmap.Config.RGB_565)
}
