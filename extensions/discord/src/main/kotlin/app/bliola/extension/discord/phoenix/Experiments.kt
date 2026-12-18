// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.discord.ApexExperiments
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.rest.GetApexExperimentAssignments
import app.reseam.discord.phoenix.rest.Rest
import org.json.JSONArray

private const val ENABLED = 1

// Discord sends an assignment as an array: the experiment's hash, its variant, flags, the rollout's revision,
// and for some the variant its analytics track.
private const val HASH = 0
private const val VARIANT = 1
private const val TRACKED = 4

/**
 * Gives the account variant 1 of an Apex experiment, Discord's way to test a feature, while [switch] is on.
 * [experiment] is the murmur3 hash of the experiment's name.
 */
internal fun enableExperiment(switch: Switch, experiment: Long) = switch.gated {
    Gateway.edit(Ready) { ready -> ready.apexExperiments?.enable(experiment) }
    Rest.onResponse(GetApexExperimentAssignments) { it.body.enable(experiment) }
}

/** Enables [experiment] for each unit, also one Discord left out of it. */
private fun ApexExperiments.enable(experiment: Long) {
    assignments.values.flatMap { it.values }.forEach { unit ->
        val row = unit.assignments.filterIsInstance<JSONArray>().firstOrNull { it.getLong(HASH) == experiment }
        if (row == null) {
            unit.assignments.add(JSONArray().put(experiment).put(ENABLED).put(0).put(0))
        } else {
            row.put(VARIANT, ENABLED)
            while (row.length() > TRACKED) row.remove(TRACKED)
        }
    }
}
