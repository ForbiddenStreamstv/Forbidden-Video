package com.nuvio.tv.core.fvaccount

import android.content.Context
import com.nuvio.tv.BuildConfig
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Forbidden Video: adds the signed-in account's token to requests that go to the account website
 * (e.g. TMDB lookups the website makes on the app's behalf). Other requests are left alone.
 */
class SiteAuthInterceptor(context: Context) : Interceptor {
    private val prefs = context.applicationContext.getSharedPreferences("forbidden_account", Context.MODE_PRIVATE)
    private val siteHost = runCatching { java.net.URI(BuildConfig.ACCOUNT_SITE_URL).host }.getOrNull()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = prefs.getString("token", null)
        if (siteHost == null || token.isNullOrBlank() || !request.url.host.equals(siteHost, ignoreCase = true)) {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
    }
}
