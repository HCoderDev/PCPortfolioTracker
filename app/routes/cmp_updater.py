import time
from datetime import datetime, timezone
from flask import Blueprint, render_template, request, redirect, url_for, flash, jsonify
from app.repositories.category_repository import CategoryRepository
from app.repositories.asset_repository import AssetRepository
from app.repositories.transaction_repository import TransactionRepository
from app.services.portfolio_service import PortfolioService
from app.services.cmp_service import CmpDataService, CMP_PRESETS, run_cmp_diagnostics
from app.utils.date_utils import parse_iso_date

cmp_updater_bp = Blueprint('cmp_updater', __name__)


@cmp_updater_bp.route('/cmp/category/<int:cat_id>/config', methods=['POST'])
def save_category_config(cat_id: int):
    preset = request.form.get('preset', '').strip()
    if preset in CMP_PRESETS:
        cfg = dict(CMP_PRESETS[preset])
    else:
        cfg = {
            'is_enabled': bool(request.form.get('is_enabled')),
            'provider_name': request.form.get('provider_name', '').strip(),
            'base_url': request.form.get('base_url', '').strip(),
            'http_method': request.form.get('http_method', 'GET').strip().upper() or 'GET',
            'headers_json': request.form.get('headers_json', '{}').strip() or '{}',
            'query_params_json': request.form.get('query_params_json', '{}').strip() or '{}',
            'symbol_placeholder': request.form.get('symbol_placeholder', '{symbol}').strip() or '{symbol}',
            'cmp_json_path': request.form.get('cmp_json_path', '').strip(),
            'date_json_path': request.form.get('date_json_path', '').strip(),
            'currency_json_path': request.form.get('currency_json_path', '').strip(),
            'date_format': request.form.get('date_format', '').strip(),
            'timeout_seconds': request.form.get('timeout_seconds', 15),
            'retry_count': request.form.get('retry_count', 1),
        }
    CategoryRepository.update_cmp_config(cat_id, cfg)
    flash("CMP Auto Update configuration saved.", "success")
    return redirect(request.referrer or url_for('categories.category_detail', cat_id=cat_id))


@cmp_updater_bp.route('/cmp/category/<int:cat_id>/test', methods=['POST'])
def test_category_config(cat_id: int):
    data = request.get_json(silent=True) or request.form
    symbol = (data.get('sample_symbol') or '').strip()
    cfg = {
        'base_url': (data.get('base_url') or '').strip(),
        'http_method': (data.get('http_method') or 'GET').strip().upper(),
        'headers_json': (data.get('headers_json') or '{}').strip(),
        'symbol_placeholder': (data.get('symbol_placeholder') or '{symbol}').strip() or '{symbol}',
        'cmp_json_path': (data.get('cmp_json_path') or '').strip(),
        'date_json_path': (data.get('date_json_path') or '').strip(),
        'currency_json_path': (data.get('currency_json_path') or '').strip(),
        'date_format': (data.get('date_format') or '').strip(),
        'timeout_seconds': int(data.get('timeout_seconds') or 15),
        'retry_count': int(data.get('retry_count') if data.get('retry_count') is not None else 1),
    }
    res = CmpDataService.fetch_cmp(cfg, symbol, capture_preview=True)
    return jsonify({
        'success': res.get('success', False),
        'status_code': res.get('status_code'),
        'price': res.get('price'),
        'price_date_str': res.get('price_date_str', ''),
        'currency': res.get('currency', ''),
        'raw_preview': res.get('raw_preview', ''),
        'error': res.get('error', ''),
    })


@cmp_updater_bp.route('/cmp/asset/<int:asset_id>/fetch', methods=['POST'])
def fetch_asset_cmp(asset_id: int):
    asset = AssetRepository.get_by_id(asset_id)
    if not asset:
        return jsonify({'success': False, 'error': 'Asset not found'}), 404
    cat = CategoryRepository.get_by_id(asset['category_id']) if asset.get('category_id') else None
    if not cat or not cat['cmp_config'].get('is_enabled'):
        return jsonify({'success': False, 'error': 'CMP Auto Update is not enabled for this category.'}), 400
    symbol = asset.get('effective_cmp_symbol') or ''
    if not symbol:
        return jsonify({'success': False, 'error': 'Asset is missing both Ticker and External CMP Symbol.'}), 400

    res = CmpDataService.fetch_cmp(cat['cmp_config'], symbol)
    if not res.get('success'):
        return jsonify({'success': False, 'error': res.get('error', 'Fetch failed'), 'symbol': symbol})

    old_price = float(asset.get('current_price') or 0.0)
    new_price = float(res['price'])
    diff = new_price - old_price
    diff_pct = (diff / old_price * 100.0) if old_price > 0 else 0.0

    return jsonify({
        'success': True,
        'asset_id': asset_id,
        'symbol': symbol,
        'provider_name': cat['cmp_config'].get('provider_name') or 'Configured API',
        'old_price': old_price,
        'new_price': new_price,
        'diff': diff,
        'diff_pct': diff_pct,
        'price_date_iso': res['price_date'].strftime('%Y-%m-%d') if res.get('price_date') else '',
        'price_date_str': res.get('price_date_str', ''),
        'currency': res.get('currency', ''),
        'retrieved_at_str': (res.get('retrieved_at') or datetime.now(timezone.utc)).strftime('%d-%m-%Y %H:%M UTC'),
    })


@cmp_updater_bp.route('/cmp/asset/<int:asset_id>/apply', methods=['POST'])
def apply_asset_cmp(asset_id: int):
    asset = AssetRepository.get_by_id(asset_id)
    if not asset:
        return jsonify({'success': False, 'error': 'Asset not found'}), 404
    data = request.get_json(silent=True) or request.form
    try:
        new_price = float(data.get('price') or 0.0)
    except (TypeError, ValueError):
        return jsonify({'success': False, 'error': 'Invalid price'}), 400
    if new_price <= 0:
        return jsonify({'success': False, 'error': 'Price must be positive'}), 400

    pdate_iso = (data.get('price_date_iso') or '').strip()
    ext_dt = parse_iso_date(pdate_iso) if pdate_iso else None
    now_dt = datetime.now(timezone.utc)
    AssetRepository.update_cmp_metadata(asset_id, new_price, external_cmp_date=ext_dt, retrieved_at=now_dt)
    if asset.get('category_id'):
        CategoryRepository.update_last_updated_date(asset['category_id'], now_dt)

    return jsonify({'success': True, 'asset_id': asset_id, 'new_price': new_price})


@cmp_updater_bp.route('/cmp/category/<int:cat_id>/bulk-fetch', methods=['POST'])
def bulk_fetch_category(cat_id: int):
    cat = CategoryRepository.get_by_id(cat_id)
    if not cat:
        return jsonify({'success': False, 'error': 'Category not found'}), 404

    cfg = cat['cmp_config']
    assets = sorted(AssetRepository.get_by_category(cat_id), key=lambda a: a['name'].lower())
    include_sold = bool((request.get_json(silent=True) or {}).get('include_sold', False))

    items = []
    for idx, asset in enumerate(assets):
        if not include_sold:
            txs = TransactionRepository.get_by_asset(asset['id'])
            if PortfolioService.is_sold_off(asset, txs):
                continue
        symbol = asset.get('effective_cmp_symbol') or ''
        old_price = float(asset.get('current_price') or 0.0)
        if not cfg.get('is_enabled') or not symbol:
            items.append({
                'asset_id': asset['id'],
                'name': asset['name'],
                'symbol': symbol,
                'status': 'ignored',
                'old_price': old_price,
                'new_price': None,
                'diff': 0.0,
                'diff_pct': 0.0,
                'price_date_iso': '',
                'price_date_str': '',
                'error': 'API disabled' if not cfg.get('is_enabled') else 'Missing symbol',
            })
            continue

        if idx > 0:
            time.sleep(0.12)
        res = CmpDataService.fetch_cmp(cfg, symbol)
        if res.get('success'):
            new_price = float(res['price'])
            diff = new_price - old_price
            diff_pct = (diff / old_price * 100.0) if old_price > 0 else 0.0
            items.append({
                'asset_id': asset['id'],
                'name': asset['name'],
                'symbol': symbol,
                'status': 'success',
                'old_price': old_price,
                'new_price': new_price,
                'diff': diff,
                'diff_pct': diff_pct,
                'price_date_iso': res['price_date'].strftime('%Y-%m-%d') if res.get('price_date') else '',
                'price_date_str': res.get('price_date_str', ''),
                'error': '',
            })
        else:
            items.append({
                'asset_id': asset['id'],
                'name': asset['name'],
                'symbol': symbol,
                'status': 'failed',
                'old_price': old_price,
                'new_price': None,
                'diff': 0.0,
                'diff_pct': 0.0,
                'price_date_iso': '',
                'price_date_str': '',
                'error': res.get('error', 'Failed'),
            })

    return jsonify({'success': True, 'category_id': cat_id, 'items': items})


@cmp_updater_bp.route('/cmp/category/<int:cat_id>/bulk-apply', methods=['POST'])
def bulk_apply_category(cat_id: int):
    data = request.get_json(silent=True) or {}
    updates = data.get('updates') or []
    now_dt = datetime.now(timezone.utc)
    applied = 0
    for u in updates:
        try:
            aid = int(u['asset_id'])
            price = float(u['price'])
            if price <= 0:
                continue
            pdate_iso = (u.get('price_date_iso') or '').strip()
            ext_dt = parse_iso_date(pdate_iso) if pdate_iso else None
            AssetRepository.update_cmp_metadata(aid, price, external_cmp_date=ext_dt, retrieved_at=now_dt)
            applied += 1
        except Exception:
            continue

    if applied > 0:
        CategoryRepository.update_last_updated_date(cat_id, now_dt)

    return jsonify({'success': True, 'applied_count': applied})


@cmp_updater_bp.route('/cmp-diagnostics')
def diagnostics():
    results = run_cmp_diagnostics()
    passed_count = sum(1 for r in results if r['passed'])
    return render_template('cmp_diagnostics.html', results=results, passed_count=passed_count, total_count=len(results))
