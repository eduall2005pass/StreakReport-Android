package com.streakreport.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.streakreport.app.data.StreakRepository
import com.streakreport.app.logic.StreakAnalysis
import com.streakreport.app.logic.StringsBn.t
import com.streakreport.app.model.*
import com.streakreport.app.notifications.ReminderScheduler
import com.streakreport.app.ui.*
import com.streakreport.app.ui.theme.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : ComponentActivity() {
    private var isLockedState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = StreakRepository(this)
        ReminderScheduler.ensureChannel(this)
        ReminderScheduler.syncAlarms(this)
        val initial = repo.load()
        if (initial.cfg.pinHash != null) isLockedState.value = true

        setContent {
            StreakReportTheme {
                StreakReportApp(repo, isLockedState)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        val data = StreakRepository(this).load()
        if (data.cfg.pinHash != null) isLockedState.value = true
    }
}

@Composable
fun StreakReportApp(repo: StreakRepository, lockedState: MutableState<Boolean>) {
    val context = LocalContext.current
    var data by remember { mutableStateOf(repo.load()) }
    var activeTab by remember { mutableStateOf("home") }
    var today by remember { mutableStateOf(LocalDate.now()) }
    var viewMonth by remember { mutableStateOf(YearMonth.from(today)) }

    // Modals
    var showNotWell by remember { mutableStateOf(false) }
    var logFormType by remember { mutableStateOf<String?>(null) }
    var showSos by remember { mutableStateOf(false) }
    var showPlanSheet by remember { mutableStateOf(false) }
    var showPinSheet by remember { mutableStateOf(false) }

    fun updateData(transform: (AppData) -> AppData) {
        val next = transform(data)
        data = next
        repo.save(next)
    }

    fun activateStopAndRecovery(cur: AppData, dateStr: String): AppData {
        val rec = cur.recovery
        val newBest = if (rec.startDate != null) {
            val elapsed = ((StreakAnalysis.dayDiff(rec.startDate, dateStr) ?: 0) + 1).coerceIn(1, 7)
            maxOf(rec.bestDays, elapsed)
        } else rec.bestDays
        return cur.copy(
            recovery = rec.copy(
                startDate = dateStr,
                bestDays = newBest,
                stopModeUntil = System.currentTimeMillis() + 2 * 3600_000L,
                stopChecks = listOf(false, false, false)
            )
        )
    }

    // Notification permission launcher (Android 13+)
    val notiPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) ReminderScheduler.syncAlarms(context)
    }
    fun requestNotiPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notiPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Export / Import SAF launchers
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(repo.exportBackupJson(data).toByteArray()) }
                Toast.makeText(context, t(data.cfg.lang, "Backup saved.", "ব্যাকআপ সেভ হয়েছে।"), Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {}
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: ""
                val merged = repo.importBackupJson(data, raw)
                if (merged != null) {
                    data = merged
                    repo.save(merged)
                    Toast.makeText(context, t(data.cfg.lang, "Backup restored.", "ব্যাকআপ ফিরে এসেছে।"), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Not a valid StreakReport backup.", Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {}
        }
    }

    val todayStr = today.toString()
    val analysis = remember(data, todayStr) { StreakAnalysis.analyze(data, todayStr) }
    val forecast = remember(data, analysis, todayStr) {
        val target = today.plusDays(1).toString()
        StreakAnalysis.forecast(target, data.checkins[todayStr], data.days, analysis.observations)
    }

    val lang = data.cfg.lang
    val actsList = data.cfg.acts.ifEmpty { Constants.ACTS }
    val locale = if (lang == "bn") Locale("bn", "BD") else Locale("en", "GB")
    val dateHeader = remember(today, lang) { today.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", locale)) }

    Box(Modifier.fillMaxSize().background(SrBg)) {
        Scaffold(
            containerColor = SrBg,
            topBar = {
                Row(
                    modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("StreakReport", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = SrText)
                        Text(dateHeader, color = SrMute, fontSize = 12.5.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SrButton(t(lang, "বাংলা", "English")) {
                            updateData { it.copy(cfg = it.cfg.copy(lang = if (lang == "en") "bn" else "en")) }
                        }
                        SrButton(t(lang, "Urge help", "সাহায্য"), amber = true) { showSos = true }
                    }
                }
            },
            bottomBar = {
                NavigationBar(containerColor = SrCard, contentColor = SrMute) {
                    val items = listOf(
                        Triple("home", t(lang, "Today", "আজ"), Icons.Outlined.Home),
                        Triple("insights", t(lang, "Insights", "বিশ্লেষণ"), Icons.Outlined.BarChart),
                        Triple("notes", t(lang, "Notes", "নোট"), Icons.Outlined.Description),
                        Triple("settings", t(lang, "Settings", "সেটিংস"), Icons.Outlined.Settings)
                    )
                    items.forEach { (id, lbl, icon) ->
                        val sel = activeTab == id
                        NavigationBarItem(
                            selected = sel,
                            onClick = { activeTab = id },
                            icon = { Icon(icon, contentDescription = lbl) },
                            label = { Text(lbl, fontSize = 11.5.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = SrGreen,
                                selectedTextColor = SrGreen,
                                unselectedIconColor = SrMute,
                                unselectedTextColor = SrMute,
                                indicatorColor = SrGreen.copy(alpha = 0.12f)
                            )
                        )
                    }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (activeTab) {
                    "home" -> HomeScreen(
                        data = data, analysis = analysis, forecast = forecast,
                        today = today, viewMonth = viewMonth, onChangeMonth = { viewMonth = it },
                        onToggleDay = { k, v ->
                            updateData { cur ->
                                val nextDays = cur.days.toMutableMap()
                                if (v == null) nextDays.remove(k) else nextDays[k] = v
                                var next = cur.copy(days = nextDays)
                                if (v == "x" && k == todayStr) next = activateStopAndRecovery(next, k)
                                next
                            }
                        },
                        onOpenRelapseForm = { logFormType = "fall" },
                        onOpenNotWell = { showNotWell = true },
                        onToggleStopCheck = { idx ->
                            updateData { cur ->
                                val chks = cur.recovery.stopChecks.toMutableList()
                                while (chks.size <= idx) chks.add(false)
                                chks[idx] = !chks[idx]
                                cur.copy(recovery = cur.recovery.copy(stopChecks = chks))
                            }
                        },
                        onEndStopMode = { updateData { it.copy(recovery = it.recovery.copy(stopModeUntil = 0L)) } },
                        onStartRecovery = { updateData { it.copy(recovery = it.recovery.copy(startDate = todayStr)) } },
                        onSetRecoveryEnergy = { e ->
                            updateData { cur ->
                                val dl = cur.recovery.dailyLogs.toMutableMap()
                                val existing = dl[todayStr] ?: RecoveryDailyLog()
                                dl[todayStr] = existing.copy(energy = e)
                                cur.copy(recovery = cur.recovery.copy(dailyLogs = dl))
                            }
                        },
                        onToggleRecoveryTask = { idx ->
                            updateData { cur ->
                                val dl = cur.recovery.dailyLogs.toMutableMap()
                                val existing = dl[todayStr] ?: RecoveryDailyLog()
                                val ts = existing.tasks.toMutableList()
                                while (ts.size <= idx) ts.add(false)
                                ts[idx] = !ts[idx]
                                dl[todayStr] = existing.copy(tasks = ts)
                                cur.copy(recovery = cur.recovery.copy(dailyLogs = dl))
                            }
                        },
                        onSaveCheckin = { ci ->
                            updateData { cur -> cur.copy(checkins = cur.checkins + (todayStr to ci)) }
                        },
                        onToggleDailyNoti = {
                            requestNotiPermissionIfNeeded()
                            updateData { cur -> cur.copy(cfg = cur.cfg.copy(dailyNotiEnabled = !cur.cfg.dailyNotiEnabled)) }
                            ReminderScheduler.syncAlarms(context)
                        },
                        onLogReturn = { task, mins, target ->
                            updateData { cur -> cur.copy(returns = cur.returns + ReturnEntry(java.time.Instant.now().toString(), task, mins, target)) }
                        },
                        onLogRest = { reason, result ->
                            updateData { cur -> cur.copy(rests = cur.rests + RestEntry(java.time.Instant.now().toString(), reason, result)) }
                        }
                    )
                    "insights" -> InsightsScreen(
                        data = data, analysis = analysis, forecast = forecast, today = today,
                        onSetPeakNoti = { enabled, hour ->
                            if (enabled) requestNotiPermissionIfNeeded()
                            updateData { cur -> cur.copy(cfg = cur.cfg.copy(peakNotiEnabled = enabled, peakNotiHour = hour)) }
                            ReminderScheduler.syncAlarms(context)
                        }
                    )
                    "notes" -> NotesScreen(
                        data = data,
                        onAddFall = { logFormType = "fall" },
                        onAddUrge = { logFormType = "urge" },
                        onDeleteNote = { id -> updateData { cur -> cur.copy(log = cur.log.filterNot { it.id == id }) } }
                    )
                    "settings" -> SettingsScreen(
                        data = data,
                        onOpenPlanSheet = { showPlanSheet = true },
                        onOpenPinSheet = { showPinSheet = true },
                        onExportBackup = { exportLauncher.launch("streakreport-backup.json") },
                        onImportBackup = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                        onAddPlanRule = { rule -> updateData { cur -> cur.copy(cfg = cur.cfg.copy(plans = cur.cfg.plans + rule)) } },
                        onDeletePlanRule = { idx -> updateData { cur -> cur.copy(cfg = cur.cfg.copy(plans = cur.cfg.plans.filterIndexed { i, _ -> i != idx })) } }
                    )
                }
            }
        }

        if (showNotWell) {
            NotFeelingWellSheet(
                lang = lang,
                onDismiss = { showNotWell = false },
                onFinish = { entry ->
                    showNotWell = false
                    updateData { cur ->
                        var next = cur.copy(highrisk = cur.highrisk + entry)
                        if (entry.outcome == "happened") {
                            next = next.copy(days = next.days + (entry.date to "x"))
                            next = activateStopAndRecovery(next, entry.date)
                        }
                        next
                    }
                }
            )
        }
        if (logFormType != null) {
            LogFormSheet(
                lang = lang, type = logFormType!!, actsList = actsList,
                onDismiss = { logFormType = null },
                onSave = { entry ->
                    val tType = logFormType
                    logFormType = null
                    updateData { cur ->
                        var next = cur.copy(log = cur.log + entry)
                        if (tType == "fall") {
                            next = next.copy(days = next.days + (entry.date to "x"))
                            next = activateStopAndRecovery(next, entry.date)
                        }
                        next
                    }
                }
            )
        }
        if (showSos) {
            SosHelpSheet(
                lang = lang, actsList = actsList, letter = data.cfg.letter,
                onClose = { showSos = false },
                onGotThrough = { showSos = false; logFormType = "urge" }
            )
        }
        if (showPlanSheet) {
            UrgePlanSheet(
                lang = lang, actsList = actsList, letter = data.cfg.letter,
                onCancel = { showPlanSheet = false },
                onSave = { newActs, newLetter ->
                    showPlanSheet = false
                    updateData { cur -> cur.copy(cfg = cur.cfg.copy(acts = newActs, letter = newLetter)) }
                }
            )
        }
        if (showPinSheet) {
            PinSetupSheet(
                lang = lang, hasPin = data.cfg.pinHash != null,
                onCancel = { showPinSheet = false },
                onTurnOff = {
                    showPinSheet = false
                    updateData { cur -> cur.copy(cfg = cur.cfg.copy(pinHash = null)) }
                },
                onSavePin = { pin ->
                    showPinSheet = false
                    updateData { cur -> cur.copy(cfg = cur.cfg.copy(pinHash = StreakRepository.sha256Pin(pin))) }
                }
            )
        }
        val pinHash = data.cfg.pinHash
        if (lockedState.value && pinHash != null) {
            LockOverlay(lang = lang, pinHash = pinHash) { lockedState.value = false }
        }
    }
}
