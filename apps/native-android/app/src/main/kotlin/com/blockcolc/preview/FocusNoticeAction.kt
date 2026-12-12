package com.blockcolc.preview

import com.blockcolc.domain.StrictJson
import com.blockcolc.focus.FocusCoordinator
import com.blockcolc.focus.FocusFailure
import org.json.JSONArray
import org.json.JSONObject

/** A button belongs to a particular plan transition, not whichever plan happens
 * to be current when Android or the OEM finally delivers the broadcast. */
private fun focusNoticeKey(room:String?, plan:String?, phase:String, round:Int, deadline:String?):String? {
    if(room==null || plan==null || phase !in setOf("READY","REST"))return null
    return StrictJson.sha(JSONArray().put(room).put(plan).put(phase).put(round).put(deadline ?: JSONObject.NULL).toString())
}

internal fun PreviewSnapshot.focusNoticeKey()=focusNoticeKey(roomContext,planId,phase,round,ticket?.end)

/** Run inside the existing single writer; a cloud apply/replacement can land
 * after a receiver looked at its display snapshot but before its command runs. */
internal fun FocusCoordinator.requireFocusNotice(key:String?) {
    if(key==null)return // Timer screen action, not a notification.
    val state=load()
    val plan=state.recovery.plan ?: throw FocusFailure("STALE_CONTEXT")
    val actual=focusNoticeKey(workspaceContext(state.token.replacementGeneration),plan.id,plan.phase.name,
        plan.completedSessionIds.size,deadline(state)?.end)
    if(key!=actual)throw FocusFailure("STALE_CONTEXT")
}
