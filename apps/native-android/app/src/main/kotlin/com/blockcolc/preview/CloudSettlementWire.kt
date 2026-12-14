package com.blockcolc.preview

import com.blockcolc.cloud.CloudFailure
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.domain.StrictJson
import com.blockcolc.storage.CloudWorkspace
import org.json.JSONObject

/** Beta 7 leaves new sandbox details in the device's domain and exports.
 * Existing cloud readers only understand the legacy placement/lot/plaza shape. */
internal object CloudSettlementWire {
    private const val SETTINGS = "\$/worldSettings"

    private fun SettlementPlan.legacy() = SettlementPlan(
        sites.mapValues { (_, site) -> site.copy(elevation = 0) },
        lots,
        plaza,
    )

    fun forCloud(workspace: CloudWorkspace): CloudWorkspace {
        val row = workspace.entries[SETTINGS] ?: return workspace
        val settings = JSONObject(row)
        val plan = SettlementPlan.fromSettings(settings)
        val legacy = plan.legacy()
        if (legacy == plan) return workspace
        settings.put("villagePlan", legacy.wire())
        return workspace.copy(entries = workspace.entries + (SETTINGS to StrictJson.render(settings)))
    }

    /** Called after the package digest is checked, on a separate local-only copy.
     * A different layout or world settings must never receive a terrain overlay
     * that was created elsewhere. Leave both copies intact and surface a conflict. */
    fun forLocalApply(
        cloudEntries: Map<String, String>,
        fullLocalEntries: Map<String, String>,
        acceptCloudLayout: Boolean = false,
    ): Map<String, String> {
        val remote = JSONObject(cloudEntries[SETTINGS] ?: return cloudEntries)
        val remotePlan = SettlementPlan.fromSettings(remote)
        if (remotePlan != remotePlan.legacy()) throw CloudFailure("CLOUD_SANDBOX_NEWER")
        val local = JSONObject(fullLocalEntries[SETTINGS] ?: return cloudEntries)
        val localPlan = SettlementPlan.fromSettings(local)
        val base = localPlan.legacy()
        if (base == localPlan) return cloudEntries

        fun withoutPlan(settings: JSONObject) = StrictJson.render(settings.apply { remove("villagePlan") })
        if (remotePlan != base || withoutPlan(remote) != withoutPlan(local)) {
            if (acceptCloudLayout) return cloudEntries
            throw CloudFailure("LOCAL_SANDBOX_CONFLICT")
        }
        remote.put("villagePlan", localPlan.wire())
        return cloudEntries + (SETTINGS to StrictJson.render(remote))
    }
}
