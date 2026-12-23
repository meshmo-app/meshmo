package com.bitchat.android.brand

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Display rules of the antenna screens and of the delivery route under a message. */
class MeshmoAntennaTest {
    private val pending = MeshmoRouteRecord(antenna = MeshmoRouteRecord.Antenna.PENDING)
    private val byAntenna = MeshmoRouteRecord(antenna = MeshmoRouteRecord.Antenna.DELIVERED)
    private val byBluetooth = MeshmoRouteRecord(bluetooth = true)

    @Test
    fun `signal strength reads as very close or farther away`() {
        assertEquals(MeshmoAntennaRules.Proximity.NEAR, MeshmoAntennaRules.proximity(-40))
        assertEquals(MeshmoAntennaRules.Proximity.NEAR, MeshmoAntennaRules.proximity(MeshmoAntennaRules.NEAR_RSSI_DBM))
        assertEquals(MeshmoAntennaRules.Proximity.FAR, MeshmoAntennaRules.proximity(MeshmoAntennaRules.NEAR_RSSI_DBM - 1))
        assertEquals(MeshmoAntennaRules.Proximity.FAR, MeshmoAntennaRules.proximity(-95))
    }

    @Test
    fun `an antenna advertises the UART service or an RNode name`() {
        val uart = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val other = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        assertEquals(uart, MeshmoAntennaRules.UART_SERVICE)
        assertTrue(MeshmoAntennaRules.isAntenna(null, listOf(other, uart)))
        assertTrue(MeshmoAntennaRules.isAntenna("RNode 3F2A", emptyList()))
        assertFalse(MeshmoAntennaRules.isAntenna("Headphones", listOf(other)))
        assertFalse(MeshmoAntennaRules.isAntenna(null, emptyList()))
        assertFalse(MeshmoAntennaRules.isAntenna("My RNode", emptyList()))
    }

    @Test
    fun `a sensor with the UART service and its own name is not an antenna`() {
        val uart = listOf(MeshmoAntennaRules.UART_SERVICE)
        assertFalse(MeshmoAntennaRules.isAntenna("Ruuvi 09A1", uart))
        assertTrue(MeshmoAntennaRules.isAntenna("RNode 3F2A", uart))
        assertTrue(MeshmoAntennaRules.isAntenna(" ", uart))
        assertTrue(MeshmoAntennaRules.isOtherDevice("Ruuvi 09A1"))
        assertFalse(MeshmoAntennaRules.isOtherDevice("RNode 3F2A"))
        assertFalse(MeshmoAntennaRules.isOtherDevice(null))
        assertFalse(MeshmoAntennaRules.isOtherDevice(" "))
    }

    @Test
    fun `an antenna without a name is shown with the end of its address`() {
        assertEquals("RNode 3F2A", MeshmoAntennaRules.displayName("RNode 3F2A", "AA:BB:CC:DD:EE:FF"))
        assertEquals("RNode EEFF", MeshmoAntennaRules.displayName(null, "AA:BB:CC:DD:EE:FF"))
        assertEquals("RNode EEFF", MeshmoAntennaRules.displayName("  ", "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun `radio state maps to linked, searching, out of range`() {
        val grace = MeshmoAntennaRules.SEARCH_GRACE_MS
        assertEquals(MeshmoAntennaRules.LinkState.LINKED, MeshmoAntennaRules.linkState(MeshmoLxmf.Radio.ONLINE, Long.MAX_VALUE))
        assertEquals(MeshmoAntennaRules.LinkState.SEARCHING, MeshmoAntennaRules.linkState(MeshmoLxmf.Radio.CONNECTING, 0))
        assertEquals(MeshmoAntennaRules.LinkState.SEARCHING, MeshmoAntennaRules.linkState(MeshmoLxmf.Radio.CONFIGURING, grace - 1))
        assertEquals(MeshmoAntennaRules.LinkState.OUT_OF_RANGE, MeshmoAntennaRules.linkState(MeshmoLxmf.Radio.CONNECTING, grace))
        assertEquals(MeshmoAntennaRules.LinkState.OUT_OF_RANGE, MeshmoAntennaRules.linkState(MeshmoLxmf.Radio.NONE, Long.MAX_VALUE))
        assertEquals(MeshmoAntennaRules.LinkState.SEARCHING, MeshmoAntennaRules.linkState(MeshmoLxmf.Radio.NONE, 0))
        assertEquals(
            MeshmoAntennaRules.LinkState.BLUETOOTH_UNAVAILABLE,
            MeshmoAntennaRules.linkState(MeshmoLxmf.Radio.UNAVAILABLE, 0),
        )
    }

    @Test
    fun `airtime gauge is clamped to the 10 percent limit`() {
        assertEquals(0f, MeshmoAntennaRules.airtimeFraction(0.0), 0f)
        assertEquals(0.2f, MeshmoAntennaRules.airtimeFraction(2.0), 0.0001f)
        assertEquals(1f, MeshmoAntennaRules.airtimeFraction(10.0), 0f)
        assertEquals(1f, MeshmoAntennaRules.airtimeFraction(37.5), 0f)
        assertEquals(0f, MeshmoAntennaRules.airtimeFraction(-3.0), 0f)
        assertEquals(0f, MeshmoAntennaRules.airtimeFraction(Double.NaN), 0f)
        assertEquals(0f, MeshmoAntennaRules.airtimeFraction(5.0, limit = 0.0), 0f)
        assertEquals(2, MeshmoAntennaRules.airtimePercent(2.4))
        assertEquals(0, MeshmoAntennaRules.airtimePercent(-1.0))
        assertEquals(100, MeshmoAntennaRules.airtimePercent(250.0))
        assertEquals(10, MeshmoAntennaRules.airtimePercent(MeshmoRadioProfile.AIRTIME_LIMIT_LONG))
    }

    @Test
    fun `values the radio did not report stay hidden`() {
        assertNull(MeshmoAntennaRules.battery(-1))
        assertNull(MeshmoAntennaRules.battery(101))
        assertEquals(82, MeshmoAntennaRules.battery(82))
        assertEquals(0, MeshmoAntennaRules.battery(0))
        assertNull(MeshmoAntennaRules.airtime(-1.0))
        assertNull(MeshmoAntennaRules.airtime(Double.NaN))
        assertEquals(0.0, MeshmoAntennaRules.airtime(0.0)!!, 0.0)
    }

    @Test
    fun `route line follows the delivery and the route record`() {
        assertNull(MeshmoRouteRules.label(delivered = true, record = null))
        assertNull(MeshmoRouteRules.label(delivered = false, record = null))
        assertEquals(MeshmoRouteLabel.ANTENNA_PENDING, MeshmoRouteRules.label(false, pending))
        assertEquals(MeshmoRouteLabel.DELIVERED_ANTENNA, MeshmoRouteRules.label(true, byAntenna))
        assertEquals(MeshmoRouteLabel.DELIVERED_BLUETOOTH, MeshmoRouteRules.label(true, byBluetooth))
        // Sent over Bluetooth but not acknowledged yet: nothing to claim.
        assertNull(MeshmoRouteRules.label(false, byBluetooth))
        // Acknowledged over Bluetooth while the antenna copy is still on its way.
        assertEquals(MeshmoRouteLabel.DELIVERED_BLUETOOTH, MeshmoRouteRules.label(true, pending.copy(bluetooth = true)))
        // Acknowledged by an unknown route (Internet, or a queued message): no claim either.
        assertNull(MeshmoRouteRules.label(true, pending))
        assertNull(MeshmoRouteRules.label(true, MeshmoRouteRecord(antenna = MeshmoRouteRecord.Antenna.NOT_USED)))
    }

    @Test
    fun `route log keeps the first route that delivered`() {
        val log = MeshmoRouteLog()
        log.routed("a", bluetooth = true)
        log.antennaQueued("a")
        assertEquals(MeshmoRouteLabel.DELIVERED_BLUETOOTH, MeshmoRouteRules.label(true, log.snapshot()["a"]))
        // The antenna confirms after Bluetooth already did: Bluetooth stays the route.
        log.antennaResult("a", delivered = true, alreadyDelivered = true)
        assertEquals(MeshmoRouteLabel.DELIVERED_BLUETOOTH, MeshmoRouteRules.label(true, log.snapshot()["a"]))

        log.antennaQueued("b")
        assertEquals(MeshmoRouteLabel.ANTENNA_PENDING, MeshmoRouteRules.label(false, log.snapshot()["b"]))
        log.antennaResult("b", delivered = true, alreadyDelivered = false)
        assertEquals(MeshmoRouteLabel.DELIVERED_ANTENNA, MeshmoRouteRules.label(true, log.snapshot()["b"]))
        // A late duplicate hand-off never turns a delivered message back to pending.
        log.antennaQueued("b")
        assertEquals(MeshmoRouteLabel.DELIVERED_ANTENNA, MeshmoRouteRules.label(true, log.snapshot()["b"]))

        log.antennaQueued("c")
        log.antennaResult("c", delivered = false, alreadyDelivered = false)
        assertNull(MeshmoRouteRules.label(false, log.snapshot()["c"]))
    }

    @Test
    fun `route log is bounded and drops the oldest ids`() {
        val log = MeshmoRouteLog(capacity = 2)
        assertEquals(emptyList<String>(), log.routed("a", true))
        assertEquals(emptyList<String>(), log.routed("b", true))
        // Touching "a" makes "b" the oldest.
        assertEquals(emptyList<String>(), log.antennaQueued("a"))
        assertEquals(listOf("b"), log.routed("c", true))
        assertEquals(setOf("a", "c"), log.snapshot().keys)
    }

    @Test
    fun `only delivered routes are stored, and they come back`() {
        assertNull(MeshmoRouteRules.encode(pending))
        assertNull(MeshmoRouteRules.encode(MeshmoRouteRecord()))
        assertEquals(byAntenna, MeshmoRouteRules.decode(MeshmoRouteRules.encode(byAntenna)!! + ":1700000000000"))
        assertEquals(byBluetooth, MeshmoRouteRules.decode(MeshmoRouteRules.encode(byBluetooth)!!))
        assertNull(MeshmoRouteRules.decode("x:1"))

        val log = MeshmoRouteLog(capacity = 2)
        val dropped = log.restore(mapOf("old" to "b:1", "new" to "a:3", "mid" to "b:2", "bad" to "?"))
        assertEquals(setOf("bad", "old"), dropped.toSet())
        assertEquals(mapOf("mid" to byBluetooth, "new" to byAntenna), log.snapshot())
    }

    @Test
    fun `header says by antenna when the latest completed exchange used it`() {
        fun last(vararg newestFirst: Boolean?) = MeshmoRouteRules.lastDeliveryByAntenna(newestFirst.asSequence())
        assertFalse(last())
        assertTrue(last(true, false))
        assertFalse(last(false, true))
        // Messages still on their way do not decide.
        assertTrue(last(null, null, true))
        assertFalse(last(null, false, true))

        // Mine: only an acknowledged message counts, by the route that delivered it.
        assertNull(MeshmoRouteRules.usedAntenna(mine = true, delivered = false, record = pending))
        assertEquals(true, MeshmoRouteRules.usedAntenna(mine = true, delivered = true, record = byAntenna))
        assertEquals(false, MeshmoRouteRules.usedAntenna(mine = true, delivered = true, record = byBluetooth))
        assertEquals(false, MeshmoRouteRules.usedAntenna(mine = true, delivered = true, record = null))
        // Theirs: by antenna only when it arrived that way first.
        assertEquals(true, MeshmoRouteRules.usedAntenna(mine = false, delivered = false, record = byAntenna))
        assertEquals(false, MeshmoRouteRules.usedAntenna(mine = false, delivered = false, record = null))
    }

    @Test
    fun `my address survives the QR code round trip`() {
        val publicKey = ByteArray(MeshmoLxmfAddressCodec.KEY_SIZE) { (it * 7 + 3).toByte() }
        val address = MeshmoLxmfAddress(MeshmoLxmfAddressCodec.deliveryHash(publicKey), publicKey)
        val text = MeshmoLxmfAddressCodec.qr(address)
        assertTrue(text.startsWith("meshmo://lxmf?d=${address.hex}&k="))

        // Same writer and format as the verification sheet's QR code.
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 520, 520)
        val read = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(MatrixSource(matrix)))).text
        assertEquals(text, read)
        assertEquals(address, MeshmoLxmfAddressCodec.parseQr(read))
    }

    @Test
    fun `a QR code that is not a consistent Meshmo address is refused`() {
        val publicKey = ByteArray(MeshmoLxmfAddressCodec.KEY_SIZE) { it.toByte() }
        val address = MeshmoLxmfAddress(MeshmoLxmfAddressCodec.deliveryHash(publicKey), publicKey)
        val text = MeshmoLxmfAddressCodec.qr(address)
        assertNull(MeshmoLxmfAddressCodec.parseQr("https://meshmo.app/antennes/"))
        assertNull(MeshmoLxmfAddressCodec.parseQr(text.replace("meshmo://", "bitchat://")))
        assertNull(MeshmoLxmfAddressCodec.parseQr(text.dropLast(1)))
        assertNull(MeshmoLxmfAddressCodec.parseQr("$text&x=1"))
        // A hash that does not belong to the key.
        val wrongHash = "0".repeat(32)
        assertNull(MeshmoLxmfAddressCodec.parseQr(text.replace(address.hex, wrongHash)))
    }

    /** Lets zxing read the matrix it has just written, without an Android bitmap. */
    private class MatrixSource(private val matrix: BitMatrix) : LuminanceSource(matrix.width, matrix.height) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            val line = row?.takeIf { it.size >= width } ?: ByteArray(width)
            for (x in 0 until width) line[x] = if (matrix[x, y]) 0 else 0xFF.toByte()
            return line
        }

        override fun getMatrix(): ByteArray =
            ByteArray(width * height) { if (matrix[it % width, it / width]) 0 else 0xFF.toByte() }
    }
}
