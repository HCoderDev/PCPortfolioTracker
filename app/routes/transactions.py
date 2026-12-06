from flask import Blueprint, request, redirect, url_for, flash, jsonify
from app.repositories.transaction_repository import TransactionRepository
from app.repositories.asset_repository import AssetRepository
from app.services.transaction_registry import TransactionTypeRegistry
from app.utils.date_utils import parse_iso_date

transactions_bp = Blueprint('transactions', __name__)


def _parse_reinvested(val):
    if val is None:
        return None
    if isinstance(val, bool):
        return val
    s = str(val).strip().lower()
    if s in ('true', '1', 'yes', 'reinvest', 'reinvested'):
        return True
    if s in ('false', '0', 'no', 'cash_out', 'withdrawn'):
        return False
    return None

def is_ajax():
    return (
        request.is_json or
        request.headers.get('X-Requested-With') == 'XMLHttpRequest' or
        'application/json' in request.headers.get('Accept', '')
    )

@transactions_bp.route('/transactions/add', methods=['POST'])
def add_transaction():
    if request.is_json:
        req_data = request.get_json()
    else:
        req_data = request.form

    asset_id = int(req_data.get('asset_id'))
    tx_type = req_data.get('type', 'BUY').upper()
    raw_type = req_data.get('raw_type', tx_type).upper()

    is_income = tx_type in ['DIVIDEND', 'INTEREST'] or raw_type in ['DIVIDEND', 'INTEREST', 'INTEREST_PAYOUT', 'BONUS', 'COUPON', 'SURVIVAL_BENEFIT']
    units = 1.0 if is_income else float(req_data.get('units', 0.0) or 0.0)
    price_per_unit = float(req_data.get('price_per_unit', 0.0) or 0.0)
    tx_date = parse_iso_date(req_data.get('date'))
    broker_id = int(req_data.get('broker_id')) if req_data.get('broker_id') else None
    inr_rate = float(req_data.get('inr_exchange_rate')) if req_data.get('inr_exchange_rate') else None
    notes = str(req_data.get('notes', '')).strip()
    is_reinvested = _parse_reinvested(req_data.get('is_reinvested'))
    reinvested_into = str(req_data.get('reinvested_into_asset_name', '') or '').strip() or None

    asset = AssetRepository.get_by_id(asset_id)
    holding_type = asset.get('holding_type', 'investment') if asset else 'investment'
    cfg = TransactionTypeRegistry.config(raw_type, holding_type)
    is_sell_tx = (tx_type == 'SELL' or 'SELL' in raw_type or 'WITHDRAWAL' in raw_type or 'MATURITY' in raw_type or 'SURRENDER' in raw_type) and not is_income
    if not is_sell_tx:
        is_reinvested = None

    data = {
        'asset_id': asset_id,
        'broker_id': broker_id,
        'type': tx_type,
        'raw_type': raw_type,
        'units': units,
        'price_per_unit': price_per_unit,
        'date': tx_date,
        'inr_exchange_rate': inr_rate,
        'notes': notes,
        'is_reinvested': is_reinvested,
        'reinvested_into_asset_name': reinvested_into,
    }
    new_id = TransactionRepository.create(data)

    # Mark non-unitized or closing asset as completed (3d1f3ff TransactionFormView.save)
    if asset and (cfg.closes_asset or (holding_type != 'investment' and is_sell_tx)):
        AssetRepository.mark_completed(asset_id, True)

    if is_ajax():
        return jsonify({'status': 'success', 'message': 'Transaction recorded.', 'id': new_id, 'asset_id': asset_id})

    flash("Transaction recorded.", "success")
    next_url = request.form.get('next') or url_for('assets.asset_detail', asset_id=asset_id)
    return redirect(next_url)

@transactions_bp.route('/transactions/edit/<int:tx_id>', methods=['POST'])
def edit_transaction(tx_id: int):
    tx = TransactionRepository.get_by_id(tx_id)
    if not tx:
        if is_ajax():
            return jsonify({'status': 'error', 'message': 'Transaction not found.'}), 404
        flash("Transaction not found.", "danger")
        return redirect(url_for('flows.index'))

    if request.is_json:
        req_data = request.get_json()
    else:
        req_data = request.form

    tx_type = req_data.get('type', tx['type']).upper()
    raw_type = req_data.get('raw_type', tx['raw_type']).upper()
    
    is_income = tx_type in ['DIVIDEND', 'INTEREST'] or raw_type in ['DIVIDEND', 'INTEREST', 'INTEREST_PAYOUT', 'BONUS', 'COUPON', 'SURVIVAL_BENEFIT']
    units = 1.0 if is_income else float(req_data.get('units', tx['units']) or 0.0)
    price_per_unit = float(req_data.get('price_per_unit', tx['price_per_unit']) or 0.0)
    tx_date = parse_iso_date(req_data.get('date')) if req_data.get('date') else tx['date']
    broker_id = int(req_data.get('broker_id')) if req_data.get('broker_id') else tx['broker_id']
    inr_rate = float(req_data.get('inr_exchange_rate')) if req_data.get('inr_exchange_rate') else tx['inr_exchange_rate']
    notes = str(req_data.get('notes', tx['notes'])).strip()
    is_reinvested = _parse_reinvested(req_data.get('is_reinvested')) if 'is_reinvested' in req_data else tx.get('is_reinvested')
    reinvested_into = str(req_data.get('reinvested_into_asset_name', tx.get('reinvested_into_asset_name') or '') or '').strip() or None
    if is_income or tx_type == 'BUY':
        is_reinvested = None

    data = {
        'asset_id': tx['asset_id'],
        'broker_id': broker_id,
        'type': tx_type,
        'raw_type': raw_type,
        'units': units,
        'price_per_unit': price_per_unit,
        'date': tx_date,
        'inr_exchange_rate': inr_rate,
        'notes': notes,
        'is_reinvested': is_reinvested,
        'reinvested_into_asset_name': reinvested_into,
    }
    TransactionRepository.update(tx_id, data)

    if is_ajax():
        return jsonify({'status': 'success', 'message': 'Transaction updated.', 'id': tx_id, 'asset_id': tx['asset_id']})

    flash("Transaction updated.", "success")
    return redirect(url_for('assets.asset_detail', asset_id=tx['asset_id']))

@transactions_bp.route('/transactions/delete/<int:tx_id>', methods=['POST'])
def delete_transaction(tx_id: int):
    tx = TransactionRepository.get_by_id(tx_id)
    asset_id = tx['asset_id'] if tx else None
    TransactionRepository.delete(tx_id)

    if is_ajax():
        return jsonify({'status': 'success', 'message': 'Transaction deleted.', 'asset_id': asset_id})

    flash("Transaction deleted.", "info")
    if asset_id:
        return redirect(url_for('assets.asset_detail', asset_id=asset_id))
    return redirect(url_for('flows.index'))


@transactions_bp.route('/transactions/reinvest/<int:tx_id>', methods=['POST'])
def toggle_reinvestment(tx_id: int):
    tx = TransactionRepository.get_by_id(tx_id)
    if not tx:
        if is_ajax():
            return jsonify({'status': 'error', 'message': 'Transaction not found.'}), 404
        flash("Transaction not found.", "danger")
        return redirect(url_for('flows.index'))

    req_data = request.get_json(silent=True) or request.form
    val = _parse_reinvested(req_data.get('is_reinvested'))
    TransactionRepository.update_reinvestment(tx_id, val)
    label = "Rebalanced (Reinvested)" if val is True else ("Cashed Out" if val is False else "Unclassified")

    if is_ajax():
        return jsonify({'status': 'success', 'tx_id': tx_id, 'is_reinvested': val, 'label': label})
    flash(f"Transaction marked as {label}.", "success")
    return redirect(request.referrer or url_for('flows.index'))
