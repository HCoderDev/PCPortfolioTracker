from flask import Blueprint, render_template, request, redirect, url_for, flash
from app.repositories.buy_decision_repository import BuyDecisionRepository
from app.repositories.asset_repository import AssetRepository

buy_decision_bp = Blueprint('buy_decision', __name__)


@buy_decision_bp.route('/buy-decision-helper')
def index():
    helpers = BuyDecisionRepository.get_all()
    all_assets = AssetRepository.get_all()
    search_q = request.args.get('q', '').strip().lower()
    rating_filter = request.args.get('rating', 'all')

    counts = {
        'strong_buy': sum(1 for h in helpers if h['rating']['key'] == 'strongBuy'),
        'buy_acc': sum(1 for h in helpers if h['rating']['key'] in ('buy', 'accumulate')),
        'hold_avoid': sum(1 for h in helpers if h['rating']['key'] in ('hold', 'avoidSell')),
    }

    filtered = []
    for h in helpers:
        if rating_filter != 'all' and h['rating']['key'] != rating_filter:
            continue
        if search_q:
            if search_q not in h['active_name'].lower() and search_q not in (h['active_ticker'] or '').lower():
                continue
        filtered.append(h)

    return render_template(
        'buy_decision_helper.html',
        helpers=filtered,
        all_count=len(helpers),
        counts=counts,
        search_q=request.args.get('q', '').strip(),
        rating_filter=rating_filter,
        assets=all_assets,
    )


@buy_decision_bp.route('/buy-decision-helper/save', methods=['POST'])
def save():
    helper_id = request.form.get('helper_id', '').strip()
    asset_id_raw = request.form.get('asset_id', '').strip()
    asset_id = int(asset_id_raw) if asset_id_raw else None

    name = request.form.get('name', '').strip()
    if asset_id is None and not name:
        flash("Please select a portfolio asset or enter a standalone entry name.", "danger")
        return redirect(request.referrer or url_for('buy_decision.index'))

    if asset_id is not None and not name:
        linked = AssetRepository.get_by_id(asset_id)
        if linked:
            name = linked['name']

    def _flt(key):
        raw = request.form.get(key, '').strip()
        try:
            return float(raw) if raw else 0.0
        except ValueError:
            return 0.0

    hold_val = _flt('hold_price')
    avoid_raw = request.form.get('avoid_price', '').strip()
    avoid_val = _flt('avoid_price') if avoid_raw else (hold_val if hold_val > 0 else 0.0)

    payload = {
        'asset_id': asset_id,
        'name': name,
        'ticker': request.form.get('ticker', '').strip().upper(),
        'current_price': _flt('current_price'),
        'currency_code': request.form.get('currency_code', 'USD').strip().upper(),
        'strong_buy_price': _flt('strong_buy_price'),
        'buy_price': _flt('buy_price'),
        'accumulate_price': _flt('accumulate_price'),
        'hold_price': hold_val,
        'avoid_price': avoid_val,
        'notes': request.form.get('notes', '').strip(),
    }

    if helper_id:
        BuyDecisionRepository.update(int(helper_id), payload)
        flash("Buy Decision Target Bands updated.", "success")
    else:
        BuyDecisionRepository.create(payload)
        flash("Buy Decision Target Band created.", "success")

    redirect_to = request.form.get('redirect_to', '').strip()
    if redirect_to:
        return redirect(redirect_to)
    return redirect(url_for('buy_decision.index'))


@buy_decision_bp.route('/buy-decision-helper/delete/<int:helper_id>', methods=['POST'])
def delete(helper_id: int):
    BuyDecisionRepository.delete(helper_id)
    flash("Buy Decision entry deleted.", "info")
    return redirect(request.referrer or url_for('buy_decision.index'))
