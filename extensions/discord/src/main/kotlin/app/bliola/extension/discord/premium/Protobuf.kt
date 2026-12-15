// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.premium

import java.io.ByteArrayOutputStream

// Top-level fields of a protobuf message, each holding its raw wire bytes (payload only for length-delimited).
internal class ProtoField(val number: Int, val type: Int, val value: ByteArray)

internal const val WIRE_VARINT = 0
internal const val WIRE_FIXED64 = 1
internal const val WIRE_LENGTH_DELIMITED = 2
internal const val WIRE_FIXED32 = 5

internal fun protoFields(message: ByteArray): List<ProtoField> = buildList {
    var at = 0
    fun varint(): Long {
        var value = 0L
        var shift = 0
        while (true) {
            if (at >= message.size || shift >= 64) error("truncated or malformed protobuf varint")
            val byte = message[at++].toInt()
            value = value or ((byte and 0x7F).toLong() shl shift)
            if (byte and 0x80 == 0) return value
            shift += 7
        }
    }
    while (at < message.size) {
        val tag = varint()
        val number = (tag ushr 3).toInt()
        if (number <= 0) error("invalid protobuf field number $number")
        val type = (tag and 7).toInt()
        val start = at
        val end = when (type) {
            WIRE_VARINT -> { varint(); at }
            WIRE_FIXED64 -> at + 8
            WIRE_LENGTH_DELIMITED -> {
                val length = varint()
                if (length < 0 || length > message.size - at) error("invalid protobuf length $length")
                at + length.toInt()
            }
            WIRE_FIXED32 -> at + 4
            else -> error("protobuf wire type $type is not supported")
        }
        if (end > message.size) error("truncated protobuf field $number")
        val valueStart = if (type == WIRE_LENGTH_DELIMITED) at else start
        add(ProtoField(number, type, message.copyOfRange(valueStart, end)))
        at = end
    }
}

internal fun protoMessage(fields: List<ProtoField>): ByteArray = ByteArrayOutputStream().apply {
    for (field in fields) {
        writeVarint((field.number.toLong() shl 3) or field.type.toLong())
        if (field.type == WIRE_LENGTH_DELIMITED) writeVarint(field.value.size.toLong())
        write(field.value)
    }
}.toByteArray()

internal fun messageField(number: Int, fields: List<ProtoField>) =
    ProtoField(number, WIRE_LENGTH_DELIMITED, protoMessage(fields))

private fun ByteArrayOutputStream.writeVarint(value: Long) {
    var rest = value
    while (rest and 0x7FL.inv() != 0L) {
        write(((rest and 0x7F) or 0x80).toInt())
        rest = rest ushr 7
    }
    write(rest.toInt())
}

private const val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
private val BASE64_DECODE = IntArray(128) { -1 }.apply {
    for (i in BASE64_ALPHABET.indices) this[BASE64_ALPHABET[i].code] = i
}

internal fun encodeBase64(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    val out = StringBuilder(((bytes.size + 2) / 3) * 4)
    var i = 0
    while (i < bytes.size) {
        val b0 = bytes[i].toInt() and 0xFF
        val has1 = i + 1 < bytes.size
        val has2 = i + 2 < bytes.size
        val b1 = if (has1) bytes[i + 1].toInt() and 0xFF else 0
        val b2 = if (has2) bytes[i + 2].toInt() and 0xFF else 0
        out.append(BASE64_ALPHABET[b0 ushr 2])
        out.append(BASE64_ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
        out.append(if (has1) BASE64_ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
        out.append(if (has2) BASE64_ALPHABET[b2 and 0x3F] else '=')
        i += 3
    }
    return out.toString()
}

internal fun decodeBase64(text: String): ByteArray {
    val out = ByteArrayOutputStream((text.length * 3) / 4)
    var buffer = 0
    var bits = 0
    for (ch in text) {
        if (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t') continue
        if (ch == '=') break
        val code = ch.code
        val value = if (code < BASE64_DECODE.size) BASE64_DECODE[code] else -1
        if (value < 0) error("invalid base64 character")
        buffer = (buffer shl 6) or value
        bits += 6
        if (bits >= 8) {
            bits -= 8
            out.write((buffer ushr bits) and 0xFF)
        }
    }
    return out.toByteArray()
}
