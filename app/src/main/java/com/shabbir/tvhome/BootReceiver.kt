package com.shabbir.tvhome

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper

/** Starts the phone remote after boot and opens the chosen start-up target. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Prefs.init(c)
        val svc = Intent(c, RemoteService::class.java)
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(svc) else c.startService(svc)
        if (i.action != Intent.ACTION_BOOT_COMPLETED) return
        val target = Prefs.bootTarget
        if (target == "home") return
        Handler(Looper.getMainLooper()).postDelayed({
            when (target) {
                "hdmi" -> TvControl.hdmi(c)
                "youtube" -> AppRepo.launch(c, "com.google.android.youtube.tv")
                "livetv" -> AppRepo.launch(c, "com.mediatek.wwtv.tvcenter")
            }
        }, 4000)
    }
}
