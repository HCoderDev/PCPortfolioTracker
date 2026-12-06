import glob
import os
import shutil
import sys

BASE_DIR = os.path.abspath(os.path.dirname(__file__))
DEFAULT_DB_FILENAME = "PortfolioTrackerBackup-2026-07-26.db"


def _find_db_in_dir(data_dir):
    """Find the preferred SQLite database file inside a Data directory."""
    if not data_dir or not os.path.isdir(data_dir):
        return None

    preferred = os.path.join(data_dir, DEFAULT_DB_FILENAME)
    if os.path.exists(preferred):
        return preferred

    candidates = []
    for ext in ("*.db", "*.sqlite", "*.sqlite3"):
        for path in glob.glob(os.path.join(data_dir, ext)):
            if os.path.isfile(path) and not path.endswith(("-wal", "-shm")):
                candidates.append(path)

    if candidates:
        candidates.sort(key=lambda p: (os.path.basename(p), os.path.getmtime(p)), reverse=True)
        return candidates[0]

    return None


def _get_user_data_dir():
    """Return the platform-appropriate writable user data directory."""
    if sys.platform == "darwin":
        base = os.path.expanduser("~/Library/Application Support")
    elif sys.platform == "win32":
        base = os.environ.get("APPDATA") or os.path.expanduser("~")
    else:
        base = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
    return os.path.join(base, "iPortfolioTracker", "Data")


def get_database_path():
    if os.environ.get("DATABASE_PATH"):
        return os.environ.get("DATABASE_PATH")

    dev_data_dir = os.path.join(BASE_DIR, "Data")

    if getattr(sys, "frozen", False):
        exe_dir = os.path.dirname(os.path.abspath(sys.executable))
        is_mac_app_bundle = sys.platform == "darwin" and ".app/Contents/MacOS" in exe_dir

        if not is_mac_app_bundle:
            portable_db = _find_db_in_dir(os.path.join(exe_dir, "Data"))
            if portable_db:
                return portable_db

        user_data_dir = _get_user_data_dir()
        os.makedirs(user_data_dir, exist_ok=True)

        existing_user_db = _find_db_in_dir(user_data_dir)
        if existing_user_db:
            return existing_user_db

        # Seed user data directory from bundled Data directory on first run
        meipass = getattr(sys, "_MEIPASS", BASE_DIR)
        candidate_dirs = [
            os.path.join(meipass, "Data"),
            os.path.join(BASE_DIR, "Data"),
        ]
        if is_mac_app_bundle:
            resources_dir = os.path.abspath(os.path.join(exe_dir, "..", "Resources"))
            candidate_dirs.append(os.path.join(resources_dir, "Data"))

        for bundle_dir in candidate_dirs:
            bundle_db = _find_db_in_dir(bundle_dir)
            if bundle_db:
                target_path = os.path.join(user_data_dir, os.path.basename(bundle_db))
                try:
                    shutil.copy2(bundle_db, target_path)
                    return target_path
                except Exception:
                    pass

        return os.path.join(user_data_dir, DEFAULT_DB_FILENAME)

    found_dev_db = _find_db_in_dir(dev_data_dir)
    if found_dev_db:
        return found_dev_db

    return os.path.join(dev_data_dir, DEFAULT_DB_FILENAME)


class Config:
    SECRET_KEY = os.environ.get("SECRET_KEY", "iportfolio-tracker-secret-key-2026")
    DATABASE_PATH = get_database_path()
    DEBUG = os.environ.get("FLASK_DEBUG", "False").lower() in ("true", "1", "t")
