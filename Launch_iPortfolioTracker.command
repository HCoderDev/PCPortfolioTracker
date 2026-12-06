#!/usr/bin/env bash
cd "$(dirname "$0")"

if [ -d "dist/iPortfolioTracker.app" ]; then
    open "dist/iPortfolioTracker.app"
elif [ -x "venv/bin/python3" ]; then
    nohup venv/bin/python3 desktop_app.py >/dev/null 2>&1 &
else
    nohup python3 desktop_app.py >/dev/null 2>&1 &
fi
