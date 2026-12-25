package com.seagull.telemetry

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class PackageListType(val title: String) {
    SYSTEM_COMPONENTS("系统组件清单"),
    SYSTEM_APPS("系统App清单"),
    PREINSTALLED_APPS("预装App清单")
}

enum class CleanupAction {
    UNINSTALLED,
    DISABLED
}

data class CleanupRecord(
    val packageName: String,
    val appLabel: String,
    val action: CleanupAction,
    val timestamp: Long,
    val listType: PackageListType = PackageListType.SYSTEM_COMPONENTS
)

object TelemetryRepository {
    private const val PREF_NAME = "seagull_telemetry_prefs"
    private const val KEY_SYSTEM_COMPONENTS = "target_packages"
    private const val KEY_SYSTEM_APPS = "system_app_packages"
    private const val KEY_PREINSTALLED_APPS = "preinstalled_app_packages"
    private const val KEY_HISTORY = "cleanup_history"

    val DEFAULT_SYSTEM_COMPONENTS: List<String> = listOf(
        "com.coloros.healthcheck",
        "com.coloros.activation",
        "com.coloros.logkit",
        "com.nearme.romupdate",
        "com.coloros.healthservice",
        "com.coloros.bootreg",
        "com.realme.wellbeing",
        "com.heytap.market",
        "com.oppo.tzupdate",
        "com.oppo.nhs",
        "com.heytap.mcs",
        "com.google.android.feedback",
        "com.oplus.oscenter",
        "com.nearme.statistics.rom",
        "com.oplus.postmanservice",
        "com.coloros.focusmode",
        "com.rongcard.eidapi",
        "com.tencent.soter.soterserver",
        "com.google.android.captiveportallogin",
        "com.google.android.ims",
        "com.qualcomm.qti.devicestatisticsservice",
        "com.oplus.crashbox",
        "com.oplus.deepthinker",
        "com.oplus.eid",
        "com.facebook.system",
        "com.facebook.appmanager",
        "com.facebook.services",
        "com.oplus.geoiptime",
        "com.google.android.gms.location.history",
        "com.android.hotwordenrollment.okgoogle",
        "com.amazon.appmanager",
        "com.oplus.obrain",
        "com.android.theme.color.ocean",
        "com.oplus.onetrace",
        "com.coloros.ocs.opencapabilityservice",
        "com.heytap.openid",
        "com.netflix.partner.activation",
        "com.oplus.powermonitor",
        "com.google.mainline.telemetry",
        "com.coloros.sau",
        "com.coloros.sauhelper"
    )

    val DEFAULT_SYSTEM_APPS: List<String> = listOf(
        "com.coloros.calculator",
        "com.coloros.soundrecorder",
        "com.oppo.ota",
        "com.coloros.video",
        "com.coloros.backuprestore",
        "com.heytap.cast",
        "com.oppo.quicksearchbox",
        "com.coloros.weather2",
        "com.google.android.contacts",
        "com.coloros.filemanager",
        "com.coloros.gallery3d",
        "com.heytap.music",
        "com.coloros.securepay",
        "com.coloros.compass2"
    )

    val DEFAULT_PREINSTALLED_APPS: List<String> = listOf(
        "com.linkedin.android",
        "com.amazon.mShop.android.shopping",
        "com.coloros.onekeylockscreen",
        "com.coloros.gamespaceui",
        "com.amazon.mp3",
        "com.booking",
        "com.google.android.apps.tachyon",
        "com.google.android.apps.podcasts",
        "com.google.android.apps.magazines",
        "com.google.android.apps.subscriptions.red",
        "com.google.android.videos",
        "com.amazon.avod.thirdpartyclient",
        "com.tencent.igoppo"
    )

    private fun keyFor(type: PackageListType): String = when (type) {
        PackageListType.SYSTEM_COMPONENTS -> KEY_SYSTEM_COMPONENTS
        PackageListType.SYSTEM_APPS -> KEY_SYSTEM_APPS
        PackageListType.PREINSTALLED_APPS -> KEY_PREINSTALLED_APPS
    }

    fun defaultFor(type: PackageListType): List<String> = when (type) {
        PackageListType.SYSTEM_COMPONENTS -> DEFAULT_SYSTEM_COMPONENTS
        PackageListType.SYSTEM_APPS -> DEFAULT_SYSTEM_APPS
        PackageListType.PREINSTALLED_APPS -> DEFAULT_PREINSTALLED_APPS
    }

    fun loadPackages(context: Context, type: PackageListType): List<String> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getStringSet(keyFor(type), null)
        if (saved == null) return defaultFor(type)
        if (type == PackageListType.SYSTEM_COMPONENTS && !prefs.getBoolean("migrated_v10007_sau", false)) {
            val merged = saved.toMutableSet().apply {
                add("com.coloros.sau")
                add("com.coloros.sauhelper")
            }
            prefs.edit()
                .putStringSet(keyFor(type), merged)
                .putBoolean("migrated_v10007_sau", true)
                .apply()
            return merged.sorted()
        }
        return saved.sorted()
    }

    fun savePackages(context: Context, type: PackageListType, packages: List<String>) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(keyFor(type), packages.toSet()).apply()
    }

    fun resetToDefault(context: Context, type: PackageListType): List<String> {
        val defaults = defaultFor(type)
        savePackages(context, type, defaults)
        return defaults
    }

    fun parsePackagesInput(raw: String): List<String> {
        val pkgRegex = Regex("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+")
        return pkgRegex.findAll(raw).map { it.value.trim() }.distinct().toList()
    }

    fun loadHistory(context: Context): List<CleanupRecord> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        val sysAppsSet = loadPackages(context, PackageListType.SYSTEM_APPS).toSet() + DEFAULT_SYSTEM_APPS
        val preAppsSet = loadPackages(context, PackageListType.PREINSTALLED_APPS).toSet() + DEFAULT_PREINSTALLED_APPS

        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val pkg = obj.getString("pkg")
                    val listType = obj.optString("listType", "")
                        .takeIf { it.isNotEmpty() }
                        ?.let { rawType ->
                            runCatching { PackageListType.valueOf(rawType) }.getOrNull()
                        } ?: when (pkg) {
                            in sysAppsSet -> PackageListType.SYSTEM_APPS
                            in preAppsSet -> PackageListType.PREINSTALLED_APPS
                            else -> PackageListType.SYSTEM_COMPONENTS
                        }
                    add(
                        CleanupRecord(
                            packageName = pkg,
                            appLabel = obj.optString("label", pkg),
                            action = runCatching {
                                CleanupAction.valueOf(obj.getString("action"))
                            }.getOrDefault(CleanupAction.UNINSTALLED),
                            timestamp = obj.optLong("time", System.currentTimeMillis()),
                            listType = listType
                        )
                    )
                }
            }.sortedByDescending { it.timestamp }
        }.getOrDefault(emptyList())
    }

    private fun saveHistory(context: Context, records: List<CleanupRecord>) {
        val array = JSONArray()
        records.forEach { record ->
            array.put(
                JSONObject().apply {
                    put("pkg", record.packageName)
                    put("label", record.appLabel)
                    put("action", record.action.name)
                    put("time", record.timestamp)
                    put("listType", record.listType.name)
                }
            )
        }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HISTORY, array.toString())
            .apply()
    }

    fun addHistoryRecords(context: Context, newRecords: List<CleanupRecord>): List<CleanupRecord> {
        val existing = loadHistory(context).associateBy { it.packageName }.toMutableMap()
        newRecords.forEach { existing[it.packageName] = it }
        val merged = existing.values.sortedByDescending { it.timestamp }
        saveHistory(context, merged)
        return merged
    }

    fun removeHistoryRecord(context: Context, packageName: String): List<CleanupRecord> {
        val updated = loadHistory(context).filterNot { it.packageName == packageName }
        saveHistory(context, updated)
        return updated
    }

    fun clearHistoryByType(context: Context, type: PackageListType): List<CleanupRecord> {
        val updated = loadHistory(context).filterNot { it.listType == type }
        saveHistory(context, updated)
        return updated
    }

    fun clearHistory(context: Context): List<CleanupRecord> {
        saveHistory(context, emptyList())
        return emptyList()
    }
}
