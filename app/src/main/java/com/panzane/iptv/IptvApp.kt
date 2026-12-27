package com.panzane.iptv

import android.app.Application
import android.content.Context
import com.panzane.iptv.cast.CastHub
import com.panzane.iptv.cast.CastLog
import com.panzane.iptv.cast.CastProgress
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.PlaylistRepository
import com.panzane.iptv.data.ProfileRepository
import com.panzane.iptv.data.ReplayRepository
import com.panzane.iptv.data.TitleRepository
import com.panzane.iptv.data.Updater
import com.panzane.iptv.data.isFinished
import com.panzane.iptv.sync.SyncManager
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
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
    val repository: PlaylistRepository by lazy { PlaylistRepository(this, http, profiles) }
    val profiles: ProfileRepository by lazy { ProfileRepository(this) }
    val titles: TitleRepository by lazy { TitleRepository(this, http, repository) }

    val replay: ReplayRepository by lazy { ReplayRepository(this, http, repository) }

    /** From the playlist, or a past programme. */
    fun entryByUrl(url: String): Entry? = repository.library.entryByUrl(url) ?: replay.entryByUrl(url)

    /** Must be created before anything is played, to know what is. */
    val sync: SyncManager by lazy { SyncManager(this, repository, profiles) }

    val updater: Updater by lazy { Updater(this, http) }

    /** Must first be touched on the main thread (Cast SDK + MediaRouter requirement). */
    val castHub: CastHub by lazy {
        CastHub(this, http).also { hub ->
            // For the profile that started it, even if another one is chosen meanwhile
            var playing: String? = null
            var viewer = repository.user
            val progress = CastProgress(::isFinished) { url, position, duration ->
                entryByUrl(url)?.let { viewer.saveProgress(it, position, duration) }
            }
            MainScope().launch {
                hub.remote.collect {
                    if (it.entryUrl != playing) {
                        playing = it.entryUrl
                        viewer = repository.user
                    }
                    progress.update(it)
                }
            }
        }
    }
}

val Context.app: IptvApp get() = applicationContext as IptvApp
