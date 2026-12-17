// SPDX-License-Identifier: AGPL-3.0-or-later

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.apk.ApkMerger
import app.morphe.patcher.apk.SplitArchive
import app.morphe.patcher.patch.PatchLoader
import java.io.File
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

/** Applies every Discord patch in the patches file args[0] to the APK or APKM args[1], working in args[2]. */
fun main(args: Array<String>) {
    val (patchesFile, input, workDir) = args.map(::File)
    workDir.deleteRecursively()
    val apk = if (SplitArchive.isSplitArchive(input)) ApkMerger().mergeBundle(input, workDir.resolve("merged")) {}.apk else input
    val patches = PatchLoader.Jar(setOf(patchesFile))
        .filter { patch -> patch.compatibility?.any { it.packageName == "com.discord" } == true }
        .toSet()
    check(patches.isNotEmpty()) { "${patchesFile.name} has no Discord patches" }

    val failed = mutableListOf<String>()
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
        if (failed.isEmpty()) patcher.get()
    }

    println("${patches.size - failed.size} of ${patches.size} patches apply to ${input.name}")
    if (failed.isNotEmpty()) exitProcess(1)
}
