package com.replyguard.app.engine

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.replyguard.app.service.ReplyNotificationListenerService
import com.replyguard.app.service.WhatsAppAccessibilityService

data class PermissionHealth(
  val notificationListenerEnabled: Boolean,
  val accessibilityEnabled: Boolean,
  val postNotificationsGranted: Boolean,
  val fullScreenIntentGranted: Boolean,
  val exactAlarmGranted: Boolean,
  val batteryOptimizationIgnored: Boolean,
  val smsPermissionsGranted: Boolean,
)

object PermissionHealthChecker {

  fun isNotificationListenerEnabled(context: Context): Boolean {
    val flat =
      Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        ?: return false
    val target = ComponentName(context, ReplyNotificationListenerService::class.java).flattenToString()
    return flat.split(':').any { it.equals(target, ignoreCase = true) }
  }

  fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val enabled =
      Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
    if (!enabled) return false
    val flat =
      Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    val target = ComponentName(context, WhatsAppAccessibilityService::class.java).flattenToString()
    val shortTarget =
      "${context.packageName}/${WhatsAppAccessibilityService::class.java.name.removePrefix(context.packageName)}"
    return flat.split(':').any {
      it.equals(target, ignoreCase = true) || it.equals(shortTarget, ignoreCase = true)
    }
  }

  fun checkAll(context: Context, alarmScheduler: AlarmScheduler): PermissionHealth {
    val postNotificationsGranted =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      } else {
        true
      }

    val notificationManager =
      context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val fullScreenIntentGranted =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        notificationManager.canUseFullScreenIntent()
      } else {
        true
      }

    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val batteryOptimizationIgnored =
      powerManager.isIgnoringBatteryOptimizations(context.packageName)

    val smsPermissionsGranted = hasSmsPermissions(context)

    return PermissionHealth(
      notificationListenerEnabled = isNotificationListenerEnabled(context),
      accessibilityEnabled = isAccessibilityServiceEnabled(context),
      postNotificationsGranted = postNotificationsGranted,
      fullScreenIntentGranted = fullScreenIntentGranted,
      exactAlarmGranted = alarmScheduler.canScheduleExactAlarms(),
      batteryOptimizationIgnored = batteryOptimizationIgnored,
      smsPermissionsGranted = smsPermissionsGranted,
    )
  }

  fun hasSmsPermissions(context: Context): Boolean {
    return ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
      PackageManager.PERMISSION_GRANTED &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
        PackageManager.PERMISSION_GRANTED &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
        PackageManager.PERMISSION_GRANTED
  }
}
