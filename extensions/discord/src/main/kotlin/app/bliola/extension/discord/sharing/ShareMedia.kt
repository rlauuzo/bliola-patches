// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("ShareMedia")

package app.bliola.extension.discord.sharing

import app.bliola.extension.discord.phoenix.enableExperiment
import app.bliola.extension.discord.settings.Switch

// Apex experiment 2026-06-mobile-media-viewer-share, whose variant 1 shares the file.
fun shareMediaAsFile(switch: Switch) = enableExperiment(switch, 3242890171L)
