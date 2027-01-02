// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.misc.phoenix

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class PhoenixBridgePatchTest {
    @Test
    fun `bundles the names phoenix-runtime uses`() {
        assertContains(runtimeNames(), "Networking.request")
    }

    // Discord 359.24 loads the end of its table first and cuts MediaPicker.sweepKept in two.
    @Test
    fun `joins Discord's names in the order of their array`() {
        fun string(register: Int, text: String) = ImmutableInstruction21c(Opcode.CONST_STRING, register, ImmutableStringReference(text))
        val instructions = listOf(
            string(1, "MediaPicker.sweepKep"),
            string(2, "t\n@kept"),
            string(3, "MediaPicker.keep\n"),
            ImmutableInstruction35c(Opcode.FILLED_NEW_ARRAY, 3, 3, 1, 2, 0, 0, ImmutableTypeReference("[Ljava/lang/String;")),
            string(1, "\n")
        )

        assertEquals("MediaPicker.keep\nMediaPicker.sweepKept\n@kept", joinedStrings(instructions))
    }
}
