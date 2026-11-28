package mx.xpulse.rutas.protocol

import java.nio.charset.Charset
import java.util.Locale

/** Raw, explicitly supplied frame components; names describe positions, not inferred meanings. */
data class FrameFields(
    val direction: String,
    val distanceText: String,
    val distanceMarker: String,
    val clockHour: String,
    val clockMarker: String,
    val clockMinute: String,
    val opaqueTimeField: String,
    val exitField: String,
    val endingMarker: String,
)

/** Payload and newline-framed CP-1252 text/bytes for local preview only. */
data class EncodedFrame(
    val payload: String,
    val text: String,
    val bytes: ByteArray,
)

/** Offline selector-191 assembly; this type has no BLE transport dependency. */
object FrameEncoder {
    private val windows1252: Charset = Charset.forName("windows-1252")

    /** Validates one frame's delimiters and observed suffix, then returns text and CP-1252 bytes. */
    fun encode(fields: FrameFields): EncodedFrame {
        val values = listOf(
            fields.direction,
            fields.distanceText,
            fields.distanceMarker,
            fields.clockHour,
            fields.clockMarker,
            fields.clockMinute,
            fields.opaqueTimeField,
            fields.exitField,
            fields.endingMarker,
        )
        require(values.none { '\r' in it || '\n' in it }) {
            "Frame fields must not contain carriage returns or line feeds."
        }
        require(fields.endingMarker == "0" || fields.endingMarker == "1") {
            "Ending marker must be one of the observed literals: 0 or 1."
        }

        val payload = buildString {
            append('1')
            append(fields.direction)
            append(fields.distanceText)
            append(fields.distanceMarker)
            append(fields.clockHour)
            append(fields.clockMarker)
            append(fields.clockMinute)
            append(fields.opaqueTimeField)
            append(fields.exitField)
            append(fields.endingMarker)
        }
        val text = "\n$payload\n"
        return EncodedFrame(
            payload = payload,
            text = text,
            bytes = text.toByteArray(windows1252),
        )
    }

    /** Formats bytes as uppercase, locale-independent, two-digit hexadecimal separated by spaces. */
    fun hex(bytes: ByteArray): String = bytes.joinToString(" ") {
        String.format(Locale.ROOT, "%02X", it.toInt() and 0xFF)
    }
}
