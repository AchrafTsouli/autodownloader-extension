package com.animeorbit.desktop.engine

import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference

/**
 * The engine's browser window sits off-screen; this also removes its taskbar
 * button (a tool window), so only Anime Orbit shows there. Windows only.
 */
object WindowHider {
    private const val WS_EX_TOOLWINDOW = 0x00000080
    private const val WS_EX_APPWINDOW = 0x00040000

    fun hideFromTaskbar(rootPid: Long) {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val pids = buildSet {
            add(rootPid)
            ProcessHandle.of(rootPid).ifPresent { root -> root.descendants().forEach { add(it.pid()) } }
        }
        // The window appears a moment after the browser starts.
        repeat(20) {
            var done = 0
            User32.INSTANCE.EnumWindows({ hwnd: HWND, _: Pointer? ->
                val pid = IntByReference()
                User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid)
                if (pid.value.toLong() in pids && User32.INSTANCE.IsWindowVisible(hwnd)) {
                    val style = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
                    if (style and WS_EX_TOOLWINDOW == 0) {
                        User32.INSTANCE.ShowWindow(hwnd, WinUser.SW_HIDE)
                        User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, (style or WS_EX_TOOLWINDOW) and WS_EX_APPWINDOW.inv())
                        User32.INSTANCE.ShowWindow(hwnd, WinUser.SW_SHOWNOACTIVATE)
                    }
                    done++
                }
                true
            }, null)
            if (done > 0) return
            Thread.sleep(250)
        }
    }
}
