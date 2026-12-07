package com.felipe.localdrop.util

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import com.felipe.localdrop.model.DeviceType
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale
import java.util.UUID

object DeviceUtils {
    private const val PREFS_NAME = "localdrop_prefs"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val KEY_STANDBY_ENABLED = "standby_enabled"
    private const val KEY_AUTO_START_BOOT = "auto_start_boot"
    private const val KEY_OVERLAY_POPUP_ENABLED = "overlay_popup_enabled"
    private const val KEY_DLNA_ENABLED = "dlna_enabled"
    private const val KEY_MANUAL_PEERS = "manual_peers_json"

    fun getDeviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun getDefaultDeviceName(context: Context): String {
        val systemName = runCatching {
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull()?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        if (systemName.isNotEmpty() && !systemName.equals(model, ignoreCase = true)) {
            return systemName
        }
        val base = when {
            model.isEmpty() -> "Android"
            manufacturer.isNotEmpty() && !model.lowercase(Locale.ROOT).startsWith(manufacturer.lowercase(Locale.ROOT)) ->
                "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
            else -> model
        }
        return if (isAndroidTv(context) && !base.contains("TV", ignoreCase = true)) {
            "$base (TV)"
        } else {
            base
        }
    }

    fun getDeviceName(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val custom = prefs.getString(KEY_DEVICE_NAME, null)
        return if (!custom.isNullOrBlank()) custom else getDefaultDeviceName(context)
    }

    fun setDeviceName(context: Context, name: String) {
        val cleaned = name.trim().take(40)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DEVICE_NAME, cleaned)
            .apply()
    }

    fun isStandbyEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_STANDBY_ENABLED, true)
    }

    fun setStandbyEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_STANDBY_ENABLED, enabled)
            .apply()
    }

    fun isAutoStartOnBoot(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AUTO_START_BOOT, true)
    }

    fun setAutoStartOnBoot(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_START_BOOT, enabled)
            .apply()
    }

    fun isOverlayPopupEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_OVERLAY_POPUP_ENABLED, true)
    }

    fun setOverlayPopupEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_OVERLAY_POPUP_ENABLED, enabled)
            .apply()
    }

    fun isDlnaEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_DLNA_ENABLED, true)
    }

    fun setDlnaEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DLNA_ENABLED, enabled)
            .apply()
    }

    fun getManualPeersJson(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_MANUAL_PEERS, "[]") ?: "[]"
    }

    fun setManualPeersJson(context: Context, json: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MANUAL_PEERS, json)
            .apply()
    }

    fun isAndroidTv(context: Context): Boolean {
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val hasLeanback = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        return isTvMode || hasLeanback
    }

    fun getDeviceType(context: Context): DeviceType {
        return if (isAndroidTv(context)) DeviceType.TV else DeviceType.PHONE
    }

    fun getLocalIpAddresses(): List<String> {
        val result = mutableListOf<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return result
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                for (addr in intf.inetAddresses) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress ?: continue
                        if (!ip.startsWith("169.254.")) {
                            result.add(ip)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun getBroadcastAddresses(): List<String> {
        val result = linkedSetOf("255.255.255.255")
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return result.toList()
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                for (ifAddr in intf.interfaceAddresses) {
                    val broadcast = ifAddr.broadcast
                    if (broadcast is Inet4Address) {
                        broadcast.hostAddress?.let { result.add(it) }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result.toList()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.getDefault(), "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.getDefault(), "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.getDefault(), "%.2f GB", gb)
    }
}
