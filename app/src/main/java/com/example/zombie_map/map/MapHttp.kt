package com.example.zombie_map.map

import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.module.http.HttpRequestUtil

/**
 * Client HTTP utilisé par MapLibre pour les tuiles, le style, les polices…
 *
 * Conditions d'OpenFreeMap pour le hors-ligne : un User-Agent qui identifie l'appli et au plus
 * 4 requêtes en parallèle.
 */
object MapHttp {
    private const val MAX_PARALLEL_REQUESTS_PER_HOST = 4

    fun install(userAgent: String) {
        val dispatcher = Dispatcher().apply { maxRequestsPerHost = MAX_PARALLEL_REQUESTS_PER_HOST }
        val client = OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
            }
            .build()
        HttpRequestUtil.setOkHttpClient(client)
    }
}
