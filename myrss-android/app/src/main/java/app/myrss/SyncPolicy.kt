package app.myrss

import org.json.JSONObject

fun deferredReadingChange(operation:JSONObject):Boolean = operation.optString("kind") in setOf("favorite_article","read_state")

/** Reading state and favorite content wait for an explicit user refresh. */
fun nextPendingSync(queued:List<JSONObject>,includeReadingState:Boolean):JSONObject? {
    val eligible=queued.filter { includeReadingState||!deferredReadingChange(it) }
    return eligible.firstOrNull { it.optString("kind")!="favorite_article" } ?: eligible.firstOrNull()
}
