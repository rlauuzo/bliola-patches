// SPDX-License-Identifier: AGPL-3.0-or-later

package android.icu.text

import com.ibm.icu.text.IDNA as Icu

/** Android's converter, of which unit tests get only a stub, by the ICU library that Android's own copy is made from. */
class IDNA private constructor(private val icu: Icu) {
    fun nameToASCII(name: CharSequence, dest: StringBuilder, info: Info): StringBuilder = icu.nameToASCII(name, dest, info.icu)

    class Info {
        internal val icu = Icu.Info()
    }

    companion object {
        const val NONTRANSITIONAL_TO_ASCII = Icu.NONTRANSITIONAL_TO_ASCII

        @JvmStatic
        fun getUTS46Instance(options: Int) = IDNA(Icu.getUTS46Instance(options))
    }
}
