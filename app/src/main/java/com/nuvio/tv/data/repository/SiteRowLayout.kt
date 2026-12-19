package com.nuvio.tv.data.repository

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/**
 * Forbidden Video: which of the website's rows grown-up profiles see on Home, and in what order.
 * The owner sets this at forbiddentv.com/owner/catalogs; the app reads /catalogs/layout.json when
 * it opens and keeps the last answer, so Home follows it even offline. Null until first loaded
 * (then the built-in rule applies: Top 20 rows and the streaming services).
 */
object SiteRowLayout {
    private const val PREFS = "fv_site_rows"
    private const val KEY = "rows"

    @Volatile
    var order: List<String>? = null
        private set

    fun start(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        order = prefs.getString(KEY, null)?.split(',')?.filter { it.isNotBlank() }
        val base = KidsSiteCatalogs.siteCatalogsBaseUrl() ?: return
        Thread {
            try {
                val conn = URL("$base/layout.json").openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.useCaches = false
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val rows = Regex("\"rows\"\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)
                    ?: return@Thread
                val ids = Regex("\"(fv-[a-z]+-(?:movie|series))\"").findAll(rows).map { it.groupValues[1] }.toList()
                order = ids
                prefs.edit().putString(KEY, ids.joinToString(",")).apply()
            } catch (_: Throwable) {
            }
        }.apply {
            isDaemon = true
            name = "fv-site-rows"
        }.start()
    }

    /** Position of a website row in the owner's order (catalog id or a Home row key ending in it). */
    fun rankOf(keyOrId: String): Int? {
        val list = order ?: return null
        val i = list.indexOfFirst { keyOrId == it || keyOrId.endsWith("_$it") }
        return i.takeIf { it >= 0 }
    }
}
