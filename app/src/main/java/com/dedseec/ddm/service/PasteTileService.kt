package com.dedseec.ddm.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import com.dedseec.ddm.ClipboardGrabActivity

/** Quick Settings tile: copy a link anywhere, pull down the shade, tap "DDM paste". */
class PasteTileService : TileService() {
    override fun onClick() {
        super.onClick()
        val i = Intent(this, ClipboardGrabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 3, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}
