#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

echo "==================================================="
echo "  iPortfolio Tracker - macOS Application Builder"
echo "==================================================="
echo ""

echo "[1/5] Terminating any active iPortfolioTracker processes..."
pkill -f "iPortfolioTracker.app/Contents/MacOS/iPortfolioTracker" >/dev/null 2>&1 || true
pkill -f "desktop_app.py" >/dev/null 2>&1 || true

echo "[2/5] Checking Python Virtual Environment..."
if [ ! -x "venv/bin/python3" ]; then
    echo "Creating virtual environment in ./venv ..."
    python3 -m venv venv
fi

PYTHON_BIN="venv/bin/python3"
if ! "$PYTHON_BIN" -c "import flask, openpyxl, webview, PyInstaller, PIL" >/dev/null 2>&1; then
    echo "Installing Python dependencies into venv..."
    "$PYTHON_BIN" -m pip install -q -r requirements.txt pyinstaller pillow
fi

echo "[3/5] Regenerating App Icons (PNG, ICO, ICNS)..."
"$PYTHON_BIN" create_icon.py
cp -f app_icon.ico app/static/app_icon.ico
cp -f app_icon.png app/static/app_icon.png

echo "[4/5] Running PyInstaller Build (iPortfolioTracker.app)..."
"$PYTHON_BIN" -m PyInstaller -y --noconfirm iPortfolioTracker_mac.spec

if [ ! -d "dist/iPortfolioTracker.app" ]; then
    echo "BUILD FAILED! dist/iPortfolioTracker.app was not created."
    exit 1
fi

echo "[5/5] Ad-hoc codesigning .app bundle and creating DMG installer..."
codesign --force --deep --sign - "dist/iPortfolioTracker.app"

DMG_PATH="dist/iPortfolioTracker-macOS.dmg"
rm -f "$DMG_PATH"
if hdiutil create -volname "iPortfolioTracker" -srcfolder "dist/iPortfolioTracker.app" -ov -format UDZO "$DMG_PATH" >/dev/null 2>&1; then
    echo "DMG created at: $DMG_PATH"
else
    echo "Warning: Could not create DMG (non-fatal). .app bundle is ready."
fi

echo ""
echo "==================================================="
echo "  BUILD SUCCESSFUL!"
echo "  macOS App Bundle: dist/iPortfolioTracker.app"
if [ -f "$DMG_PATH" ]; then
echo "  macOS Disk Image: $DMG_PATH"
fi
echo "==================================================="
