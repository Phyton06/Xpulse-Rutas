package mx.xpulse.rutas.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FrameEncoderTest {
    private val fixture = FrameFields(
        direction = "I",
        distanceText = "00111",
        distanceMarker = "1",
        clockHour = "09",
        clockMarker = "A",
        clockMinute = "05",
        opaqueTimeField = "00M",
        exitField = "01",
        endingMarker = "1",
    )

    @Test
    fun encodesSyntheticFixtureInFieldOrderWithNewlineFramingAndCp1252Bytes() {
        val encoded = FrameEncoder.encode(fixture)

        assertEquals("1I00111109A0500M011", encoded.payload)
        assertEquals("\n1I00111109A0500M011\n", encoded.text)
        assertArrayEquals(
            byteArrayOf(
                0x0A,
                0x31,
                0x49,
                0x30,
                0x30,
                0x31,
                0x31,
                0x31,
                0x31,
                0x30,
                0x39,
                0x41,
                0x30,
                0x35,
                0x30,
                0x30,
                0x4D,
                0x30,
                0x31,
                0x31,
                0x0A,
            ),
            encoded.bytes,
        )
        assertEquals(
            "0A 31 49 30 30 31 31 31 31 30 39 41 30 35 30 30 4D 30 31 31 0A",
            FrameEncoder.hex(encoded.bytes),
        )
    }

    @Test
    fun encodesTheOtherObservedEndingMarkerWithoutChangingOtherFields() {
        val encoded = FrameEncoder.encode(fixture.copy(endingMarker = "0"))

        assertEquals("1I00111109A0500M010", encoded.payload)
        assertEquals(fixture.let { FrameEncoder.encode(it).payload.dropLast(1) }, encoded.payload.dropLast(1))
        assertEquals('\n', encoded.text.first())
        assertEquals('\n', encoded.text.last())
        assertEquals(0x0A, encoded.bytes.first().toInt() and 0xFF)
        assertEquals(0x0A, encoded.bytes.last().toInt() and 0xFF)
    }

    @Test
    fun encodesExtendedCharacterAsSingleWindows1252Byte() {
        val encoded = FrameEncoder.encode(fixture.copy(opaqueTimeField = "€"))

        assertEquals("\n1I00111109A05€011\n", encoded.text)
        assertEquals(0x80, encoded.bytes[14].toInt() and 0xFF)
    }

    @Test
    fun rejectsCarriageReturnAndLineFeedInEveryField() {
        val fields = listOf(
            "direction" to { value: String -> fixture.copy(direction = value) },
            "distanceText" to { value: String -> fixture.copy(distanceText = value) },
            "distanceMarker" to { value: String -> fixture.copy(distanceMarker = value) },
            "clockHour" to { value: String -> fixture.copy(clockHour = value) },
            "clockMarker" to { value: String -> fixture.copy(clockMarker = value) },
            "clockMinute" to { value: String -> fixture.copy(clockMinute = value) },
            "opaqueTimeField" to { value: String -> fixture.copy(opaqueTimeField = value) },
            "exitField" to { value: String -> fixture.copy(exitField = value) },
            "endingMarker" to { value: String -> fixture.copy(endingMarker = value) },
        )
        val delimiters = listOf("carriage return" to '\r', "line feed" to '\n')

        fields.forEach { (fieldName, updateField) ->
            delimiters.forEach { (delimiterName, delimiter) ->
                assertThrows(
                    "$fieldName must reject an embedded $delimiterName",
                    IllegalArgumentException::class.java,
                ) {
                    FrameEncoder.encode(updateField("before${delimiter}after"))
                }
            }
        }
    }

    @Test
    fun rejectsAnEndingMarkerOutsideTheObservedLiterals() {
        assertThrows(IllegalArgumentException::class.java) {
            FrameEncoder.encode(fixture.copy(endingMarker = "2"))
        }
    }

    @Test
    fun formatsEmptyHexInputAsAnEmptyString() {
        assertEquals("", FrameEncoder.hex(byteArrayOf()))
    }
}
