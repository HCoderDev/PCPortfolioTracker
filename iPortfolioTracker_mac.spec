# -*- mode: python ; coding: utf-8 -*-
import os

datas = [
    ('app/templates', 'app/templates'),
    ('app/static', 'app/static'),
    ('Data', 'Data'),
    ('app_icon.png', '.'),
]

if os.path.exists('app_icon.icns'):
    datas.append(('app_icon.icns', '.'))

a = Analysis(
    ['desktop_app.py'],
    pathex=[],
    binaries=[],
    datas=datas,
    hiddenimports=[
        'AppKit',
        'Foundation',
        'Quartz',
        'WebKit',
        'UniformTypeIdentifiers',
        'PyObjCTools',
        'PyObjCTools.AppHelper',
        'openpyxl',
    ],
    hookspath=[],
    hooksconfig={},
    runtime_hooks=[],
    excludes=[],
    noarchive=False,
    optimize=0,
)
pyz = PYZ(a.pure)

exe = EXE(
    pyz,
    a.scripts,
    [],
    exclude_binaries=True,
    name='iPortfolioTracker',
    debug=False,
    bootloader_ignore_signals=False,
    strip=False,
    upx=False,
    console=False,
    disable_windowed_traceback=False,
    argv_emulation=False,
    target_arch=None,
    codesign_identity=None,
    entitlements_file=None,
)

coll = COLLECT(
    exe,
    a.binaries,
    a.datas,
    strip=False,
    upx=False,
    name='iPortfolioTracker',
)

app = BUNDLE(
    coll,
    name='iPortfolioTracker.app',
    icon='app_icon.icns' if os.path.exists('app_icon.icns') else None,
    bundle_identifier='com.hcoderdev.iportfoliotracker',
    info_plist={
        'CFBundleName': 'iPortfolioTracker',
        'CFBundleDisplayName': 'iPortfolioTracker',
        'CFBundleShortVersionString': '2.0.0',
        'CFBundleVersion': '2.0.0',
        'NSHighResolutionCapable': True,
        'LSMinimumSystemVersion': '11.0',
    },
)
