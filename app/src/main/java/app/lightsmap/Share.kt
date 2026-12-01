package app.lightsmap

import android.content.Context
import org.json.JSONArray

/** The secret share link: one token per account, stored in Supabase's `shares` table. */
object Share {
    val available: Boolean get() = Cloud.configured && BuildConfig.SHARE_BASE_URL.isNotBlank()

    fun link(token: String) = BuildConfig.SHARE_BASE_URL + "?s=" + token

    /** Current token, or null if not sharing. */
    fun current(c: Context): String? {
        val token = Auth.token(c) ?: return null
        val arr = JSONArray(Cloud.call("GET", "/rest/v1/shares?select=token", null, token))
        return if (arr.length() > 0) arr.getJSONObject(0).getString("token") else null
    }

    fun create(c: Context): String {
        current(c)?.let { return it }
        val token = Auth.token(c) ?: error("Not signed in")
        val arr = JSONArray(
            Cloud.call("POST", "/rest/v1/shares", "{}", token, mapOf("Prefer" to "return=representation"))
        )
        return arr.getJSONObject(0).getString("token")
    }

    fun revoke(c: Context) {
        val token = Auth.token(c) ?: return
        val uid = Auth.user.value?.id ?: return
        Cloud.call("DELETE", "/rest/v1/shares?user_id=eq.$uid", null, token, mapOf("Prefer" to "return=minimal"))
    }
}
