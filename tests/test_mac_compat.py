import os
import sys
import pytest
from app import create_app
import config
import desktop_app


def test_find_db_in_dir_ignores_wal_shm_and_picks_db(tmp_path):
    (tmp_path / "PortfolioTrackerBackup-2026-11-22.db-wal").write_bytes(b"wal")
    (tmp_path / "PortfolioTrackerBackup-2026-11-22.db-shm").write_bytes(b"shm")
    db_file = tmp_path / "PortfolioTrackerBackup-2026-11-22.db"
    db_file.write_bytes(b"SQLite format 3\x00")

    found = config._find_db_in_dir(str(tmp_path))
    assert found == str(db_file)


def test_find_db_in_dir_prefers_default_filename(tmp_path):
    other = tmp_path / "PortfolioTrackerBackup-2026-11-22.db"
    other.write_bytes(b"SQLite format 3\x00")
    default = tmp_path / config.DEFAULT_DB_FILENAME
    default.write_bytes(b"SQLite format 3\x00")

    found = config._find_db_in_dir(str(tmp_path))
    assert found == str(default)


def test_get_user_data_dir_mac(monkeypatch):
    monkeypatch.setattr(sys, "platform", "darwin")
    user_dir = config._get_user_data_dir()
    expected_suffix = os.path.join("Library", "Application Support", "iPortfolioTracker", "Data")
    assert user_dir.endswith(expected_suffix)


def test_export_page_has_valid_script_block():
    app = create_app()
    app.config.update({"TESTING": True})
    client = app.test_client()
    res = client.get("/export")
    assert res.status_code == 200
    html = res.data.decode("utf-8")
    assert "<script>\n    function openImportConfirmModal()" in html
    assert "function triggerDbExport()" in html
    assert "function triggerCsvExport(typeStr)" in html


def test_desktop_api_toggle_maximize_no_maximized_attr(monkeypatch):
    class DummyWindow:
        def __init__(self):
            self.minimized_called = False
            self.maximized_called = False
            self.destroyed_called = False

        def minimize(self):
            self.minimized_called = True

        def maximize(self):
            self.maximized_called = True

        def restore(self):
            pass

        def destroy(self):
            self.destroyed_called = True

    monkeypatch.setattr(sys, "platform", "linux")
    api = desktop_app.DesktopAPI()
    win = DummyWindow()
    api.set_window(win)
    assert api.toggle_maximize() is True
    assert api.minimize() is True
    assert win.minimized_called is True
    assert api.close() is True
    assert win.destroyed_called is True


def test_desktop_api_close_darwin_deferred_and_titlebar_no_drag(monkeypatch):
    import threading

    class DummyWindow:
        def __init__(self):
            self.destroy_calls = 0
            self.destroyed_event = threading.Event()

        def destroy(self):
            self.destroy_calls += 1
            self.destroyed_event.set()

    monkeypatch.setattr(sys, "platform", "darwin")
    api = desktop_app.DesktopAPI(exit_on_close=False)
    win = DummyWindow()
    api.set_window(win)

    assert api.close() is True
    assert api.close() is True  # second click while closing should be a no-op
    assert win.destroyed_event.wait(timeout=1.0) is True
    assert win.destroy_calls == 1

    app = create_app()
    app.config.update({"TESTING": True})
    res = app.test_client().get("/")
    assert res.status_code == 200
    html = res.data.decode("utf-8")
    assert 'onmousedown="event.stopPropagation()"' in html
    assert 'onclick="closeAppWindow()"' in html
