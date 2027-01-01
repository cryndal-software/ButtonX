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
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import com.example.data.model.ActiveBackend
import com.example.service.KeepAliveAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

enum class PermissionState(val label: String) {
    GRANTED("Granted"),
    DENIED("Denied"),
    NOT_RUNNING("Not Running"),
    NOT_INSTALLED("Not Installed"),
    UNAVAILABLE("Unavailable"),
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
 * Provides real privileged command execution and event streaming via Root (`su`) or Shizuku Binder IPC.
 * Never fakes permission grants: honestly reports device capabilities when neither backend is present.
 */
class PrivilegeManager(private val context: Context) {

    @Volatile
    private var shizukuBinder: IBinder? = null

    @Volatile
    private var resolvedSuBinary: String? = null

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
        val installed = isShizukuInstalled()
        if (!installed) {
            return@withContext PermissionState.NOT_INSTALLED to "Install Shizuku to run without root"
        }

        val binder = tryAcquireShizukuBinder()
        if (binder == null || !binder.pingBinder()) {
            return@withContext PermissionState.NOT_RUNNING to "Shizuku installed · Start service via ADB or wireless debug"
        }

        val granted = checkShizukuPermission(binder)
        if (granted) {
            val uid = queryShizukuUid(binder)
            val modeLabel = if (uid == 0) "Root" else "ADB shell"
            PermissionState.GRANTED to "Shizuku active · $modeLabel (uid=$uid)"
        } else {
            PermissionState.DENIED to "Shizuku running · Tap Request Permission"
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

    fun isShizukuInstalled(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    SHIZUKU_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun launchShizukuManager(): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun requestShizukuPermission(): Boolean {
        val binder = tryAcquireShizukuBinder() ?: return launchShizukuManager()
        if (!binder.pingBinder()) return launchShizukuManager()

        return try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(SHIZUKU_DESCRIPTOR)
                data.writeInt(SHIZUKU_REQUEST_CODE)
                binder.transact(TRANSACTION_REQUEST_PERMISSION, data, reply, 0)
                reply.readException()
                true
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (_: Exception) {
            launchShizukuManager()
        }
    }

    private fun tryAcquireShizukuBinder(): IBinder? {
        shizukuBinder?.let { if (it.pingBinder()) return it }

        return try {
            val providerUri = Uri.parse("content://$SHIZUKU_PACKAGE.shizuku")
            val extras = Bundle().apply {
                putString("package", context.packageName)
            }
            val result = context.contentResolver.call(providerUri, "sendBinder", null, extras)
            val binder = result?.getBinder(SHIZUKU_BINDER_EXTRA)
            if (binder != null && binder.pingBinder()) {
                shizukuBinder = binder
                binder
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun checkShizukuPermission(binder: IBinder): Boolean {
        val manifestCheck = context.checkSelfPermission(SHIZUKU_PERMISSION) == PackageManager.PERMISSION_GRANTED
        if (manifestCheck) return true
        return try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(SHIZUKU_DESCRIPTOR)
                data.writeInt(0)
                binder.transact(TRANSACTION_CHECK_SELF_PERMISSION, data, reply, 0)
                reply.readException()
                reply.readInt() == PackageManager.PERMISSION_GRANTED
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun queryShizukuUid(binder: IBinder): Int {
        return try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(SHIZUKU_DESCRIPTOR)
                binder.transact(TRANSACTION_GET_UID, data, reply, 0)
                reply.readException()
                reply.readInt()
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (_: Exception) {
            2000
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

    /**
     * Attempts to launch `getevent -lt` via Shizuku's remote process IPC.
     * Note: Shizuku's Binder AIDL contract may vary by installed Shizuku version; returns null cleanly if unsupported.
     */
    fun startShizukuEventStream(devicePaths: Set<String>): ShizukuRemoteStream? {
        val binder = tryAcquireShizukuBinder() ?: return null
        if (!binder.pingBinder()) return null

        val validatedPaths = devicePaths.filter { EvdevParser.isSafeDevicePath(it) }
        val cmd = if (validatedPaths.size == 1) {
            arrayOf("getevent", "-lt", validatedPaths.first())
        } else {
            arrayOf("getevent", "-lt")
        }

        return try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            val processBinder: IBinder?
            try {
                data.writeInterfaceToken(SHIZUKU_DESCRIPTOR)
                data.writeStringArray(cmd)
                data.writeStringArray(null)
                data.writeString(null)
                binder.transact(TRANSACTION_NEW_PROCESS, data, reply, 0)
                reply.readException()
                processBinder = reply.readStrongBinder()
            } finally {
                data.recycle()
                reply.recycle()
            }
            processBinder?.let { ShizukuRemoteStream(it) }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun runShizukuCommand(cmd: Array<String>): ShellResult = withContext(Dispatchers.IO) {
        val binder = tryAcquireShizukuBinder()
            ?: return@withContext ShellResult(-1, "", "Shizuku binder unavailable")
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            val processBinder: IBinder?
            try {
                data.writeInterfaceToken(SHIZUKU_DESCRIPTOR)
                data.writeStringArray(cmd)
                data.writeStringArray(null)
                data.writeString(null)
                binder.transact(TRANSACTION_NEW_PROCESS, data, reply, 0)
                reply.readException()
                processBinder = reply.readStrongBinder()
            } finally {
                data.recycle()
                reply.recycle()
            }
            if (processBinder == null) {
                return@withContext ShellResult(-1, "", "Shizuku returned null process")
            }
            val stream = ShizukuRemoteStream(processBinder)
            val stdout = stream.readAllOutput()
            val exitCode = stream.waitForExit()
            stream.destroy()
            ShellResult(exitCode, stdout, "")
        } catch (e: Exception) {
            ShellResult(-1, "", e.message ?: "Shizuku execution failed")
        }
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

    class ShizukuRemoteStream(private val remoteProcess: IBinder) {
        fun openReader(): BufferedReader? {
            val pfd = getInputStreamFd() ?: return null
            return BufferedReader(InputStreamReader(android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd)))
        }

        fun readAllOutput(): String {
            return openReader()?.use { it.readText() }?.trim().orEmpty()
        }

        private fun getInputStreamFd(): android.os.ParcelFileDescriptor? {
            return try {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(REMOTE_PROCESS_DESCRIPTOR)
                    remoteProcess.transact(PROCESS_TX_GET_INPUT_STREAM, data, reply, 0)
                    reply.readException()
                    if (reply.readInt() != 0) {
                        android.os.ParcelFileDescriptor.CREATOR.createFromParcel(reply)
                    } else {
                        null
                    }
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            } catch (_: Exception) {
                null
            }
        }

        fun waitForExit(): Int {
            return try {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(REMOTE_PROCESS_DESCRIPTOR)
                    remoteProcess.transact(PROCESS_TX_WAIT_FOR, data, reply, 0)
                    reply.readException()
                    reply.readInt()
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            } catch (_: Exception) {
                -1
            }
        }

        fun destroy() {
            runCatching {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(REMOTE_PROCESS_DESCRIPTOR)
                    remoteProcess.transact(PROCESS_TX_DESTROY, data, reply, 0)
                    reply.readException()
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }
        }
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val SHIZUKU_PERMISSION = "moe.shizuku.manager.permission.API_V23"
        private const val SHIZUKU_BINDER_EXTRA = "moe.shizuku.privileged.api.intent.extra.BINDER"
        private const val SHIZUKU_DESCRIPTOR = "moe.shizuku.server.IShizukuService"
        private const val REMOTE_PROCESS_DESCRIPTOR = "moe.shizuku.server.IRemoteProcess"
        private const val SHIZUKU_REQUEST_CODE = 4201

        private const val TRANSACTION_GET_UID = IBinder.FIRST_CALL_TRANSACTION + 3
        private const val TRANSACTION_NEW_PROCESS = IBinder.FIRST_CALL_TRANSACTION + 7
        private const val TRANSACTION_REQUEST_PERMISSION = IBinder.FIRST_CALL_TRANSACTION + 14
        private const val TRANSACTION_CHECK_SELF_PERMISSION = IBinder.FIRST_CALL_TRANSACTION + 16

        private val SAFE_PACKAGE = Regex("^[a-zA-Z0-9._]+$")
        private val SAFE_COMPONENT = Regex("^[a-zA-Z0-9._/$]+$")
        private const val PROCESS_TX_GET_INPUT_STREAM = IBinder.FIRST_CALL_TRANSACTION + 1
        private const val PROCESS_TX_WAIT_FOR = IBinder.FIRST_CALL_TRANSACTION + 3
        private const val PROCESS_TX_DESTROY = IBinder.FIRST_CALL_TRANSACTION + 5
    }
}
