package app.lightsmap

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal Supabase client over plain HTTP (PostgREST + GoTrue), so there's no
 * heavyweight SDK. URL and anon key come from GitHub secrets at build time.
 */
object Cloud {
    val url: String = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
    private val anonKey: String = BuildConfig.SUPABASE_ANON_KEY.trim()
    val configured: Boolean get() = url.isNotEmpty() && anonKey.isNotEmpty()

    class HttpError(val code: Int, val body: String) : Exception("HTTP $code: ${body.take(300)}")

    fun call(
        method: String,
        path: String,
        body: String? = null,
        token: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): String {
        val conn = (URL(url + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer ${token ?: anonKey}")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw HttpError(code, text)
            return text
        } finally {
            conn.disconnect()
        }
    }

    /** Human-readable message out of a Supabase error body. */
    fun message(e: Throwable): String {
        if (e is HttpError) {
            val j = runCatching { JSONObject(e.body) }.getOrNull()
            val msg = j?.let {
                it.optString("error_description").ifBlank { null }
                    ?: it.optString("msg").ifBlank { null }
                    ?: it.optString("message").ifBlank { null }
            }
            return msg ?: "Server error ${e.code}"
        }
        return e.message ?: "Network error"
    }
}

/** Email + password sign-in against Supabase Auth; tokens kept in SharedPreferences. */
object Auth {
    data class User(val id: String, val email: String)

    val user = MutableStateFlow<User?>(null)

    private fun prefs(c: Context) = c.getSharedPreferences("auth", Context.MODE_PRIVATE)

    fun load(c: Context) {
        val p = prefs(c)
        val id = p.getString("user_id", null)
        user.value = if (id != null && p.getString("refresh", null) != null)
            User(id, p.getString("email", "") ?: "") else null
    }

    fun signIn(c: Context, email: String, password: String) {
        val body = JSONObject().put("email", email).put("password", password).toString()
        save(c, JSONObject(Cloud.call("POST", "/auth/v1/token?grant_type=password", body)))
    }

    /** True if signed in right away; false if Supabase wants the email confirmed first. */
    fun signUp(c: Context, email: String, password: String): Boolean {
        val body = JSONObject().put("email", email).put("password", password).toString()
        val r = JSONObject(Cloud.call("POST", "/auth/v1/signup", body))
        return if (r.has("access_token")) { save(c, r); true } else false
    }

    fun signOut(c: Context) {
        prefs(c).edit().clear().apply()
        user.value = null
    }

    private fun save(c: Context, r: JSONObject) {
        val u = r.getJSONObject("user")
        prefs(c).edit()
            .putString("access", r.getString("access_token"))
            .putString("refresh", r.getString("refresh_token"))
            .putLong("expires_at", System.currentTimeMillis() + r.optLong("expires_in", 3600) * 1000)
            .putString("user_id", u.getString("id"))
            .putString("email", u.optString("email"))
            .apply()
        user.value = User(u.getString("id"), u.optString("email"))
    }

    /** A valid access token, refreshing it if it's about to expire. Null when signed out. */
    @Synchronized
    fun token(c: Context): String? {
        val p = prefs(c)
        val refresh = p.getString("refresh", null) ?: return null
        val access = p.getString("access", null)
        if (access != null && p.getLong("expires_at", 0) - System.currentTimeMillis() > 60_000) return access
        return try {
            val body = JSONObject().put("refresh_token", refresh).toString()
            val r = JSONObject(Cloud.call("POST", "/auth/v1/token?grant_type=refresh_token", body))
            save(c, r)
            r.getString("access_token")
        } catch (e: Cloud.HttpError) {
            if (e.code in 400..499) signOut(c) // refresh token revoked or expired
            throw e
        }
    }
}
