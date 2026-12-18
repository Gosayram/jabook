package com.jabook.app.jabook.compose.data.torrent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * LAN access for libtorrent's UPnP/NAT-PMP port mapping and local peer discovery. Android 17 (API 37) blocks it
 * for apps targeting 37 until ACCESS_LOCAL_NETWORK is granted; earlier versions allow it with INTERNET.
 */
public object LocalNetworkAccess {
    /** True when the permission has to be asked at runtime (Android 17+). */
    public val needsRuntimePermission: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN

    public fun isGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
            context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
}
