package ir.localcast.tv

import android.content.Context
import android.os.Build
import java.net.URL
import java.net.URLConnection
import java.net.URLEncoder
import java.util.UUID

/** A random id for this TV, sent with every request so the phone can recognise it. */
internal object TvIdentity {
    @Volatile
    private var token = ""

    @Synchronized
    fun init(context: Context) {
        if (token.isNotEmpty()) return
        val prefs = context.applicationContext.getSharedPreferences("localcast_identity", Context.MODE_PRIVATE)
        var saved = prefs.getString("token", "") ?: ""
        if (saved.isEmpty()) {
            saved = UUID.randomUUID().toString()
            prefs.edit().putString("token", saved).apply()
        }
        token = saved
    }

    fun headers(): Map<String, String> = mapOf(
        "X-LocalCast-Token" to token,
        "X-LocalCast-Name" to URLEncoder.encode(Build.MODEL ?: "TV", "UTF-8")
    )

    fun open(url: String): URLConnection {
        val conn = URL(url).openConnection()
        for ((key, value) in headers()) conn.setRequestProperty(key, value)
        return conn
    }
}
