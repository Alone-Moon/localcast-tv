package ir.localcast.sender

import android.content.Context

/** Which TVs may read from this phone. Each TV is asked about once. */
object PairingStore {
    private const val PREFS = "localcast_pairing"
    private const val KEY_ENABLED = "enabled"
    private const val TOKEN_PREFIX = "tv_"
    private const val MAX_PENDING = 5

    data class Request(val token: String, val name: String)

    private val pending = LinkedHashMap<String, String>()
    private val denied = HashSet<String>()

    /** Called on a server thread when a new TV asks to connect. */
    @Volatile
    var onRequest: ((String) -> Unit)? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, true)

    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (!enabled) pending.clear()
    }

    fun check(context: Context, token: String?, name: String): Boolean {
        if (!isEnabled(context)) return true
        if (token == null || token.length !in 16..64) return false
        if (prefs(context).contains(TOKEN_PREFIX + token)) return true
        val isNew = synchronized(this) {
            if (token in denied || token in pending || pending.size >= MAX_PENDING) {
                false
            } else {
                pending[token] = name
                true
            }
        }
        if (isNew) onRequest?.invoke(name)
        return false
    }

    @Synchronized
    fun nextPending(): Request? = pending.entries.firstOrNull()?.let { Request(it.key, it.value) }

    @Synchronized
    fun approve(context: Context, request: Request) {
        prefs(context).edit().putString(TOKEN_PREFIX + request.token, request.name).apply()
        pending.remove(request.token)
    }

    @Synchronized
    fun deny(request: Request) {
        pending.remove(request.token)
        denied.add(request.token)
    }

    /** A rejected TV may ask again after the server is restarted. */
    @Synchronized
    fun resetSession() {
        pending.clear()
        denied.clear()
    }

    @Synchronized
    fun forgetAll(context: Context) {
        val editor = prefs(context).edit()
        for (key in prefs(context).all.keys) {
            if (key.startsWith(TOKEN_PREFIX)) editor.remove(key)
        }
        editor.apply()
        resetSession()
    }
}
