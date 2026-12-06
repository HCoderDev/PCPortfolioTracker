#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

if [ -x "venv/bin/python3" ]; then
    PYTHON_BIN="venv/bin/python3"
else
    PYTHON_BIN="python3"
fi

if [ "${1:-}" = "--web" ]; then
    echo "Starting iPortfolioTracker Flask web server at http://127.0.0.1:5000 ..."
    exec "$PYTHON_BIN" run.py
elif [ "${1:-}" = "--dev" ] || [ ! -d "dist/iPortfolioTracker.app" ]; then
    exec "$PYTHON_BIN" desktop_app.py
else
    open "dist/iPortfolioTracker.app"
fi
