// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import java.io.ByteArrayOutputStream

private const val VARINT = 0
private const val FIXED64 = 1
private const val LENGTH_DELIMITED = 2
private const val FIXED32 = 5
private const val MAX_VARINT_BYTES = 10
private const val MAX_FIELD_NUMBER = 536_870_911L

/** A field of a protobuf message: its [value] without tag and length, and its [bytes] as they are on the wire. */
internal class ProtoField(val number: Int, private val type: Int, private val value: ByteArray, val bytes: ByteArray) {
    val varint: Long
        get() {
            require(type == VARINT) { "field $number is no varint" }
            return value.foldIndexed(0L) { index, sum, byte -> sum or ((byte.toLong() and 0x7F) shl (7 * index)) }
        }

    /** The payload of a string or nested message. */
    val payload: ByteArray
        get() {
            require(type == LENGTH_DELIMITED) { "field $number is not length-delimited" }
            return value
        }
}

/**
 * The top-level fields of [message], whose [ProtoField.bytes] in a row are [message] again, also for fields the caller
 * doesn't know. Throws on a message it cannot read to its end.
 */
internal fun protoFields(message: ByteArray): List<ProtoField> = buildList {
    var at = 0
    fun varint(): Long {
        var value = 0L
        for (index in 0 until MAX_VARINT_BYTES) {
            require(at < message.size) { "the message ends inside a varint" }
            val byte = message[at++].toLong()
            value = value or ((byte and 0x7F) shl (7 * index))
            if (byte and 0x80 == 0L) return value
        }
        throw IllegalArgumentException("a varint is too long")
    }
    while (at < message.size) {
        val start = at
        val tag = varint()
        val number = tag ushr 3
        require(number in 1..MAX_FIELD_NUMBER) { "$number is no field number" }
        val type = (tag and 7).toInt()
        var valueStart = at
        val length = when (type) {
            VARINT -> {
                varint()
                (at - valueStart).toLong()
            }
            FIXED64 -> 8L
            LENGTH_DELIMITED -> varint().also { valueStart = at }
            FIXED32 -> 4L
            else -> throw IllegalArgumentException("wire type $type is not supported")
        }
        require(length in 0..message.size - valueStart) { "the message ends inside a field" }
        at = valueStart + length.toInt()
        add(ProtoField(number.toInt(), type, message.copyOfRange(valueStart, at), message.copyOfRange(start, at)))
    }
}

/** The wire bytes of a varint field, to put in a message after its other fields. */
internal fun varintField(number: Int, value: Long): ByteArray = varintBytes(number.toLong() shl 3) + varintBytes(value)

/** The wire bytes of a string or nested message field. */
internal fun payloadField(number: Int, payload: ByteArray): ByteArray =
    varintBytes((number.toLong() shl 3) or LENGTH_DELIMITED.toLong()) + varintBytes(payload.size.toLong()) + payload

private fun varintBytes(value: Long): ByteArray = ByteArrayOutputStream().apply {
    var rest = value
    while (rest and 0x7FL.inv() != 0L) {
        write(((rest and 0x7F) or 0x80).toInt())
        rest = rest ushr 7
    }
    write(rest.toInt())
}.toByteArray()
