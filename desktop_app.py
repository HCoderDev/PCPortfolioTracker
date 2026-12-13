import sys
import os
import threading
import time
import socket
import ctypes
import webview
from app import create_app

# Single Instance Lock Port
SINGLE_INSTANCE_PORT = 49152


def _get_resource_path(*parts):
    """Resolve resource paths across dev and PyInstaller frozen bundles."""
    if getattr(sys, "frozen", False):
        base_dir = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(sys.executable)))
    else:
        base_dir = os.path.dirname(os.path.abspath(__file__))
    return os.path.join(base_dir, *parts)


def _get_mac_icon_path():
    """Find PNG icon for macOS Dock/App icon when running unbundled or bundled."""
    for candidate in (
        _get_resource_path("app", "static", "app_icon.png"),
        _get_resource_path("app_icon.png"),
        os.path.join(os.path.dirname(os.path.abspath(__file__)), "app_icon.png"),
    ):
        if os.path.isfile(candidate):
            return candidate
    return None


def _save_dialog_type():
    if hasattr(webview, "FileDialog"):
        return webview.FileDialog.SAVE
    return webview.SAVE_DIALOG


def _mac_set_maximized(window, api, maximize=True):
    """Maximize or restore an NSWindow cleanly within macOS visibleFrame (respecting menu bar & Dock)."""
    if sys.platform != "darwin" or not window:
        return
    try:
        import AppKit
        from PyObjCTools import AppHelper

        def _apply():
            ns_window = getattr(window, "native", None)
            if ns_window is None:
                return
            screen = ns_window.screen() or AppKit.NSScreen.mainScreen()
            if screen is None:
                return
            visible = screen.visibleFrame()

            if maximize:
                if api and not api._is_max:
                    api._saved_frame = ns_window.frame()
                ns_window.setFrame_display_animate_(visible, True, False)
                if api:
                    api._is_max = True
            else:
                target = getattr(api, "_saved_frame", None) if api else None
                if target is None or (
                    abs(target.size.width - visible.size.width) < 4
                    and abs(target.size.height - visible.size.height) < 4
                ):
                    w = min(1360.0, visible.size.width * 0.9)
                    h = min(880.0, visible.size.height * 0.9)
                    x = visible.origin.x + (visible.size.width - w) / 2.0
                    y = visible.origin.y + (visible.size.height - h) / 2.0
                    target = AppKit.NSMakeRect(x, y, w, h)
                ns_window.setFrame_display_animate_(target, True, False)
                if api:
                    api._is_max = False

        AppHelper.callAfter(_apply)
    except Exception:
        if maximize:
            window.maximize()


def _wake_mac_event_loop():
    """Post a no-op AppKit event so NSApp.run() exits immediately after stop_()."""
    if sys.platform != "darwin":
        return
    try:
        import AppKit

        event = AppKit.NSEvent.otherEventWithType_location_modifierFlags_timestamp_windowNumber_context_subtype_data1_data2_(
            AppKit.NSApplicationDefined,
            AppKit.NSMakePoint(0, 0),
            0,
            0.0,
            0,
            None,
            0,
            0,
            0,
        )
        AppKit.NSApp.postEvent_atStart_(event, True)
    except Exception:
        pass


def get_active_app_hwnd():
    """Finds the active top-level window HWND for the current process ID (PID)."""
    if sys.platform != "win32":
        return 0

    user32 = ctypes.windll.user32
    my_pid = os.getpid()
    found_hwnd = [0]

    def enum_cb(hwnd, lparam):
        if user32.IsWindowVisible(hwnd):
            pid = ctypes.c_ulong()
            user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
            if pid.value == my_pid:
                class_buff = ctypes.create_unicode_buffer(256)
                user32.GetClassNameW(hwnd, class_buff, 256)
                cls_name = class_buff.value
                if "WindowsForms" in cls_name or "Chrome" in cls_name or "HwndWrapper" in cls_name:
                    found_hwnd[0] = hwnd
                    return False
        return True

    EnumProc = ctypes.WINFUNCTYPE(ctypes.c_bool, ctypes.c_size_t, ctypes.c_size_t)
    user32.EnumWindows(EnumProc(enum_cb), 0)

    if not found_hwnd[0]:
        hwnd = user32.FindWindowW(None, "iPortfolio Tracker — Wealth Cockpit")
        if hwnd:
            found_hwnd[0] = hwnd

    return found_hwnd[0]


class DesktopAPI:
    def __init__(self, on_close=None, exit_on_close=False):
        self._window = None
        self._is_max = True
        self._saved_frame = None
        self._closing = False
        self._on_close = on_close
        self._exit_on_close = exit_on_close

    def set_window(self, window):
        self._window = window

    def minimize(self):
        if sys.platform == "win32":
            hwnd = get_active_app_hwnd()
            if hwnd:
                ctypes.windll.user32.ShowWindow(hwnd, 6)  # SW_MINIMIZE
                return True
        if self._window:
            self._window.minimize()
        return True

    def toggle_maximize(self):
        if sys.platform == "win32":
            try:
                user32 = ctypes.windll.user32
                hwnd = get_active_app_hwnd()
                if hwnd:
                    is_zoomed = bool(user32.IsZoomed(hwnd))
                    if is_zoomed:
                        user32.ShowWindow(hwnd, 9)  # SW_RESTORE
                        self._is_max = False
                    else:
                        user32.ShowWindow(hwnd, 3)  # SW_MAXIMIZE
                        self._is_max = True
                    return True
            except Exception:
                pass

        if sys.platform == "darwin" and self._window:
            _mac_set_maximized(self._window, self, maximize=not self._is_max)
            return True

        if self._window:
            if getattr(self._window, "maximized", self._is_max):
                self._window.restore()
                self._is_max = False
            else:
                self._window.maximize()
                self._is_max = True
        return True

    def close(self):
        if sys.platform != "darwin":
            if self._window:
                self._window.destroy()
            return True

        if self._closing:
            return True
        self._closing = True

        def _force_exit():
            if self._on_close:
                try:
                    self._on_close()
                except Exception:
                    pass
            try:
                sys.stdout.flush()
                sys.stderr.flush()
            except Exception:
                pass
            os._exit(0)

        def _deferred_close():
            try:
                if self._window:
                    self._window.destroy()
            except Exception:
                pass
            try:
                from PyObjCTools import AppHelper
                AppHelper.callAfter(_wake_mac_event_loop)
            except Exception:
                pass

            if self._exit_on_close:
                # Safety fallback in case pywebview's non-daemon js_bridge_call thread
                # or Cocoa run loop stays blocked after window destruction.
                watchdog = threading.Timer(0.8, _force_exit)
                watchdog.daemon = True
                watchdog.start()

        # Defer destroy briefly so pywebview finishes returning from close()
        # before the window/webview shuts down on macOS Cocoa.
        timer = threading.Timer(0.05, _deferred_close)
        timer.daemon = True
        timer.start()
        return True

    def export_db(self):
        if not self._window:
            return {'success': False, 'error': 'No active window'}
        
        try:
            from config import Config
            import shutil
            db_path = Config.DATABASE_PATH
            if not db_path or not os.path.exists(db_path):
                return {'success': False, 'error': 'Database file does not exist.'}

            default_filename = os.path.basename(db_path) or "PortfolioTrackerBackup.db"
            file_types = ('SQLite Database (*.db)', 'All files (*.*)')

            result = self._window.create_file_dialog(
                _save_dialog_type(),
                save_filename=default_filename,
                file_types=file_types
            )

            if result:
                save_path = result if isinstance(result, str) else (result[0] if len(result) > 0 else '')
                if save_path:
                    shutil.copy2(db_path, save_path)
                    return {'success': True, 'message': f'Database exported successfully to:\n{save_path}'}

            return {'success': False, 'cancelled': True}
        except Exception as e:
            return {'success': False, 'error': str(e)}

    def export_csv(self, type_str):
        if not self._window:
            return {'success': False, 'error': 'No active window'}

        try:
            import csv
            from app.repositories.transaction_repository import TransactionRepository
            from app.repositories.asset_repository import AssetRepository

            if type_str == 'transactions':
                txs = TransactionRepository.get_all()
                default_filename = "Portfolio_Transactions.csv"
                headers = ['ID', 'Asset', 'Type', 'Raw Type', 'Units', 'Price Per Unit', 'Date', 'Broker', 'Notes']
                rows = [
                    [t['id'], t['asset_name'], t['type'], t['raw_type'], t['units'], t['price_per_unit'], t['date'].strftime('%d-%m-%Y') if t['date'] else '', t['broker_name'], t['notes']]
                    for t in txs
                ]
            else:
                assets = AssetRepository.get_all()
                default_filename = "Portfolio_Assets.csv"
                headers = ['ID', 'Name', 'Category', 'Ticker', 'Holding Type', 'Current Price', 'Tax Country', 'Tax Type']
                rows = [
                    [a['id'], a['name'], a['category_name'], a['ticker'], a['holding_type'], a['current_price'], a['tax_country'], a['tax_asset_type']]
                    for a in assets
                ]

            file_types = ('CSV Files (*.csv)', 'All files (*.*)')
            result = self._window.create_file_dialog(
                _save_dialog_type(),
                save_filename=default_filename,
                file_types=file_types
            )

            if result:
                save_path = result if isinstance(result, str) else (result[0] if len(result) > 0 else '')
                if save_path:
                    with open(save_path, 'w', newline='', encoding='utf-8') as f:
                        writer = csv.writer(f)
                        writer.writerow(headers)
                        writer.writerows(rows)
                    return {'success': True, 'message': f'Exported CSV successfully to:\n{save_path}'}

            return {'success': False, 'cancelled': True}
        except Exception as e:
            return {'success': False, 'error': str(e)}


def acquire_single_instance_lock():
    """Enforces single-instance lock across the system using a dedicated loopback socket."""
    try:
        lock_socket = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        if sys.platform != "win32":
            lock_socket.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        lock_socket.bind(('127.0.0.1', SINGLE_INSTANCE_PORT))
        lock_socket.listen(1)
        return lock_socket
    except (socket.error, OverflowError):
        return None


def on_app_startup(window, api):
    """Callback executed by PyWebView as soon as GUI runtime starts to enforce maximization and icon."""
    if sys.platform == "darwin":
        _mac_set_maximized(window, api, maximize=True)
        try:
            import AppKit
            from PyObjCTools import AppHelper
            AppHelper.callAfter(lambda: AppKit.NSApp.activateIgnoringOtherApps_(True))
        except Exception:
            pass
        return

    # 1. Native PyWebView maximize
    try:
        window.maximize()
    except Exception:
        pass

    # 2. Win32 HWND maximization & Icon setting via PID lookup
    if sys.platform == "win32":
        try:
            user32 = ctypes.windll.user32
            hwnd = 0
            # Rapid poll every 20ms (up to 100 loops / 2 seconds) for PID window creation
            for _ in range(100):
                hwnd = get_active_app_hwnd()
                if hwnd and user32.IsWindowVisible(hwnd):
                    break
                time.sleep(0.02)

            if hwnd:
                # Snap to top-left (0,0) position immediately (SWP_NOSIZE | SWP_NOZORDER)
                SWP_NOSIZE = 0x0001
                SWP_NOZORDER = 0x0004
                user32.SetWindowPos(hwnd, 0, 0, 0, 0, 0, SWP_NOSIZE | SWP_NOZORDER)

                # Set Window Icon
                icon_path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "app_icon.ico")
                if getattr(sys, 'frozen', False):
                    base_dir = getattr(sys, '_MEIPASS', os.path.dirname(os.path.abspath(sys.executable)))
                    candidate = os.path.join(base_dir, "app", "static", "app_icon.ico")
                    if os.path.exists(candidate):
                        icon_path = candidate
                    else:
                        icon_path = os.path.join(os.path.dirname(os.path.abspath(sys.executable)), "app_icon.ico")

                if os.path.exists(icon_path):
                    IMAGE_ICON = 1
                    LR_LOADFROMFILE = 0x00000010
                    hicon_big = user32.LoadImageW(0, icon_path, IMAGE_ICON, 48, 48, LR_LOADFROMFILE)
                    hicon_small = user32.LoadImageW(0, icon_path, IMAGE_ICON, 16, 16, LR_LOADFROMFILE)
                    WM_SETICON = 0x0080
                    ICON_SMALL = 0
                    ICON_BIG = 1
                    if hicon_big:
                        user32.SendMessageW(hwnd, WM_SETICON, ICON_BIG, hicon_big)
                    if hicon_small:
                        user32.SendMessageW(hwnd, WM_SETICON, ICON_SMALL, hicon_small)

                # Force Win32 SW_MAXIMIZE (3)
                user32.ShowWindow(hwnd, 3)
                user32.UpdateWindow(hwnd)
                if api:
                    api._is_max = True
        except Exception:
            pass


def find_free_port():
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    sock.bind(('127.0.0.1', 0))
    port = sock.getsockname()[1]
    sock.close()
    return port


def run_flask(port):
    app = create_app()
    # Turn off debug reloader for clean native desktop runtime
    app.run(host="127.0.0.1", port=port, debug=False, use_reloader=False)


if __name__ == "__main__":
    # 1. Acquire Single Instance Lock
    lock_socket = acquire_single_instance_lock()
    if not lock_socket:
        # Another instance is already running
        print("iPortfolio Tracker is already running.")
        sys.exit(0)

    port = find_free_port()
    
    # 2. Start local server in background thread
    server_thread = threading.Thread(target=run_flask, args=(port,), daemon=True)
    server_thread.start()

    time.sleep(0.5)
    url = f"http://127.0.0.1:{port}/"
    
    def _cleanup_lock_socket():
        try:
            lock_socket.close()
        except Exception:
            pass

    desktop_api = DesktopAPI(on_close=_cleanup_lock_socket, exit_on_close=True)
    is_mac = sys.platform == "darwin"

    # Open frameless native desktop window
    window = webview.create_window(
        title="iPortfolio Tracker — Wealth Cockpit",
        url=url,
        x=None if is_mac else 0,
        y=None if is_mac else 0,
        width=1360,
        height=880,
        min_size=(1040, 680),
        resizable=True,
        maximized=not is_mac,  # On macOS, on_app_startup snaps to NSScreen.visibleFrame()
        frameless=True,        # REMOVE OS NATIVE TITLE BAR
        easy_drag=False,
        text_select=True,
        confirm_close=False,
        js_api=desktop_api
    )
    desktop_api.set_window(window)
    if is_mac:
        window.events.closed += _wake_mac_event_loop
    
    start_kwargs = {"private_mode": False}
    if is_mac:
        mac_icon = _get_mac_icon_path()
        if mac_icon:
            start_kwargs["icon"] = mac_icon

    # Pass on_app_startup callback to webview.start to enforce window maximization right after GUI window is created
    webview.start(on_app_startup, (window, desktop_api), **start_kwargs)
    _cleanup_lock_socket()
    try:
        sys.stdout.flush()
        sys.stderr.flush()
    except Exception:
        pass
    os._exit(0)

