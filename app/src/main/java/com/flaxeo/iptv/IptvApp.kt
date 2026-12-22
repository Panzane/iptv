package com.flaxeo.iptv

import android.app.Application
import android.content.Context
import com.flaxeo.iptv.cast.CastHub
import com.flaxeo.iptv.cast.CastLog
import com.flaxeo.iptv.data.PlaylistRepository
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class IptvApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CastLog.init(this)
    }

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
    val repository: PlaylistRepository by lazy { PlaylistRepository(this, http) }

    /** Must first be touched on the main thread (Cast SDK + MediaRouter requirement). */
    val castHub: CastHub by lazy { CastHub(this, http) }
}

val Context.app: IptvApp get() = applicationContext as IptvApp
