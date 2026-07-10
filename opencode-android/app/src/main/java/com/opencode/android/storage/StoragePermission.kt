package com.opencode.android.storage

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Storage strategy (TASK §4.3):
 *  - API 26-29: legacy WRITE_EXTERNAL_STORAGE + requestLegacyExternalStorage — direct POSIX paths
 *  - API 30+:  MANAGE_EXTERNAL_STORAGE ("All files access") — direct POSIX paths (F-Droid/sideload build)
 */
object StoragePermission {

    fun isGranted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    /** Launches the right permission flow; result observed via isGranted() on resume. */
    fun request(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 30) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${activity.packageName}"),
            )
            runCatching { activity.startActivity(intent) }.onFailure {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                ),
                REQUEST_CODE,
            )
        }
    }

    const val REQUEST_CODE = 42
}
