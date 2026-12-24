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

class ShizukuManager(private val context: Context) {

    companion object {
        const val REQUEST_CODE_SHIZUKU = 1001
        private val PKG_REGEX = Regex("^[a-zA-Z0-9._]+$")
    }

    private var shellService: IShellService? = null

    private val _status = MutableStateFlow(ShizukuStatus.NOT_RUNNING)
    val status: StateFlow<ShizukuStatus> = _status

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShellUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("seagull_shell")
            .debuggable(false)
            .version(10001)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service != null && service.pingBinder()) {
                shellService = IShellService.Stub.asInterface(service)
                _status.value = ShizukuStatus.CONNECTED
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            refreshStatus()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { refreshStatus() }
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
                refreshStatus()
            }
        }

    fun register() {
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refreshStatus()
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

    fun refreshStatus() {
        if (!Shizuku.pingBinder()) {
            _status.value = ShizukuStatus.NOT_RUNNING
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            if (shellService?.asBinder()?.pingBinder() == true) {
                _status.value = ShizukuStatus.CONNECTED
            } else {
                bindService()
            }
        } else {
            _status.value = ShizukuStatus.NO_PERMISSION
        }
    }

    fun requestPermission() {
        if (!Shizuku.pingBinder()) {
            _status.value = ShizukuStatus.NOT_RUNNING
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            bindService()
        } else {
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        }
    }

    private fun bindService() {
        _status.value = ShizukuStatus.CONNECTING
        runCatching {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        }.onFailure {
            _status.value = ShizukuStatus.NOT_RUNNING
        }
    }

    suspend fun scanInstalledTargets(targetPackages: List<String>): List<DetectedComponent> =
        withContext(Dispatchers.IO) {
            val installedSet = mutableSetOf<String>()
            val disabledSet = mutableSetOf<String>()
            val service = shellService

            if (service != null) {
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
            } else {
                context.packageManager.getInstalledApplications(0).forEach { app ->
                    installedSet.add(app.packageName)
                    if (!app.enabled) disabledSet.add(app.packageName)
                }
            }

            val pm = context.packageManager
            targetPackages.filter { it in installedSet }.map { pkg ->
                val label = runCatching {
                    val info = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(info).toString()
                }.getOrDefault(pkg.substringAfterLast('.'))

                DetectedComponent(
                    packageName = pkg,
                    appLabel = label,
                    isDisabled = pkg in disabledSet
                )
            }
        }

    suspend fun uninstallPackages(packages: List<String>): Map<String, Boolean> =
        withContext(Dispatchers.IO) {
            val service = shellService ?: return@withContext emptyMap()
            packages.filter { PKG_REGEX.matches(it) }.associateWith { pkg ->
                val res = service.exec(arrayOf("pm", "uninstall", "-k", "--user", "0", pkg))
                res.contains("Success", ignoreCase = true)
            }
        }

    suspend fun disablePackages(packages: List<String>): Map<String, Boolean> =
        withContext(Dispatchers.IO) {
            val service = shellService ?: return@withContext emptyMap()
            packages.filter { PKG_REGEX.matches(it) }.associateWith { pkg ->
                val res = service.exec(arrayOf("pm", "disable-user", "--user", "0", pkg))
                res.contains("disabled", ignoreCase = true) && !res.contains("Exception", ignoreCase = true)
            }
        }

    suspend fun restoreRecord(record: CleanupRecord): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val service = shellService ?: return@withContext (false to "Shizuku 未连接")
            if (!PKG_REGEX.matches(record.packageName)) {
                return@withContext (false to "无效包名")
            }

            val output = when (record.action) {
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

            val success = (output.contains("installed", ignoreCase = true) ||
                output.contains("enabled", ignoreCase = true) ||
                output.contains("Success", ignoreCase = true)) &&
                !output.contains("Exception", ignoreCase = true)
            success to output
        }
}
