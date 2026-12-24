package com.seagull.telemetry

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

enum class ShizukuStatus {
    NOT_RUNNING,
    NO_PERMISSION,
    CONNECTING,
    CONNECTED
}

data class DetectedComponent(
    val packageName: String,
    val appLabel: String,
    val isDisabled: Boolean
)

data class ScanSnapshot(
    val systemComponents: List<DetectedComponent> = emptyList(),
    val systemApps: List<DetectedComponent> = emptyList(),
    val preinstalledApps: List<DetectedComponent> = emptyList()
)

class ShizukuManager(private val context: Context) {

    companion object {
        const val REQUEST_CODE_SHIZUKU = 1001
        private val PKG_REGEX = Regex("^[a-zA-Z0-9._]+$")
    }

    private var shellService: IShellService? = null

    private val _status = MutableStateFlow(ShizukuStatus.NOT_RUNNING)
    val status: StateFlow<ShizukuStatus> = _status

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShellUserService::class.java.name)
        )
            .tag("seagull_shell_service")
            .daemon(false)
            .processNameSuffix("seagull_shell")
            .debuggable(false)
            .version(10006)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service != null && service.pingBinder()) {
                shellService = IShellService.Stub.asInterface(service)
                _lastError.value = null
                _status.value = ShizukuStatus.CONNECTED
            } else {
                _lastError.value = "UserService Binder 无效"
                _status.value = ShizukuStatus.NOT_RUNNING
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            refreshStatus(forceRebind = false)
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        _lastError.value = null
        refreshStatus(forceRebind = true)
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shellService = null
        _status.value = ShizukuStatus.NOT_RUNNING
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE_SHIZUKU &&
                grantResult == PackageManager.PERMISSION_GRANTED
            ) {
                bindService()
            } else {
                refreshStatus(forceRebind = false)
            }
        }

    fun register() {
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refreshStatus(forceRebind = true)
    }

    fun unregister() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        if (shellService != null) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
            shellService = null
        }
    }

    fun refreshStatus(forceRebind: Boolean = false) {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            shellService = null
            _status.value = ShizukuStatus.NOT_RUNNING
            return
        }

        val isPreV11 = runCatching { Shizuku.isPreV11() }.getOrDefault(false)
        if (isPreV11) {
            _lastError.value = "Shizuku 版本过旧，请升级至 v11+"
            _status.value = ShizukuStatus.NOT_RUNNING
            return
        }

        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (granted) {
            val bound = shellService?.asBinder()?.pingBinder() == true
            if (bound && !forceRebind) {
                _lastError.value = null
                _status.value = ShizukuStatus.CONNECTED
            } else if (!bound && (_status.value != ShizukuStatus.CONNECTING || forceRebind)) {
                bindService()
            }
        } else {
            _lastError.value = null
            _status.value = ShizukuStatus.NO_PERMISSION
        }
    }

    fun requestPermission(): Boolean {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            _status.value = ShizukuStatus.NOT_RUNNING
            return false
        }
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (granted) {
            bindService()
        } else {
            runCatching { Shizuku.requestPermission(REQUEST_CODE_SHIZUKU) }
                .onFailure { _lastError.value = it.message }
        }
        return true
    }

    private fun bindService() {
        _status.value = ShizukuStatus.CONNECTING
        _lastError.value = null
        runCatching {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        }.onFailure { err ->
            _lastError.value = err.message ?: "绑定 UserService 失败"
            _status.value = ShizukuStatus.NOT_RUNNING
        }
    }

    suspend fun scanAllTargets(
        systemComponents: List<String>,
        systemApps: List<String>,
        preinstalledApps: List<String>
    ): ScanSnapshot = withContext(Dispatchers.IO) {
        val installedSet = mutableSetOf<String>()
        val disabledSet = mutableSetOf<String>()
        val service = shellService

        if (service != null) {
            runCatching {
                val allOutput = service.exec(arrayOf("pm", "list", "packages", "--user", "0"))
                allOutput.lineSequence()
                    .map { it.removePrefix("package:").trim() }
                    .filter { it.isNotEmpty() }
                    .forEach { installedSet.add(it) }

                val disabledOutput = service.exec(arrayOf("pm", "list", "packages", "-d", "--user", "0"))
                disabledOutput.lineSequence()
                    .map { it.removePrefix("package:").trim() }
                    .filter { it.isNotEmpty() }
                    .forEach { disabledSet.add(it) }
            }
        }

        if (installedSet.isEmpty()) {
            context.packageManager.getInstalledApplications(0).forEach { app ->
                installedSet.add(app.packageName)
                if (!app.enabled) disabledSet.add(app.packageName)
            }
        }

        val pm = context.packageManager
        fun resolve(targets: List<String>): List<DetectedComponent> {
            return targets.filter { it in installedSet }.map { pkg ->
                val label = runCatching {
                    val info = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(info).toString()
                }.getOrDefault(pkg.substringAfterLast('.'))

                DetectedComponent(
                    packageName = pkg,
                    appLabel = label,
                    isDisabled = pkg in disabledSet
                )
            }.sortedBy { it.isDisabled }
        }

        ScanSnapshot(
            systemComponents = resolve(systemComponents),
            systemApps = resolve(systemApps),
            preinstalledApps = resolve(preinstalledApps)
        )
    }

    suspend fun uninstallPackages(packages: List<String>): Map<String, Boolean> =
        withContext(Dispatchers.IO) {
            val service = shellService ?: return@withContext emptyMap()
            packages.filter { PKG_REGEX.matches(it) }.associateWith { pkg ->
                runCatching {
                    val res = service.exec(arrayOf("pm", "uninstall", "-k", "--user", "0", pkg))
                    res.contains("Success", ignoreCase = true)
                }.getOrDefault(false)
            }
        }

    suspend fun disablePackages(packages: List<String>): Map<String, Boolean> =
        withContext(Dispatchers.IO) {
            val service = shellService ?: return@withContext emptyMap()
            packages.filter { PKG_REGEX.matches(it) }.associateWith { pkg ->
                runCatching {
                    val res = service.exec(arrayOf("pm", "disable-user", "--user", "0", pkg))
                    res.contains("disabled", ignoreCase = true) && !res.contains("Exception", ignoreCase = true)
                }.getOrDefault(false)
            }
        }

    suspend fun restoreRecord(record: CleanupRecord): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val service = shellService ?: return@withContext (false to "Shizuku 未连接")
            if (!PKG_REGEX.matches(record.packageName)) {
                return@withContext (false to "无效包名")
            }

            val output = runCatching {
                when (record.action) {
                    CleanupAction.UNINSTALLED -> {
                        val installRes = service.exec(
                            arrayOf("cmd", "package", "install-existing", "--user", "0", record.packageName)
                        )
                        service.exec(arrayOf("pm", "enable", "--user", "0", record.packageName))
                        installRes
                    }
                    CleanupAction.DISABLED -> {
                        service.exec(arrayOf("pm", "enable", "--user", "0", record.packageName))
                    }
                }
            }.getOrElse { "ERROR: ${it.message}" }

            val success = (output.contains("installed", ignoreCase = true) ||
                output.contains("enabled", ignoreCase = true) ||
                output.contains("Success", ignoreCase = true)) &&
                !output.contains("Exception", ignoreCase = true)
            success to output
        }
}
