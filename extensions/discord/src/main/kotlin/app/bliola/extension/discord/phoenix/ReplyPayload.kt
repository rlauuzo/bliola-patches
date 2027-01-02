// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import app.reseam.discord.phoenix.host.Host
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val HEADER_SIZE = 16
private const val FIELDS_SIZE_AT = 12

// Each guest runs on its own thread, which waits for the reply.
private val newPayload = ThreadLocal<ByteArray>()

/** Call it in a handler of [Host.onReply]. phoenix-runtime lets one change the fields of a reply but not its payload. */
internal fun replacePayload(payload: ByteArray) = newPayload.set(payload)

/** [reply] with the payload a handler gave [replacePayload], if any. A reply is a header, its fields and its payload. */
internal fun withNewPayload(reply: ByteArray): ByteArray {
    val payload = newPayload.get() ?: return reply
    newPayload.remove()
    val fieldsSize = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN).getInt(FIELDS_SIZE_AT)
    return reply.copyOf(HEADER_SIZE + fieldsSize) + payload
}
