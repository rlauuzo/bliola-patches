// SPDX-License-Identifier: AGPL-3.0-or-later

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.apk.ApkMerger
import app.morphe.patcher.apk.SplitArchive
import app.morphe.patcher.patch.PatchLoader
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.Member
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import java.io.File
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

private val STATIC_USES = setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE, Opcode.SGET_OBJECT)

/** Whether code of class [caller] can use this member as a static one. */
private fun Member.isStaticFor(caller: String) =
    AccessFlags.STATIC.isSet(accessFlags) && (definingClass == caller || !AccessFlags.PRIVATE.isSet(accessFlags))

/** The static methods and fields of the extension that the code in [dexFiles] uses but the extension lacks or keeps private. */
private fun missingExtensionMembers(dexFiles: List<DexBackedDexFile>): Set<String> {
    val classes = dexFiles.flatMap { it.classes }
    val members = classes.flatMap { it.methods + it.fields }.associateBy { it.toString() }
    return classes.flatMapTo(LinkedHashSet()) { caller ->
        caller.methods
            .flatMap { it.implementation?.instructions ?: emptyList() }
            .filter { it.opcode in STATIC_USES }
            .map { (it as ReferenceInstruction).reference.toString() }
            .filter { it.startsWith("Lapp/bliola/extension/") && members[it]?.isStaticFor(caller.type) != true }
    }
}

/**
 * Applies every Discord patch in the patches file args[0] to the APK or APKM args[1], working in args[2], and checks
 * that the extension has what the patched code uses of it.
 */
fun main(args: Array<String>) {
    val (patchesFile, input, workDir) = args.map(::File)
    workDir.deleteRecursively()
    val apk = if (SplitArchive.isSplitArchive(input)) ApkMerger().mergeBundle(input, workDir.resolve("merged")) {}.apk else input
    val patches = PatchLoader.Jar(setOf(patchesFile))
        .filter { patch -> patch.compatibility?.any { it.packageName == "com.discord" } == true }
        .toSet()
    check(patches.isNotEmpty()) { "${patchesFile.name} has no Discord patches" }

    val failed = mutableListOf<String>()
    var missing = emptySet<String>()
    Patcher(PatcherConfig(apk, workDir.resolve("patcher"))).use { patcher ->
        patcher += patches
        runBlocking {
            patcher().collect { result ->
                val exception = result.exception
                if (exception == null) {
                    println("Applied ${result.patch}")
                } else {
                    failed += result.patch.toString()
                    println("Failed ${result.patch}: ${exception.stackTraceToString()}")
                }
            }
        }
        // Builds the patched dex files and resources, which an app needs on top of the patches applying.
        if (failed.isEmpty()) {
            missing = missingExtensionMembers(
                patcher.get().dexFiles.map { DexBackedDexFile.fromInputStream(Opcodes.getDefault(), it.stream.buffered()) }
            )
        }
    }

    println("${patches.size - failed.size} of ${patches.size} patches apply to ${input.name}")
    missing.forEach { println("The extension lacks $it") }
    if (failed.isNotEmpty() || missing.isNotEmpty()) exitProcess(1)
}
