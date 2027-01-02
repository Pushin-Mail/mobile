package io.github.pushinmail.mobile

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import io.github.pushinmail.mobile.servers.decodeQr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrDecoderTest {
    private val size = 480
    private val stride = 512

    private fun image(text: String, dark: Byte, light: Byte): ByteArray {
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        return ByteArray(stride * size) { index ->
            val x = index % stride
            if (x < size && code[x, index / stride]) dark else light
        }
    }

    @Test
    fun `reads a pairing code from padded camera rows, dark or light`() {
        val text = pairingCodeText()
        assertEquals(text, decodeQr(image(text, 0, -1), stride, size, size))
        assertEquals(text, decodeQr(image(text, -1, 0), stride, size, size))
    }

    @Test
    fun `a picture without a code is not an error`() {
        assertNull(decodeQr(ByteArray(stride * size) { (it * 31).toByte() }, stride, size, size))
    }
}
