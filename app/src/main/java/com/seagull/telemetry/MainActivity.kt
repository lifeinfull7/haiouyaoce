@file:OptIn(ExperimentalMaterial3Api::class)

package com.seagull.telemetry

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BgSurface = Color(0xFFF8FBF3)
private val CardGreen = Color(0xFFD5EFA9)
private val PillGreen = Color(0xFFC1DF92)
private val DarkGreenText = Color(0xFF1A2E05)
private val MutedText = Color(0xFF5A6351)
private val SubtleBtnBg = Color(0xFFEAEFE4)

class MainActivity : ComponentActivity() {
    private lateinit var shizukuManager: ShizukuManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        shizukuManager = ShizukuManager(applicationContext)
        shizukuManager.register()

        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF3E6900),
                    surface = BgSurface,
                    background = BgSurface
                )
            ) {
                SeagullTelemetryApp(shizukuManager)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        shizukuManager.refreshStatus(forceRebind = false)
    }

    override fun onDestroy() {
        super.onDestroy()
        shizukuManager.unregister()
    }
}

private fun copyPackageName(context: Context, pkg: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("package", pkg))
    Toast.makeText(context, "已复制：$pkg", Toast.LENGTH_SHORT).show()
}

@Composable
fun ListTypeTabs(
    activeTab: PackageListType,
    componentsSubtitle: String,
    appsSubtitle: String,
    preinstalledSubtitle: String,
    onSelect: (PackageListType) -> Unit
) {
    Surface(
        color = SubtleBtnBg,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                PackageListType.SYSTEM_COMPONENTS to componentsSubtitle,
                PackageListType.SYSTEM_APPS to appsSubtitle,
                PackageListType.PREINSTALLED_APPS to preinstalledSubtitle
            ).forEach { (type, subtitle) ->
                val selected = activeTab == type
                Surface(
                    color = if (selected) CardGreen else Color.Transparent,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelect(type) }
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = type.title,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) DarkGreenText else MutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = subtitle,
                            fontSize = 11.sp,
                            color = if (selected) DarkGreenText.copy(alpha = 0.8f) else MutedText.copy(alpha = 0.8f),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SeagullTelemetryApp(shizukuManager: ShizukuManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by shizukuManager.status.collectAsState()
    val lastError by shizukuManager.lastError.collectAsState()

    var currentPage by remember { mutableStateOf("home") }
    var activeTab by remember { mutableStateOf(PackageListType.SYSTEM_COMPONENTS) }
    var historyTab by remember { mutableStateOf(PackageListType.SYSTEM_COMPONENTS) }
    var systemComponentPackages by remember {
        mutableStateOf(TelemetryRepository.loadPackages(context, PackageListType.SYSTEM_COMPONENTS))
    }
    var systemAppPackages by remember {
        mutableStateOf(TelemetryRepository.loadPackages(context, PackageListType.SYSTEM_APPS))
    }
    var preinstalledAppPackages by remember {
        mutableStateOf(TelemetryRepository.loadPackages(context, PackageListType.PREINSTALLED_APPS))
    }
    var historyRecords by remember { mutableStateOf(TelemetryRepository.loadHistory(context)) }
    var scanSnapshot by remember { mutableStateOf(ScanSnapshot()) }
    var selectedPackages by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isScanning by remember { mutableStateOf(false) }
    var scrollTopTrigger by remember { mutableStateOf(0) }

    val activeDetectedList = when (activeTab) {
        PackageListType.SYSTEM_COMPONENTS -> scanSnapshot.systemComponents
        PackageListType.SYSTEM_APPS -> scanSnapshot.systemApps
        PackageListType.PREINSTALLED_APPS -> scanSnapshot.preinstalledApps
    }

    val componentsTotal = systemComponentPackages.size
    val componentsCleaned = (componentsTotal - scanSnapshot.systemComponents.count { !it.isDisabled }).coerceAtLeast(0)
    val appsTotal = systemAppPackages.size
    val appsCleaned = (appsTotal - scanSnapshot.systemApps.count { !it.isDisabled }).coerceAtLeast(0)
    val preinstalledTotal = preinstalledAppPackages.size
    val preinstalledCleaned = (preinstalledTotal - scanSnapshot.preinstalledApps.count { !it.isDisabled }).coerceAtLeast(0)

    fun triggerScan(scrollToTop: Boolean = false) {
        scope.launch {
            isScanning = true
            val result = shizukuManager.scanAllTargets(
                systemComponentPackages,
                systemAppPackages,
                preinstalledAppPackages
            )
            scanSnapshot = result
            val activePkgs = when (activeTab) {
                PackageListType.SYSTEM_COMPONENTS -> result.systemComponents
                PackageListType.SYSTEM_APPS -> result.systemApps
                PackageListType.PREINSTALLED_APPS -> result.preinstalledApps
            }.map { it.packageName }.toSet()
            selectedPackages = selectedPackages.intersect(activePkgs)
            isScanning = false
            if (scrollToTop) {
                scrollTopTrigger++
            }
        }
    }

    LaunchedEffect(status, systemComponentPackages, systemAppPackages, preinstalledAppPackages) {
        triggerScan(scrollToTop = true)
    }

    when (currentPage) {
        "home" -> HomeScreen(
            status = status,
            lastError = lastError,
            activeTab = activeTab,
            componentsCleanedCount = componentsCleaned,
            componentsTotalCount = componentsTotal,
            appsCleanedCount = appsCleaned,
            appsTotalCount = appsTotal,
            preinstalledCleanedCount = preinstalledCleaned,
            preinstalledTotalCount = preinstalledTotal,
            detectedList = activeDetectedList,
            selectedPackages = selectedPackages,
            historyCount = historyRecords.size,
            isScanning = isScanning,
            scrollTopTrigger = scrollTopTrigger,
            onSwitchTab = { newTab ->
                if (activeTab != newTab) {
                    activeTab = newTab
                    selectedPackages = emptySet()
                }
            },
            onOpenChecklist = { currentPage = "checklist" },
            onOpenHistory = {
                historyTab = activeTab
                currentPage = "history"
            },
            onRefresh = {
                shizukuManager.refreshStatus(forceRebind = true)
                triggerScan(scrollToTop = true)
            },
            onStatusCardClick = {
                when (status) {
                    ShizukuStatus.CONNECTED -> {
                        triggerScan(scrollToTop = true)
                    }
                    ShizukuStatus.NO_PERMISSION -> {
                        shizukuManager.requestPermission()
                    }
                    ShizukuStatus.CONNECTING -> {
                        shizukuManager.refreshStatus(forceRebind = true)
                    }
                    ShizukuStatus.NOT_RUNNING -> {
                        val requested = shizukuManager.requestPermission()
                        if (!requested) {
                            val launch = context.packageManager
                                .getLaunchIntentForPackage("moe.shizuku.privileged.api")
                            if (launch != null) {
                                Toast.makeText(context, "正在打开 Shizuku，请先启动服务", Toast.LENGTH_SHORT).show()
                                context.startActivity(launch)
                            } else {
                                Toast.makeText(context, "未检测到 Shizuku，请先安装并启动服务", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            },
            onToggleSelect = { pkg ->
                selectedPackages = if (pkg in selectedPackages) {
                    selectedPackages - pkg
                } else {
                    selectedPackages + pkg
                }
            },
            onToggleSelectAll = {
                selectedPackages = if (selectedPackages.size == activeDetectedList.size && activeDetectedList.isNotEmpty()) {
                    emptySet()
                } else {
                    activeDetectedList.map { it.packageName }.toSet()
                }
            },
            onDisableSelected = {
                scope.launch {
                    val labelMap = activeDetectedList.associate { it.packageName to it.appLabel }
                    val results = shizukuManager.disablePackages(selectedPackages.toList())
                    val now = System.currentTimeMillis()
                    val succeeded = results.filterValues { it }.keys.map { pkg ->
                        CleanupRecord(pkg, labelMap[pkg] ?: pkg, CleanupAction.DISABLED, now, activeTab)
                    }
                    if (succeeded.isNotEmpty()) {
                        historyRecords = TelemetryRepository.addHistoryRecords(context, succeeded)
                    }
                    Toast.makeText(context, "停用成功：${succeeded.size} / ${results.size}", Toast.LENGTH_SHORT).show()
                    selectedPackages = emptySet()
                    triggerScan(scrollToTop = true)
                }
            },
            onUninstallSelected = {
                scope.launch {
                    val labelMap = activeDetectedList.associate { it.packageName to it.appLabel }
                    val results = shizukuManager.uninstallPackages(selectedPackages.toList())
                    val now = System.currentTimeMillis()
                    val succeeded = results.filterValues { it }.keys.map { pkg ->
                        CleanupRecord(pkg, labelMap[pkg] ?: pkg, CleanupAction.UNINSTALLED, now, activeTab)
                    }
                    if (succeeded.isNotEmpty()) {
                        historyRecords = TelemetryRepository.addHistoryRecords(context, succeeded)
                    }
                    Toast.makeText(context, "卸载成功：${succeeded.size} / ${results.size}", Toast.LENGTH_SHORT).show()
                    selectedPackages = emptySet()
                    triggerScan(scrollToTop = true)
                }
            }
        )

        "checklist" -> ChecklistScreen(
            activeTab = activeTab,
            systemComponents = systemComponentPackages,
            systemApps = systemAppPackages,
            preinstalledApps = preinstalledAppPackages,
            installedSet = (scanSnapshot.systemComponents + scanSnapshot.systemApps + scanSnapshot.preinstalledApps)
                .map { it.packageName }.toSet(),
            onSwitchTab = { activeTab = it },
            onBack = { currentPage = "home" },
            onAddPackages = { type, rawInput ->
                val currentList = when (type) {
                    PackageListType.SYSTEM_COMPONENTS -> systemComponentPackages
                    PackageListType.SYSTEM_APPS -> systemAppPackages
                    PackageListType.PREINSTALLED_APPS -> preinstalledAppPackages
                }
                val parsed = TelemetryRepository.parsePackagesInput(rawInput)
                val toAdd = parsed.filter { it !in currentList }
                if (toAdd.isNotEmpty()) {
                    val updated = toAdd + currentList
                    when (type) {
                        PackageListType.SYSTEM_COMPONENTS -> systemComponentPackages = updated
                        PackageListType.SYSTEM_APPS -> systemAppPackages = updated
                        PackageListType.PREINSTALLED_APPS -> preinstalledAppPackages = updated
                    }
                    TelemetryRepository.savePackages(context, type, updated)
                    Toast.makeText(context, "已向${type.title}新增 ${toAdd.size} 个包名", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "未发现可添加的新包名", Toast.LENGTH_SHORT).show()
                }
            },
            onRemovePackage = { type, pkg ->
                when (type) {
                    PackageListType.SYSTEM_COMPONENTS -> {
                        val updated = systemComponentPackages - pkg
                        systemComponentPackages = updated
                        TelemetryRepository.savePackages(context, type, updated)
                    }
                    PackageListType.SYSTEM_APPS -> {
                        val updated = systemAppPackages - pkg
                        systemAppPackages = updated
                        TelemetryRepository.savePackages(context, type, updated)
                    }
                    PackageListType.PREINSTALLED_APPS -> {
                        val updated = preinstalledAppPackages - pkg
                        preinstalledAppPackages = updated
                        TelemetryRepository.savePackages(context, type, updated)
                    }
                }
            },
            onResetDefault = { type ->
                val defaults = TelemetryRepository.resetToDefault(context, type)
                when (type) {
                    PackageListType.SYSTEM_COMPONENTS -> systemComponentPackages = defaults
                    PackageListType.SYSTEM_APPS -> systemAppPackages = defaults
                    PackageListType.PREINSTALLED_APPS -> preinstalledAppPackages = defaults
                }
                Toast.makeText(context, "已恢复默认${type.title}（${defaults.size} 项）", Toast.LENGTH_SHORT).show()
            },
            onCopyPackage = { pkg -> copyPackageName(context, pkg) }
        )

        "history" -> HistoryScreen(
            status = status,
            activeTab = historyTab,
            records = historyRecords,
            onSwitchTab = { historyTab = it },
            onBack = {
                currentPage = "home"
                triggerScan(scrollToTop = true)
            },
            onRestoreOne = { record ->
                scope.launch {
                    val (ok, msg) = shizukuManager.restoreRecord(record)
                    if (ok) {
                        historyRecords = TelemetryRepository.removeHistoryRecord(context, record.packageName)
                        Toast.makeText(context, "已恢复：${record.appLabel}", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "恢复失败：$msg", Toast.LENGTH_LONG).show()
                    }
                }
            },
            onRestoreCategory = { type ->
                scope.launch {
                    var okCount = 0
                    val snapshot = historyRecords.filter { it.listType == type }
                    snapshot.forEach { rec ->
                        val (ok, _) = shizukuManager.restoreRecord(rec)
                        if (ok) {
                            okCount++
                            historyRecords = TelemetryRepository.removeHistoryRecord(context, rec.packageName)
                        }
                    }
                    Toast.makeText(context, "${type.title}恢复完成：$okCount / ${snapshot.size}", Toast.LENGTH_SHORT).show()
                }
            },
            onClearCategory = { type ->
                historyRecords = TelemetryRepository.clearHistoryByType(context, type)
                Toast.makeText(context, "已清空${type.title}记录", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@Composable
fun HomeScreen(
    status: ShizukuStatus,
    lastError: String?,
    activeTab: PackageListType,
    componentsCleanedCount: Int,
    componentsTotalCount: Int,
    appsCleanedCount: Int,
    appsTotalCount: Int,
    preinstalledCleanedCount: Int,
    preinstalledTotalCount: Int,
    detectedList: List<DetectedComponent>,
    selectedPackages: Set<String>,
    historyCount: Int,
    isScanning: Boolean,
    scrollTopTrigger: Int,
    onSwitchTab: (PackageListType) -> Unit,
    onOpenChecklist: () -> Unit,
    onOpenHistory: () -> Unit,
    onRefresh: () -> Unit,
    onStatusCardClick: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onToggleSelectAll: () -> Unit,
    onDisableSelected: () -> Unit,
    onUninstallSelected: () -> Unit
) {
    var showConfirmUninstall by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(activeTab, scrollTopTrigger) {
        listState.scrollToItem(0)
    }

    val activeCleaned = when (activeTab) {
        PackageListType.SYSTEM_COMPONENTS -> componentsCleanedCount
        PackageListType.SYSTEM_APPS -> appsCleanedCount
        PackageListType.PREINSTALLED_APPS -> preinstalledCleanedCount
    }
    val activeTotal = when (activeTab) {
        PackageListType.SYSTEM_COMPONENTS -> componentsTotalCount
        PackageListType.SYSTEM_APPS -> appsTotalCount
        PackageListType.PREINSTALLED_APPS -> preinstalledTotalCount
    }

    Scaffold(
        containerColor = BgSurface,
        bottomBar = {
            if (selectedPackages.isNotEmpty()) {
                Surface(
                    tonalElevation = 6.dp,
                    color = Color.White,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDisableSelected,
                            enabled = status == ShizukuStatus.CONNECTED,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text("停用 (${selectedPackages.size})")
                        }
                        Button(
                            onClick = { showConfirmUninstall = true },
                            enabled = status == ShizukuStatus.CONNECTED,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3E6900))
                        ) {
                            Text("卸载 (${selectedPackages.size})")
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onOpenChecklist) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "组件检查清单",
                        tint = Color(0xFF1F241B)
                    )
                }
                Text(
                    text = "遥测组件清理",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF1F241B),
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onOpenHistory) {
                    BadgedBox(
                        badge = {
                            if (historyCount > 0) {
                                Badge(containerColor = Color(0xFF3E6900)) {
                                    Text(historyCount.toString(), color = Color.White)
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = "恢复记录",
                            tint = Color(0xFF1F241B)
                        )
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "重新扫描",
                        tint = Color(0xFF1F241B)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val statusText = when (status) {
                ShizukuStatus.CONNECTED -> "Shizuku 已连接"
                ShizukuStatus.CONNECTING -> "Shizuku 连接中..."
                ShizukuStatus.NO_PERMISSION -> "点击授权 Shizuku"
                ShizukuStatus.NOT_RUNNING -> "Shizuku 未运行（点击连接）"
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(30.dp))
                    .clickable { onStatusCardClick() },
                color = CardGreen,
                shape = RoundedCornerShape(30.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Surface(color = PillGreen, shape = CircleShape) {
                            Text(
                                text = statusText,
                                color = DarkGreenText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = if (isScanning) "扫描中..." else "$activeCleaned/$activeTotal",
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            color = DarkGreenText
                        )
                        if (!lastError.isNullOrBlank()) {
                            Text(
                                text = lastError,
                                fontSize = 11.sp,
                                color = Color(0xFF7A2E00),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier.size(66.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(PillGreen)
                        )
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .rotate(45f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(PillGreen)
                        )
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = DarkGreenText,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            ListTypeTabs(
                activeTab = activeTab,
                componentsSubtitle = "$componentsCleanedCount/$componentsTotalCount",
                appsSubtitle = "$appsCleanedCount/$appsTotalCount",
                preinstalledSubtitle = "$preinstalledCleanedCount/$preinstalledTotalCount",
                onSelect = onSwitchTab
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = when (activeTab) {
                        PackageListType.SYSTEM_COMPONENTS -> "已识别系统组件"
                        PackageListType.SYSTEM_APPS -> "已识别系统 App"
                        PackageListType.PREINSTALLED_APPS -> "已识别预装 App"
                    },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF1F241B)
                )
                Text(
                    text = if (selectedPackages.size == detectedList.size && detectedList.isNotEmpty()) "取消全选" else "全选",
                    fontSize = 14.sp,
                    color = if (detectedList.isEmpty()) Color(0xFF9EA597) else Color(0xFF3E6900),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = detectedList.isNotEmpty()) { onToggleSelectAll() }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (detectedList.isEmpty() && !isScanning) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = Color(0xFF8CB359),
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("${activeTab.title}内未检测到已安装项", color = MutedText, fontSize = 14.sp)
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(detectedList, key = { it.packageName }) { item ->
                        val checked = item.packageName in selectedPackages
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .clickable { onToggleSelect(item.packageName) },
                            color = Color.White,
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = item.appLabel,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF1F241B),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (item.isDisabled) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Surface(
                                                color = SubtleBtnBg,
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = "已停用",
                                                    fontSize = 11.sp,
                                                    color = MutedText,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = item.packageName,
                                        fontSize = 12.sp,
                                        color = MutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { onToggleSelect(item.packageName) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showConfirmUninstall) {
        AlertDialog(
            onDismissRequest = { showConfirmUninstall = false },
            title = { Text("确认卸载所选项？") },
            text = {
                Text("将卸载 ${selectedPackages.size} 项并自动记入“恢复记录”，随时可一键还原。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirmUninstall = false
                    onUninstallSelected()
                }) { Text("确认卸载") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmUninstall = false }) { Text("取消") }
            }
        )
    }
}

@Composable
fun HistoryScreen(
    status: ShizukuStatus,
    activeTab: PackageListType,
    records: List<CleanupRecord>,
    onSwitchTab: (PackageListType) -> Unit,
    onBack: () -> Unit,
    onRestoreOne: (CleanupRecord) -> Unit,
    onRestoreCategory: (PackageListType) -> Unit,
    onClearCategory: (PackageListType) -> Unit
) {
    val dateFormatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    var showConfirmRestoreAll by remember { mutableStateOf(false) }
    var showConfirmClear by remember { mutableStateOf(false) }

    val componentsCount = records.count { it.listType == PackageListType.SYSTEM_COMPONENTS }
    val appsCount = records.count { it.listType == PackageListType.SYSTEM_APPS }
    val preinstalledCount = records.count { it.listType == PackageListType.PREINSTALLED_APPS }
    val filteredRecords = records.filter { it.listType == activeTab }

    Scaffold(containerColor = BgSurface) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(SubtleBtnBg)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = Color(0xFF1F241B)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (filteredRecords.isNotEmpty()) {
                        IconButton(
                            onClick = { showConfirmClear = true },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(SubtleBtnBg)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = "清空本类记录",
                                tint = Color(0xFF1F241B)
                            )
                        }
                        Surface(
                            color = if (status == ShizukuStatus.CONNECTED) CardGreen else SubtleBtnBg,
                            shape = CircleShape,
                            modifier = Modifier
                                .height(44.dp)
                                .clip(CircleShape)
                                .clickable(enabled = status == ShizukuStatus.CONNECTED) {
                                    showConfirmRestoreAll = true
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Restore,
                                    contentDescription = null,
                                    tint = DarkGreenText,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "全部恢复",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = DarkGreenText
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = "清理恢复记录",
                fontSize = 32.sp,
                fontWeight = FontWeight.Normal,
                color = Color(0xFF1F241B)
            )
            Text(
                text = "共 ${records.size} 条记录 · 当前分类 ${filteredRecords.size} 条",
                fontSize = 13.sp,
                color = MutedText,
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)
            )

            ListTypeTabs(
                activeTab = activeTab,
                componentsSubtitle = "$componentsCount 条",
                appsSubtitle = "$appsCount 条",
                preinstalledSubtitle = "$preinstalledCount 条",
                onSelect = onSwitchTab
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (filteredRecords.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text("${activeTab.title}暂无卸载或停用记录", color = MutedText, fontSize = 14.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(filteredRecords, key = { it.packageName }) { record ->
                        Surface(
                            color = Color.White,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = record.appLabel,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF1F241B),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Surface(
                                            color = SubtleBtnBg,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = if (record.action == CleanupAction.UNINSTALLED) "已卸载" else "已停用",
                                                fontSize = 11.sp,
                                                color = MutedText,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = record.packageName,
                                        fontSize = 12.sp,
                                        color = MutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "操作时间：${dateFormatter.format(Date(record.timestamp))}",
                                        fontSize = 11.sp,
                                        color = Color(0xFF8A9282),
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.width(10.dp))

                                FilledTonalButton(
                                    onClick = { onRestoreOne(record) },
                                    enabled = status == ShizukuStatus.CONNECTED,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = CardGreen,
                                        contentColor = DarkGreenText
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text("恢复", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showConfirmRestoreAll) {
        AlertDialog(
            onDismissRequest = { showConfirmRestoreAll = false },
            title = { Text("一键恢复本类记录？") },
            text = { Text("将依次恢复「${activeTab.title}」中的全部 ${filteredRecords.size} 条记录。") },
            confirmButton = {
                TextButton(onClick = {
                    showConfirmRestoreAll = false
                    onRestoreCategory(activeTab)
                }) { Text("确认恢复") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmRestoreAll = false }) { Text("取消") }
            }
        )
    }

    if (showConfirmClear) {
        AlertDialog(
            onDismissRequest = { showConfirmClear = false },
            title = { Text("清空本类记录？") },
            text = { Text("仅清空「${activeTab.title}」的 ${filteredRecords.size} 条历史记录（不影响手机中已停用/卸载的状态和其他分类记录）。") },
            confirmButton = {
                TextButton(onClick = {
                    showConfirmClear = false
                    onClearCategory(activeTab)
                }) { Text("确认清空") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmClear = false }) { Text("取消") }
            }
        )
    }
}

@Composable
fun ChecklistScreen(
    activeTab: PackageListType,
    systemComponents: List<String>,
    systemApps: List<String>,
    preinstalledApps: List<String>,
    installedSet: Set<String>,
    onSwitchTab: (PackageListType) -> Unit,
    onBack: () -> Unit,
    onAddPackages: (PackageListType, String) -> Unit,
    onRemovePackage: (PackageListType, String) -> Unit,
    onResetDefault: (PackageListType) -> Unit,
    onCopyPackage: (String) -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var inputPkg by remember { mutableStateOf("") }

    val packages = when (activeTab) {
        PackageListType.SYSTEM_COMPONENTS -> systemComponents
        PackageListType.SYSTEM_APPS -> systemApps
        PackageListType.PREINSTALLED_APPS -> preinstalledApps
    }

    Scaffold(containerColor = BgSurface) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(SubtleBtnBg)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = Color(0xFF1F241B)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    IconButton(
                        onClick = { onResetDefault(activeTab) },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(SubtleBtnBg)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = "恢复默认清单",
                            tint = Color(0xFF1F241B)
                        )
                    }
                    IconButton(
                        onClick = { showAddDialog = true },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(CardGreen)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "添加包名",
                            tint = DarkGreenText
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = activeTab.title,
                fontSize = 30.sp,
                fontWeight = FontWeight.Normal,
                color = Color(0xFF1F241B)
            )
            Text(
                text = "当前监控 ${packages.size} 个包名 · 点击条目可复制",
                fontSize = 13.sp,
                color = MutedText,
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)
            )

            ListTypeTabs(
                activeTab = activeTab,
                componentsSubtitle = "${systemComponents.size} 项",
                appsSubtitle = "${systemApps.size} 项",
                preinstalledSubtitle = "${preinstalledApps.size} 项",
                onSelect = onSwitchTab
            )

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(packages, key = { it }) { pkg ->
                    val isInstalled = pkg in installedSet
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { onCopyPackage(pkg) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pkg,
                                    fontSize = 14.sp,
                                    color = Color(0xFF1F241B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isInstalled) "本机已安装" else "未安装",
                                    fontSize = 12.sp,
                                    color = if (isInstalled) Color(0xFF3E6900) else MutedText
                                )
                            }
                            IconButton(onClick = { onRemovePackage(activeTab, pkg) }) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "移除",
                                    tint = MutedText
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("添加到${activeTab.title}") },
            text = {
                OutlinedTextField(
                    value = inputPkg,
                    onValueChange = { inputPkg = it },
                    placeholder = { Text("支持单个或直接粘贴多行/JSON列表") },
                    maxLines = 5
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onAddPackages(activeTab, inputPkg)
                    inputPkg = ""
                    showAddDialog = false
                }) { Text("添加") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("取消") }
            }
        )
    }
}
