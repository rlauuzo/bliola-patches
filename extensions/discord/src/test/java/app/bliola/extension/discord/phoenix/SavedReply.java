// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix;

import app.reseam.discord.phoenix.HostFrame;
import app.reseam.discord.phoenix.WireValue;
import java.util.LinkedHashMap;

/** Discord's answers to Phoenix's calls. It is Java because the runtime keeps its frames internal to Kotlin. */
final class SavedReply {
    private SavedReply() { }

    /** The frame that answers Phoenix's [call] with [payload]. */
    static byte[] to(byte[] call, byte[] payload) {
        HostFrame reply = HostFrame.Companion.parse(call).emptyReply();
        return reply.with(new WireValue.Record(new LinkedHashMap<>()), payload).encode();
    }
}
