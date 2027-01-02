/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.nio.file.Paths

/**
 * Windows Core Audio (WASAPI) session unifier.
 *
 * Groups Valen's own in-process audio session (`Valen.exe`) AND Valen's child headless Chrome
 * Spotify audio utility session into **one single "Valen" entry with Valen's icon** in Windows
 * Volume Mixer via `IAudioSessionControl::SetGroupingParam`, `SetDisplayName("Valen")`, and
 * `SetIconPath(<Valen.exe>,0)`.
 *
 * Completely inert on non-Windows platforms. Runs reactively when playback opens a sink or
 * attaches Spotify — never polls while idle.
 */
object WindowsAudioSession {

    // Deterministic GUID shared by Valen's own audio output and its child Chrome audio process.
    private val VALEN_AUDIO_GROUP_GUID = Guid.IID("{7E5D9C41-3B2F-4A18-9F60-8C12E4B5A701}")

    // Windows Core Audio COM CLSIDs & IIDs.
    private val CLSID_MMDEVICE_ENUMERATOR = Guid.CLSID("{BCDE0395-E52F-467C-8E3D-C4579291692E}")
    private val IID_IMMDEVICE_ENUMERATOR = Guid.IID("{A95664D2-9614-4F35-A746-DE8DB63617E6}")
    private val IID_IAUDIO_SESSION_MANAGER2 = Guid.IID("{77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F}")
    private val IID_IAUDIO_SESSION_CONTROL2 = Guid.IID("{BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D}")

    private const val CLSCTX_ALL = 0x17
    private const val E_RENDER = 0
    private const val E_MULTIMEDIA = 1

    /**
     * Applies Valen's shared grouping GUID, display name `"Valen"`, and executable icon to every
     * active WASAPI audio session belonging to [pids] (Valen itself + its headless Chrome tree).
     */
    fun unifySessions(pids: Set<Long>) {
        if (!Windows.isWindows || pids.isEmpty()) return
        runCatching {
            val hrInit = Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, Ole32.COINIT_MULTITHREADED)
            val initialized = COMUtils.SUCCEEDED(hrInit)
            try {
                applyToDefaultRenderDevice(pids)
            } finally {
                if (initialized) runCatching { Ole32.INSTANCE.CoUninitialize() }
            }
        }
    }

    /** Collects Valen's own PID plus any live descendant PIDs of [browserRootPid]. */
    fun collectValenPids(browserRootPid: Long?): Set<Long> {
        val out = LinkedHashSet<Long>()
        val self = ProcessHandle.current()
        out += self.pid()
        runCatching { self.descendants().forEach { out += it.pid() } }
        if (browserRootPid != null) {
            out += browserRootPid
            runCatching {
                ProcessHandle.of(browserRootPid).ifPresent { root ->
                    root.descendants().forEach { out += it.pid() }
                }
            }
        }
        return out
    }

    private fun applyToDefaultRenderDevice(pids: Set<Long>) {
        val enumRef = PointerByReference()
        val hrEnum = Ole32.INSTANCE.CoCreateInstance(
            CLSID_MMDEVICE_ENUMERATOR,
            null,
            CLSCTX_ALL,
            IID_IMMDEVICE_ENUMERATOR,
            enumRef,
        )
        if (!COMUtils.SUCCEEDED(hrEnum) || enumRef.value == null) return
        val enumerator = ComObject(enumRef.value)
        try {
            // IMMDeviceEnumerator::GetDefaultAudioEndpoint (vtable slot 4)
            val deviceRef = PointerByReference()
            val hrDev = enumerator.invokeHr(4, E_RENDER, E_MULTIMEDIA, deviceRef)
            if (!COMUtils.SUCCEEDED(hrDev) || deviceRef.value == null) return
            val device = ComObject(deviceRef.value)
            try {
                // IMMDevice::Activate (vtable slot 3)
                val mgrRef = PointerByReference()
                val hrMgr = device.invokeHr(3, Guid.REFIID(IID_IAUDIO_SESSION_MANAGER2), CLSCTX_ALL, Pointer.NULL, mgrRef)
                if (!COMUtils.SUCCEEDED(hrMgr) || mgrRef.value == null) return
                val manager = ComObject(mgrRef.value)
                try {
                    // IAudioSessionManager2::GetSessionEnumerator (vtable slot 5)
                    val listRef = PointerByReference()
                    val hrList = manager.invokeHr(5, listRef)
                    if (!COMUtils.SUCCEEDED(hrList) || listRef.value == null) return
                    val sessions = ComObject(listRef.value)
                    try {
                        // IAudioSessionEnumerator::GetCount (vtable slot 3)
                        val countRef = IntByReference()
                        if (!COMUtils.SUCCEEDED(sessions.invokeHr(3, countRef))) return
                        val iconPath = valenIconPath()
                        val displayName = WString("Valen")
                        val iconW = iconPath?.let { WString(it) }
                        for (i in 0 until countRef.value) {
                            // IAudioSessionEnumerator::GetSession (vtable slot 4)
                            val ctrlRef = PointerByReference()
                            if (!COMUtils.SUCCEEDED(sessions.invokeHr(4, i, ctrlRef)) || ctrlRef.value == null) continue
                            val ctrl = ComObject(ctrlRef.value)
                            try {
                                val ctrl2Ref = PointerByReference()
                                if (!COMUtils.SUCCEEDED(ctrl.QueryInterface(Guid.REFIID(IID_IAUDIO_SESSION_CONTROL2), ctrl2Ref)) ||
                                    ctrl2Ref.value == null
                                ) continue
                                val ctrl2 = ComObject(ctrl2Ref.value)
                                try {
                                    // IAudioSessionControl2::GetProcessId (vtable slot 14)
                                    val pidRef = IntByReference()
                                    if (!COMUtils.SUCCEEDED(ctrl2.invokeHr(14, pidRef))) continue
                                    val pid = pidRef.value.toLong() and 0xFFFFFFFFL
                                    if (pid !in pids) continue

                                    // IAudioSessionControl::SetDisplayName (slot 5)
                                    ctrl.invokeHr(5, displayName, Pointer.NULL)
                                    // IAudioSessionControl::SetIconPath (slot 7)
                                    if (iconW != null) ctrl.invokeHr(7, iconW, Pointer.NULL)
                                    // IAudioSessionControl::SetGroupingParam (slot 9)
                                    ctrl.invokeHr(9, Guid.REFIID(VALEN_AUDIO_GROUP_GUID), Pointer.NULL)
                                } finally {
                                    ctrl2.Release()
                                }
                            } finally {
                                ctrl.Release()
                            }
                        }
                    } finally {
                        sessions.Release()
                    }
                } finally {
                    manager.Release()
                }
            } finally {
                device.Release()
            }
        } finally {
            enumerator.Release()
        }
    }

    private fun valenIconPath(): String? = runCatching {
        val cmd = ProcessHandle.current().info().command().orElse(null) ?: return@runCatching null
        val exe = Paths.get(cmd).toAbsolutePath().normalize()
        if (exe.fileName.toString().lowercase().endsWith(".exe")) "$exe,0" else null
    }.getOrNull()

    private class ComObject(ptr: Pointer) : Unknown(ptr) {
        fun invokeHr(vtableId: Int, vararg args: Any?): WinNT.HRESULT {
            val all = arrayOfNulls<Any>(args.size + 1)
            all[0] = pointer
            System.arraycopy(args, 0, all, 1, args.size)
            return _invokeNativeObject(vtableId, all, WinNT.HRESULT::class.java) as WinNT.HRESULT
        }
    }
}
