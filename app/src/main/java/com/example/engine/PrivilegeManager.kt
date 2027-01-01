/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.example.data.model.ActiveBackend
import com.example.service.KeepAliveAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.lang.reflect.Method

enum class PermissionState(val label: String) {
    GRANTED("Granted"),
    DENIED("Denied"),
    NOT_RUNNING("Not Running"),
    NOT_INSTALLED("Not Installed"),
    UNAVAILABLE("Unavailable"),
}

sealed interface ShizukuEvent {
    data object BinderReceived : ShizukuEvent
    data object BinderDead : ShizukuEvent
    data class PermissionResult(val granted: Boolean) : ShizukuEvent
}

enum class ShizukuRequestOutcome {
    ALREADY_GRANTED_OPENED_MANAGER,
    ALREADY_GRANTED,
    DIALOG_SHOWN,
    NEEDS_PRE_V11_RUNTIME_PERMISSION,
    NOT_RUNNING_LAUNCHED_MANAGER,
    NOT_INSTALLED,
    FAILED,
}

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
) {
    val isSuccess: Boolean get() = exitCode == 0
}

data class PrivilegeStatus(
    val rootState: PermissionState = PermissionState.UNAVAILABLE,
    val rootDetail: String = "Checking...",
    val shizukuState: PermissionState = PermissionState.NOT_INSTALLED,
    val shizukuDetail: String = "Checking...",
    val lastCheckedAt: Long = 0L,
)

/**
 * Provides real privileged command execution and event streaming via Root (`su`) or official Shizuku SDK.
 * Never fakes permission grants: honestly reports device capabilities when neither backend is present.
 */
class PrivilegeManager(private val context: Context) {

    @Volatile
    private var resolvedSuBinary: String? = null

    @Volatile
    private var listenersRegistered = false

    private val _shizukuEvents = MutableSharedFlow<ShizukuEvent>(extraBufferCapacity = 16)
    val shizukuEvents: SharedFlow<ShizukuEvent> = _shizukuEvents.asSharedFlow()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        _shizukuEvents.tryEmit(ShizukuEvent.BinderReceived)
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        _shizukuEvents.tryEmit(ShizukuEvent.BinderDead)
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_REQUEST_CODE) {
            _shizukuEvents.tryEmit(
                ShizukuEvent.PermissionResult(grantResult == PackageManager.PERMISSION_GRANTED),
            )
        }
    }

    fun initShizukuListeners() {
        if (listenersRegistered) return
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
            listenersRegistered = true
        }
    }

    suspend fun probeRoot(): Pair<PermissionState, String> = withContext(Dispatchers.IO) {
        val candidatePaths = listOf(
            "su",
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/data/adb/magisk/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/ap/bin/su",
        )

        var sawExistingBinary = false
        var lastError = ""
        var timedOut = false

        for (candidate in candidatePaths) {
            if (candidate != "su" && !runCatching { File(candidate).exists() }.getOrDefault(false)) {
                continue
            }
            if (candidate != "su") sawExistingBinary = true

            val testResult = withTimeoutOrNull(3500L) {
                runRootCommandInternal(candidate, "id")
            }
            if (testResult == null) {
                timedOut = true
                lastError = "su prompt timed out ($candidate)"
                continue
            }
            if (testResult.isSuccess && testResult.stdout.contains("uid=0")) {
                resolvedSuBinary = candidate
                val idSummary = testResult.stdout.lineSequence().firstOrNull()?.take(48) ?: "uid=0(root)"
                return@withContext PermissionState.GRANTED to "Root active · $idSummary"
            } else if (testResult.stderr.isNotBlank()) {
                sawExistingBinary = true
                lastError = testResult.stderr
            }
        }

        if (timedOut) {
            PermissionState.DENIED to lastError.ifBlank { "su prompt timed out" }
        } else if (sawExistingBinary) {
            PermissionState.DENIED to lastError.ifBlank { "Root permission denied by manager" }
        } else {
            PermissionState.UNAVAILABLE to "No su binary detected on this device"
        }
    }

    suspend fun probeShizuku(): Pair<PermissionState, String> = withContext(Dispatchers.IO) {
        // Check pingBinder() FIRST so both Shizuku and Sui (Magisk/KSU module without Shizuku APK) are detected.
        val binderAlive = isShizukuBinderAlive()
        if (!binderAlive) {
            return@withContext if (isShizukuInstalled()) {
                PermissionState.NOT_RUNNING to "Shizuku installed · Start service via Wireless Debugging or ADB"
            } else {
                PermissionState.NOT_INSTALLED to "Install Shizuku to run without root"
            }
        }

        val granted = isShizukuPermissionGranted()
        if (granted) {
            val uid = runCatching { Shizuku.getUid() }.getOrDefault(2000)
            val version = runCatching { Shizuku.getVersion() }.getOrNull()
            val modeLabel = if (uid == 0) "Root" else "ADB shell"
            val apiTag = version?.let { " · API v$it" }.orEmpty()
            PermissionState.GRANTED to "Shizuku active · $modeLabel (uid=$uid)$apiTag"
        } else {
            PermissionState.DENIED to "Shizuku running · Tap Request Shizuku Access"
        }
    }

    suspend fun refreshStatus(): PrivilegeStatus {
        val (rootState, rootDetail) = probeRoot()
        val (shizukuState, shizukuDetail) = probeShizuku()
        return PrivilegeStatus(
            rootState = rootState,
            rootDetail = rootDetail,
            shizukuState = shizukuState,
            shizukuDetail = shizukuDetail,
            lastCheckedAt = System.currentTimeMillis(),
        )
    }

    fun isShizukuBinderAlive(): Boolean {
        return runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    }

    fun isShizukuPermissionGranted(): Boolean {
        if (!isShizukuBinderAlive()) return false
        return runCatching {
            if (Shizuku.isPreV11()) {
                context.checkSelfPermission(SHIZUKU_PERMISSION) == PackageManager.PERMISSION_GRANTED
            } else {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }
        }.getOrDefault(false)
    }

    fun isShizukuInstalled(): Boolean {
        for (pkg in SHIZUKU_PACKAGES) {
            val found = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(pkg, 0)
                }
                true
            }.getOrDefault(false)
            if (found) return true
        }
        return false
    }

    fun launchShizukuManager(): Boolean {
        for (pkg in SHIZUKU_PACKAGES) {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (started) return true
        }
        return false
    }

    fun requestShizukuPermission(openManagerIfGranted: Boolean = true): ShizukuRequestOutcome {
        initShizukuListeners()
        if (!isShizukuBinderAlive()) {
            return if (launchShizukuManager()) {
                ShizukuRequestOutcome.NOT_RUNNING_LAUNCHED_MANAGER
            } else {
                ShizukuRequestOutcome.NOT_INSTALLED
            }
        }

        if (isShizukuPermissionGranted()) {
            return if (openManagerIfGranted && launchShizukuManager()) {
                ShizukuRequestOutcome.ALREADY_GRANTED_OPENED_MANAGER
            } else {
                ShizukuRequestOutcome.ALREADY_GRANTED
            }
        }

        val preV11 = runCatching { Shizuku.isPreV11() }.getOrDefault(false)
        if (preV11) {
            return ShizukuRequestOutcome.NEEDS_PRE_V11_RUNTIME_PERMISSION
        }

        return runCatching {
            Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
            ShizukuRequestOutcome.DIALOG_SHOWN
        }.getOrElse {
            if (launchShizukuManager()) ShizukuRequestOutcome.NOT_RUNNING_LAUNCHED_MANAGER
            else ShizukuRequestOutcome.FAILED
        }
    }

    suspend fun runRootCommand(command: String, timeoutMs: Long = 5000L): ShellResult =
        withContext(Dispatchers.IO) {
            val su = resolvedSuBinary ?: "su"
            withTimeoutOrNull(timeoutMs) {
                runRootCommandInternal(su, command)
            } ?: ShellResult(-1, "", "Command timed out")
        }

    private fun runRootCommandInternal(suBinary: String, command: String): ShellResult {
        return try {
            val process = ProcessBuilder(suBinary, "-c", command).start()
            val stdout = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val stderr = process.errorStream.bufferedReader().use { it.readText() }.trim()
            val exitCode = process.waitFor()
            ShellResult(exitCode, stdout, stderr)
        } catch (e: Exception) {
            ShellResult(-1, "", e.message ?: "Failed to execute su")
        }
    }

    fun startRootEventStream(devicePaths: Set<String> = emptySet()): Process? {
        val su = resolvedSuBinary ?: "su"
        val validatedPaths = devicePaths.filter { EvdevParser.isSafeDevicePath(it) }
        val command = if (validatedPaths.size == 1) {
            "getevent -lt ${validatedPaths.first()}"
        } else {
            "getevent -lt"
        }
        return try {
            ProcessBuilder(su, "-c", command)
                .redirectErrorStream(true)
                .start()
        } catch (_: Exception) {
            null
        }
    }

    fun startShizukuEventStream(devicePaths: Set<String>): ShizukuRemoteStream? {
        if (!isShizukuPermissionGranted()) return null
        val validatedPaths = devicePaths.filter { EvdevParser.isSafeDevicePath(it) }
        val shellCmd = if (validatedPaths.size == 1) {
            "getevent -lt ${validatedPaths.first()} 2>&1"
        } else {
            "getevent -lt 2>&1"
        }
        return spawnShizukuProcess(arrayOf("sh", "-c", shellCmd))
    }

    suspend fun runShizukuCommand(cmd: Array<String>): ShellResult = withContext(Dispatchers.IO) {
        if (!isShizukuBinderAlive()) {
            return@withContext ShellResult(-1, "", "Shizuku service is not running")
        }
        if (!isShizukuPermissionGranted()) {
            return@withContext ShellResult(-1, "", "Shizuku permission not granted")
        }
        val stream = spawnShizukuProcess(cmd)
            ?: return@withContext ShellResult(-1, "", "Failed to spawn Shizuku process")
        return@withContext try {
            val stdout = stream.readAllOutput()
            val stderr = stream.readAllError()
            val exitCode = stream.waitForExit()
            ShellResult(exitCode, stdout, stderr)
        } catch (e: Exception) {
            ShellResult(-1, "", e.message ?: "Shizuku execution failed")
        } finally {
            stream.destroy()
        }
    }

    private fun spawnShizukuProcess(cmd: Array<String>): ShizukuRemoteStream? {
        // 1. Primary path: invoke Shizuku's internal `newProcess(String[], String[], String)` returning a Java Process
        val reflectedProcess = runCatching {
            val method = shizukuNewProcessMethod ?: return@runCatching null
            method.invoke(null, cmd, null, null) as? Process
        }.getOrNull()
        if (reflectedProcess != null) {
            return ShizukuRemoteStream.fromProcess(reflectedProcess)
        }

        // 2. Fallback path: direct compiled AIDL call on IShizukuService from Shizuku.getBinder()
        val binder: IBinder = runCatching { Shizuku.getBinder() }.getOrNull() ?: return null
        if (!binder.pingBinder()) return null
        return runCatching {
            val service = IShizukuService.Stub.asInterface(binder) ?: return null
            val remote = service.newProcess(cmd, null, null) ?: return null
            ShizukuRemoteStream.fromRemote(remote)
        }.getOrNull()
    }

    /**
     * Exempts ButtonX from Android Doze, background execution caps, and Wakelock throttling
     * via Root or Shizuku so stealth background operation never freezes after 5-10 minutes.
     */
    suspend fun applyBackgroundExemptions(backend: ActiveBackend): Boolean = withContext(Dispatchers.IO) {
        val pkg = context.packageName
        if (!SAFE_PACKAGE.matches(pkg) || backend == ActiveBackend.NONE) return@withContext false

        val commands = listOf(
            listOf("dumpsys", "deviceidle", "whitelist", "+$pkg"),
            listOf("cmd", "deviceidle", "whitelist", "+$pkg"),
            listOf("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "allow"),
            listOf("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "allow"),
            listOf("cmd", "appops", "set", pkg, "WAKE_LOCK", "allow"),
        )
        var anyOk = false
        for (args in commands) {
            val res = when (backend) {
                ActiveBackend.ROOT -> runRootCommand(args.joinToString(" "), timeoutMs = 3000L)
                ActiveBackend.SHIZUKU -> runShizukuCommand(args.toTypedArray())
                ActiveBackend.NONE -> continue
            }
            if (res.isSuccess) anyOk = true
        }
        anyOk
    }

    /**
     * Safely adds or removes ButtonX's zero-event [KeepAliveAccessibilityService] in
     * `enabled_accessibility_services` via Root or Shizuku without disturbing any other
     * enabled accessibility services (e.g. TalkBack or password managers).
     */
    suspend fun setKeepAliveAccessibility(enabled: Boolean, backend: ActiveBackend): Boolean =
        withContext(Dispatchers.IO) {
            if (backend == ActiveBackend.NONE) return@withContext false
            val target = KeepAliveAccessibilityService.componentName(context)
            val shortTarget = android.content.ComponentName(
                context,
                KeepAliveAccessibilityService::class.java,
            ).flattenToShortString()

            val currentRes = when (backend) {
                ActiveBackend.ROOT -> runRootCommand("settings get secure enabled_accessibility_services", 3000L)
                ActiveBackend.SHIZUKU -> runShizukuCommand(arrayOf("settings", "get", "secure", "enabled_accessibility_services"))
                ActiveBackend.NONE -> return@withContext false
            }
            if (!currentRes.isSuccess) return@withContext false

            val rawExisting = currentRes.stdout.trim()
            val existingList = if (rawExisting.isEmpty() || rawExisting.equals("null", ignoreCase = true)) {
                emptyList()
            } else {
                rawExisting.split(':')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && SAFE_COMPONENT.matches(it) }
            }

            val withoutOurs = existingList.filterNot {
                it.equals(target, ignoreCase = true) || it.equals(shortTarget, ignoreCase = true)
            }

            val updatedList = if (enabled) withoutOurs + target else withoutOurs
            val updatedValue = updatedList.joinToString(":")

            val putRes = when (backend) {
                ActiveBackend.ROOT -> {
                    val cmd = if (updatedValue.isEmpty()) {
                        "settings delete secure enabled_accessibility_services"
                    } else {
                        "settings put secure enabled_accessibility_services '$updatedValue' && settings put secure accessibility_enabled 1"
                    }
                    runRootCommand(cmd, 3000L)
                }
                ActiveBackend.SHIZUKU -> {
                    if (updatedValue.isEmpty()) {
                        runShizukuCommand(arrayOf("settings", "delete", "secure", "enabled_accessibility_services"))
                    } else {
                        val r1 = runShizukuCommand(
                            arrayOf("settings", "put", "secure", "enabled_accessibility_services", updatedValue),
                        )
                        val r2 = runShizukuCommand(arrayOf("settings", "put", "secure", "accessibility_enabled", "1"))
                        if (r1.isSuccess) r1 else r2
                    }
                }
                ActiveBackend.NONE -> return@withContext false
            }
            putRes.isSuccess
        }

    class ShizukuRemoteStream private constructor(
        private val process: Process?,
        private val remoteProcess: IRemoteProcess?,
    ) {
        fun openReader(): BufferedReader? {
            val proc = process
            if (proc != null) {
                return BufferedReader(InputStreamReader(proc.inputStream))
            }
            val pfd = runCatching { remoteProcess?.inputStream }.getOrNull() ?: return null
            return BufferedReader(InputStreamReader(ParcelFileDescriptor.AutoCloseInputStream(pfd)))
        }

        fun readAllOutput(): String {
            return openReader()?.use { it.readText() }?.trim().orEmpty()
        }

        fun readAllError(): String {
            val proc = process
            if (proc != null) {
                return runCatching {
                    proc.errorStream.bufferedReader().use { it.readText() }.trim()
                }.getOrDefault("")
            }
            val pfd = runCatching { remoteProcess?.errorStream }.getOrNull() ?: return ""
            return runCatching {
                BufferedReader(InputStreamReader(ParcelFileDescriptor.AutoCloseInputStream(pfd))).use {
                    it.readText()
                }.trim()
            }.getOrDefault("")
        }

        fun waitForExit(): Int {
            return runCatching {
                process?.waitFor() ?: remoteProcess?.waitFor() ?: -1
            }.getOrDefault(-1)
        }

        fun destroy() {
            runCatching {
                process?.destroy() ?: remoteProcess?.destroy()
            }
        }

        companion object {
            fun fromProcess(process: Process) = ShizukuRemoteStream(process = process, remoteProcess = null)
            fun fromRemote(remote: IRemoteProcess) = ShizukuRemoteStream(process = null, remoteProcess = remote)
        }
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private val SHIZUKU_PACKAGES = listOf(
            "moe.shizuku.privileged.api",
            "moe.shizuku.manager",
        )
        const val SHIZUKU_PERMISSION = "moe.shizuku.manager.permission.API_V23"
        private const val SHIZUKU_REQUEST_CODE = 4201

        private val SAFE_PACKAGE = Regex("^[a-zA-Z0-9._]+$")
        private val SAFE_COMPONENT = Regex("^[a-zA-Z0-9._/$]+$")

        private val shizukuNewProcessMethod: Method? by lazy {
            runCatching {
                Shizuku::class.java.getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java,
                ).apply { isAccessible = true }
            }.getOrNull()
        }
    }
}
