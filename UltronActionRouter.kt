package com.darkshadow.ultron

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings

object UltronActionRouter {
    private var torchEnabled = false

    fun executeAction(context: Context, actionType: String, payload: String): String? {
        return try {
            when (actionType) {
                "open_app" -> openAppByName(context, payload)
                "web_search" -> {
                    val uri = Uri.parse("https://www.google.com/search?q=" + Uri.encode(payload))
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "Opened web search for $payload."
                }
                "open_url" -> {
                    val safeUrl = if (payload.startsWith("http")) payload else "https://$payload"
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "Opened $safeUrl."
                }
                "set_timer" -> {
                    val seconds = payload.toIntOrNull()?.coerceIn(1, 86400) ?: 60
                    val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                        putExtra(AlarmClock.EXTRA_MESSAGE, "ULTRON Timer")
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Timer set for $seconds seconds."
                }
                "set_alarm" -> {
                    val parts = payload.split(":")
                    val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 8
                    val min = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
                    val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, min)
                        putExtra(AlarmClock.EXTRA_MESSAGE, "ULTRON Alarm")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Alarm configured for $hour:%02d.".format(min)
                }
                "dial_number" -> {
                    val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$payload")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Opened dialer for $payload."
                }
                "toggle_flashlight" -> {
                    val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    val camId = cm.cameraIdList.firstOrNull() ?: return "No camera flash detected."
                    torchEnabled = if (payload.equals("off", true)) false else if (payload.equals("on", true)) true else !torchEnabled
                    cm.setTorchMode(camId, torchEnabled)
                    if (torchEnabled) "Flashlight enabled." else "Flashlight disabled."
                }
                else -> null
            }
        } catch (e: Exception) {
            "Action failed: ${e.message}"
        }
    }

    private fun openAppByName(context: Context, appName: String): String {
        val lower = appName.lowercase().trim()
        val pm = context.packageManager

        val knownPackages = mapOf(
            "youtube" to "com.google.android.youtube",
            "whatsapp" to "com.whatsapp",
            "chrome" to "com.android.chrome",
            "maps" to "com.google.android.apps.maps",
            "spotify" to "com.spotify.music",
            "gmail" to "com.google.android.gm"
        )

        if (lower == "settings") {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "Opened Settings."
        }
        if (lower == "camera") {
            context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "Opened Camera."
        }

        val knownPkg = knownPackages.entries.firstOrNull { lower.contains(it.key) }?.value
        if (knownPkg != null) {
            val launch = pm.getLaunchIntentForPackage(knownPkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return "Launched $appName."
            }
        }

        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(lower)
        }
        if (match != null) {
            val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return "Launched ${match.loadLabel(pm)}."
            }
        }
        return "Could not find installed app matching $appName."
    }
}
