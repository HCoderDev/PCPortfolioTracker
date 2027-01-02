from datetime import datetime, timezone
from flask import Blueprint, render_template, request, redirect, url_for, flash, jsonify
from app.repositories.asset_repository import AssetRepository
from app.repositories.category_repository import CategoryRepository
from app.repositories.analysis_repository import AnalysisRepository
from app.services.stock_analysis_service import StockAnalysisService
from app.utils.date_utils import parse_iso_date

analysis_bp = Blueprint('analysis', __name__)

@analysis_bp.route('/analysis/value/<int:asset_id>', methods=['GET', 'POST'])
def stock_value_analysis(asset_id: int):
    asset = AssetRepository.get_by_id(asset_id)
    if not asset:
        flash("Asset not found.", "danger")
        return redirect(url_for('assets.list_assets'))

    if request.method == 'POST':
        data = {
            'cmp': float(request.form.get('cmp', asset['current_price']) or 0.0),
            'intrinsic_pe': float(request.form.get('intrinsic_pe', 0.0) or 0.0),
            'industry_pe': float(request.form.get('industry_pe', 0.0) or 0.0),
            'book_value': float(request.form.get('book_value', 0.0) or 0.0),
            'debt_to_equity': float(request.form.get('debt_to_equity', 0.0) or 0.0),
            'price_to_sales': float(request.form.get('price_to_sales', 0.0) or 0.0),
            'investment_period': int(request.form.get('investment_period', 3) or 3),
            'free_cash_flow': float(request.form.get('free_cash_flow', 0.0) or 0.0),
            'fcf_ratio': float(request.form.get('fcf_ratio', 0.0) or 0.0),
            'consensus_growth_rate': float(request.form.get('consensus_growth_rate', 0.0) or 0.0),
            'consensus_div_payout_ratio': float(request.form.get('consensus_div_payout_ratio', 0.0) or 0.0),
            'eps_values_string': request.form.get('eps_values_string', '').strip(),
            'dps_values_string': request.form.get('dps_values_string', '').strip(),
            'industry': request.form.get('industry', '').strip(),
            'best_case_pe': float(request.form.get('best_case_pe', 0.0) or 0.0)
        }
        AnalysisRepository.create_or_update_value_analysis(asset_id, data)
        flash("Graham Value Analysis saved.", "success")
        return redirect(url_for('assets.asset_detail', asset_id=asset_id))

    analysis = AnalysisRepository.get_stock_value_analysis(asset_id)
    return render_template('analysis/value.html', asset=asset, analysis=analysis)

@analysis_bp.route('/analysis/dcf/<int:asset_id>', methods=['GET', 'POST'])
def stock_dcf_analysis(asset_id: int):
    asset = AssetRepository.get_by_id(asset_id)
    if not asset:
        flash("Asset not found.", "danger")
        return redirect(url_for('assets.list_assets'))

    if request.method == 'POST':
        data = {
            'cmp': float(request.form.get('cmp', asset['current_price']) or 0.0),
            'starting_fcf': float(request.form.get('starting_fcf', 0.0) or 0.0),
            'growth_rate': float(request.form.get('growth_rate', 0.0) or 0.0),
            'discount_rate': float(request.form.get('discount_rate', 10.0) or 10.0),
            'terminal_growth': float(request.form.get('terminal_growth', 3.0) or 3.0),
            'shares': float(request.form.get('shares', 1.0) or 1.0)
        }
        AnalysisRepository.create_or_update_dcf_analysis(asset_id, data)
        flash("DCF Valuation Model saved.", "success")
        return redirect(url_for('assets.asset_detail', asset_id=asset_id))

    analysis = AnalysisRepository.get_stock_dcf_analysis(asset_id)
    return render_template('analysis/dcf.html', asset=asset, analysis=analysis)

@analysis_bp.route('/analysis/split/<int:asset_id>', methods=['POST'])
def stock_split(asset_id: int):
    split_new = float(request.form.get('split_ratio_new', 1.0) or 0.0)
    split_old = float(request.form.get('split_ratio_old', 1.0) or 0.0)
    if split_new <= 0 or split_old <= 0:
        flash("Split ratio values must be greater than zero.", "danger")
        return redirect(url_for('assets.asset_detail', asset_id=asset_id))
    StockAnalysisService.process_stock_split(asset_id, split_new, split_old)
    flash(f"Applied Stock Split {int(split_new)}:{int(split_old)}.", "success")
    return redirect(url_for('assets.asset_detail', asset_id=asset_id))


def _parse_merger_params(src_dict) -> dict:
    raw_date = (src_dict.get('merger_date') or '').strip()
    merger_dt = parse_iso_date(raw_date) if raw_date else datetime.now(timezone.utc)

    def _as_bool(key, default=False):
        v = src_dict.get(key)
        if v is None:
            return default
        if isinstance(v, bool):
            return v
        return str(v).lower() in ('1', 'true', 'on', 'yes')

    return {
        'source_asset_id': int(src_dict.get('source_asset_id') or 0),
        'target_mode': src_dict.get('target_mode', 'existing'),
        'target_asset_id': int(src_dict.get('target_asset_id') or 0),
        'new_target_name': src_dict.get('new_target_name', ''),
        'new_target_ticker': src_dict.get('new_target_ticker', ''),
        'new_target_price': float(src_dict.get('new_target_price') or 0.0),
        'new_target_category_id': int(src_dict.get('new_target_category_id') or 0),
        'merger_date': merger_dt,
        'source_shares': float(src_dict.get('source_shares') or 0.0),
        'target_shares': float(src_dict.get('target_shares') or 0.0),
        'fractional_handling': src_dict.get('fractional_handling', 'keepExact'),
        'cash_in_lieu_amount': float(src_dict.get('cash_in_lieu_amount') or 0.0),
        'migrate_notes_and_reminders': _as_bool('migrate_notes_and_reminders', False),
        'add_source_as_alias': _as_bool('add_source_as_alias', False),
        'append_audit_note_to_transactions': _as_bool('append_audit_note_to_transactions', False),
        'create_merger_summary_note': _as_bool('create_merger_summary_note', False),
        'delete_source_if_empty': _as_bool('delete_source_if_empty', False),
    }


@analysis_bp.route('/analysis/merger', methods=['GET', 'POST'])
def company_merger():
    if request.method == 'POST':
        try:
            params = _parse_merger_params(request.form)
            result = StockAnalysisService.execute_company_merger(params)
            flash(result['summary_message'], 'success')
            return redirect(url_for('assets.asset_detail', asset_id=result['target_asset_id']))
        except Exception as e:
            flash(str(e), 'danger')

    assets = [a for a in AssetRepository.get_all() if a.get('holding_type', 'investment') == 'investment']
    categories = [c for c in CategoryRepository.get_all() if not c.get('is_bank')]
    today_iso = datetime.now(timezone.utc).strftime('%Y-%m-%d')
    return render_template('analysis/merger.html', assets=assets, categories=categories, today_iso=today_iso)


@analysis_bp.route('/analysis/merger/preview', methods=['POST'])
def company_merger_preview():
    data = request.get_json(silent=True) or {}
    try:
        params = _parse_merger_params(data)
        preview = StockAnalysisService.preview_company_merger(params)
        return jsonify({'preview': preview})
    except Exception as e:
        return jsonify({'error': str(e), 'preview': None}), 400
