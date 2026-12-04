package se.familjekalender.app

import java.time.OffsetDateTime
import org.json.JSONObject

/** PostgREST may format the same timestamp with a different UTC offset. */
internal fun sportAdminEquals(old: JSONObject, incoming: JSONObject): Boolean {
    fun JSONObject.text(key: String) = if (isNull(key)) null else optString(key)
    fun sameInstant(key: String): Boolean {
        val first = old.text(key)
        val second = incoming.text(key)
        return first == second || (first != null && second != null && runCatching {
            OffsetDateTime.parse(first).toInstant() == OffsetDateTime.parse(second).toInstant()
        }.getOrDefault(false))
    }
    return listOf("title", "member_id", "location").all { old.text(it) == incoming.text(it) } &&
        sameInstant("starts_at") && sameInstant("ends_at")
}
