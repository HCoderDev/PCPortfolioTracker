from datetime import datetime
from flask import Blueprint, render_template, request, redirect, url_for, flash, jsonify
from app.repositories.category_repository import CategoryRepository
from app.repositories.asset_repository import AssetRepository
from app.repositories.transaction_repository import TransactionRepository
from app.repositories.currency_repository import CurrencyRepository
from app.repositories.broker_repository import BrokerRepository
from app.repositories.analysis_repository import AnalysisRepository
from app.repositories.banking_repository import (
    BankAccountRepository,
    FixedDepositRepository,
    FDInterestRepository,
    CreditCardRepository,
    CreditCardTransactionRepository,
)
from app.services.portfolio_service import PortfolioService
from app.services.fifo_service import FifoService
from app.services.xirr_service import XirrService
from app.services.stock_analysis_service import StockAnalysisService
from app.services.banking_service import BankingCalculator, BankingService, BankingPortfolioIntegration
from app.services.cmp_service import CMP_PRESETS
from app.utils.date_utils import parse_iso_date
from app.utils.formatters import asset_freshness_badge

def calculate_category_growth_timeline(cat_assets, rate=1.0):
    all_txs = []
    asset_price_map = {}
    for asset in cat_assets:
        asset_id = asset['id']
        asset_price_map[asset_id] = float(asset.get('current_price', 0.0) or 0.0)
        txs = TransactionRepository.get_by_asset(asset_id)
        for t in txs:
            t_date = t.get('date')
            if not t_date: continue
            raw_type = (t.get('raw_type') or t.get('type') or '').upper()
            all_txs.append({
                'date': t_date,
                'raw_type': raw_type,
                'units': float(t.get('units', 0.0) or 0.0),
                'price_per_unit': float(t.get('price_per_unit', 0.0) or 0.0),
                'asset_id': asset_id,
                'id': t.get('id', 0)
            })

    if not all_txs:
        return []

    all_txs.sort(key=lambda x: (x['date'], x['id']))
    ledgers = {}
    timeline_points = []

    for tx in all_txs:
        aid = tx['asset_id']
        if aid not in ledgers:
            ledgers[aid] = {'buy_lots': [], 'current_units': 0.0}
        
        ledger = ledgers[aid]
        raw = tx['raw_type']
        units = tx['units']
        price = tx['price_per_unit']

        if raw in ['BUY', 'DEPOSIT', 'CONTRIBUTION', 'EMPLOYEE_CONTRIBUTION', 'EMPLOYER_CONTRIBUTION']:
            ledger['buy_lots'].append({'remaining_units': units, 'buy_price': price})
            ledger['current_units'] += units
        elif raw in ['SELL', 'WITHDRAWAL', 'MATURITY', 'SURRENDER']:
            units_to_sell = units
            ledger['current_units'] -= units
            for lot in ledger['buy_lots']:
                if units_to_sell <= 0: break
                if lot['remaining_units'] > 0:
                    taken = min(units_to_sell, lot['remaining_units'])
                    lot['remaining_units'] -= taken
                    units_to_sell -= taken

        tot_invested = 0.0
        tot_val = 0.0

        for a_id, leg in ledgers.items():
            curr_p = asset_price_map.get(a_id, 0.0)
            inv = sum(l['remaining_units'] * l['buy_price'] for l in leg['buy_lots'] if l['remaining_units'] > 0)
            val = max(0.0, leg['current_units']) * curr_p
            tot_invested += inv
            tot_val += val

        dt_str = tx['date'].strftime('%d-%m-%Y') if hasattr(tx['date'], 'strftime') else str(tx['date'])[:10]
        dt_iso = tx['date'].strftime('%Y-%m-%d') if hasattr(tx['date'], 'strftime') else str(tx['date'])[:10]
        timeline_points.append({
            'date': dt_str,
            'date_iso': dt_iso,
            'invested': round(tot_invested * rate, 2),
            'value': round(tot_val * rate, 2)
        })

    today_now = datetime.now()
    today_str = today_now.strftime('%d-%m-%Y')
    today_iso = today_now.strftime('%Y-%m-%d')
    if timeline_points and timeline_points[-1]['date'] != today_str:
        timeline_points.append({
            'date': today_str,
            'date_iso': today_iso,
            'invested': timeline_points[-1]['invested'],
            'value': timeline_points[-1]['value']
        })

    return timeline_points

categories_bp = Blueprint('categories', __name__)

@categories_bp.route('/categories')
def list_categories():
    categories = CategoryRepository.get_all()
    all_assets = AssetRepository.get_all()
    currencies = CurrencyRepository.get_all()

    category_cards = []
    total_portfolio_val_inr = 0.0
    rollup = BankingPortfolioIntegration.account_rollup_map()
    all_bank_accs = BankAccountRepository.get_all(include_archived=False)

    for cat in categories:
        cat_assets = [a for a in all_assets if a['category_id'] == cat['id']]
        rate = PortfolioService.current_inr_exchange_rate(cat, currencies)

        cat_invested = 0.0
        cat_value = 0.0
        cat_value_inr = 0.0
        active_cat_assets = []

        for asset in cat_assets:
            txs = TransactionRepository.get_by_asset(asset['id'])
            if PortfolioService.is_sold_off(asset, txs): continue
            active_cat_assets.append(asset)

            inv = PortfolioService.invested_value(asset, txs)
            val = PortfolioService.current_value(asset, txs)
            val_inr = PortfolioService.current_value_inr(asset, txs, rate)

            cat_invested += inv
            cat_value += val
            cat_value_inr += val_inr

        scope_assets = active_cat_assets if active_cat_assets else cat_assets
        updated_dates = [a['last_updated_date'] for a in scope_assets if a.get('last_updated_date')]
        latest_badge = asset_freshness_badge(max(updated_dates)) if updated_dates else {'text': '', 'color': 'slate', 'is_set': False}

        bank_cnt = 0
        if cat.get('is_bank'):
            for b_acc in all_bank_accs:
                if b_acc.get('category_id') == cat['id']:
                    bank_cnt += 1
                    m = rollup.get(b_acc['id'], {'balance': 0.0, 'fd_principal': 0.0, 'total_value': 0.0})
                    cat_invested += (m['balance'] + m['fd_principal'])
                    cat_value += m['total_value']
                    cat_value_inr += m['total_value'] * rate

        total_portfolio_val_inr += cat_value_inr

        category_cards.append({
            'category': cat,
            'assets_count': len(cat_assets) + bank_cnt,
            'assets_updated_count': len(updated_dates),
            'assets_scope_count': len(scope_assets),
            'assets_latest_text': latest_badge['text'] if updated_dates else '',
            'invested': cat_invested,
            'current_value': cat_value,
            'current_value_inr': cat_value_inr,
            'gain_loss': cat_value - cat_invested,
            'gain_loss_pct': ((cat_value - cat_invested) / cat_invested * 100.0) if cat_invested > 0 else 0.0,
            'rate': rate
        })

    for card in category_cards:
        card['actual_allocation_pct'] = (card['current_value_inr'] / total_portfolio_val_inr * 100.0) if total_portfolio_val_inr > 0 else 0.0

    return render_template('categories/list.html', category_cards=category_cards, currencies=currencies, all_categories=categories)

@categories_bp.route('/categories/<int:cat_id>')
def category_detail(cat_id: int):
    category = CategoryRepository.get_by_id(cat_id)
    if not category:
        flash("Category not found.", "danger")
        return redirect(url_for('categories.list_categories'))

    subcategories = CategoryRepository.get_subcategories(cat_id)
    cat_assets = AssetRepository.get_by_category(cat_id)
    currencies = CurrencyRepository.get_all()
    rate = PortfolioService.current_inr_exchange_rate(category, currencies)
    all_categories = CategoryRepository.get_all()

    sort_by = request.args.get('sort', 'investedDesc')
    group_by = request.args.get('group', 'subcategory')
    xirr_mode = request.args.get('xirr_mode', 'lifetime')
    display_currency = request.args.get('currency', category['currency_code'])
    use_inr = (display_currency == 'INR' and category['currency_code'] != 'INR')
    disp_rate = rate if use_inr else 1.0
    disp_curr_code = 'INR' if use_inr else category['currency_code']

    asset_rows = []
    tot_inv = 0.0
    tot_val = 0.0
    tot_realized_pl = 0.0
    tot_lifetime_invested = 0.0
    tot_lifetime_retrieved = 0.0
    tot_lifetime_dividend = 0.0

    all_lifetime_cfs = []
    all_active_cfs = []
    active_asset_tx_pairs = []
    tx_by_asset = {}

    for asset in cat_assets:
        txs = TransactionRepository.get_by_asset(asset['id'])
        tx_by_asset[asset['id']] = txs
        inv = PortfolioService.invested_value(asset, txs)
        val = PortfolioService.current_value(asset, txs)
        units = PortfolioService.total_units(txs, asset.get('holding_type', 'investment'))
        is_sold_off = PortfolioService.is_sold_off(asset, txs)
        is_cash = bool(asset.get('is_cash_position'))

        fifo_res = FifoService.calculate(txs)
        realized_pl = fifo_res.realized_profit_loss
        div = PortfolioService.lifetime_dividend(asset, txs)
        avg_cost = (inv / units) if (units and units > 0 and asset.get('holding_type', 'investment') == 'investment') else 0.0

        tot_inv += inv
        tot_val += val

        if not is_cash:
            tot_realized_pl += realized_pl
            tot_lifetime_invested += fifo_res.lifetime_invested
            tot_lifetime_retrieved += fifo_res.lifetime_retrieved
            tot_lifetime_dividend += div

            asset_lifetime_cfs = PortfolioService.cash_flows_inr(asset, txs, rate, mode="lifetime") if use_inr else PortfolioService.cash_flows(asset, txs, mode="lifetime")
            all_lifetime_cfs.extend(asset_lifetime_cfs)

        lifetime_xirr = None if is_cash else (PortfolioService.xirr_inr(asset, txs, rate, mode="lifetime") if use_inr else PortfolioService.xirr(asset, txs, mode="lifetime"))

        if not is_sold_off:
            if not is_cash:
                asset_active_cfs = PortfolioService.cash_flows_inr(asset, txs, rate, mode="active") if use_inr else PortfolioService.cash_flows(asset, txs, mode="active")
                all_active_cfs.extend(asset_active_cfs)
            active_asset_tx_pairs.append((asset, txs))

        recency_badge = PortfolioService.recency_badge(txs)
        tx_counts = PortfolioService.transaction_counts(txs, asset.get('holding_type', 'investment'))
        bought_units = sum(t['units'] for t in txs if t['type'] == 'BUY')
        sold_units = sum(t['units'] for t in txs if t['type'] == 'SELL')

        val_analysis = None
        if category.get('is_individual_equity'):
            va = AnalysisRepository.get_stock_value_analysis(asset['id'])
            if va:
                cmp_p = float(asset.get('current_price') or 0.0)
                iv = float(va.get('intrinsic_value') or 0.0)
                mos = ((iv - cmp_p) / iv * 100.0) if iv > 0 else 0.0
                cagr = float(va.get('projected_cagr') or 0.0)
                val_analysis = {
                    'intrinsic_value': iv,
                    'projected_cagr': cagr,
                    'margin_of_safety': mos,
                    'is_undervalued': iv > cmp_p and cmp_p > 0,
                }

        asset_rows.append({
            'asset': asset,
            'units': units,
            'bought_units': bought_units,
            'sold_units': sold_units,
            'avg_cost': avg_cost * disp_rate,
            'invested': inv * disp_rate,
            'current_value': val * disp_rate,
            'invested_inr': inv * rate,
            'current_value_inr': val * rate,
            'gain_loss': (val - inv) * disp_rate,
            'gain_loss_pct': ((val - inv) / inv * 100.0) if inv > 0 else 0.0,
            'realized_pl': realized_pl * disp_rate,
            'dividend': div * disp_rate,
            'lifetime_xirr': lifetime_xirr,
            'recency_badge': recency_badge,
            'tx_counts': tx_counts,
            'value_analysis': val_analysis,
            'is_sold_off': is_sold_off,
        })

    # Sorting (AssetSortOption from 3d1f3ff)
    def _sort_key(row):
        name_key = (row['asset']['name'] or '').lower()
        if sort_by == 'investedAsc':
            return (row['invested'], name_key)
        if sort_by == 'nameAsc':
            return (name_key,)
        if sort_by == 'nameDesc':
            return tuple(-ord(c) for c in name_key)
        if sort_by == 'currentValueDesc':
            return (-row['current_value'], name_key)
        if sort_by == 'gainLossDesc':
            return (-row['gain_loss'], name_key)
        if sort_by == 'xirrDesc':
            x = row['lifetime_xirr'] if row['lifetime_xirr'] is not None else -1e18
            return (-x, name_key)
        return (-row['invested'], name_key)  # default investedDesc

    active_rows = sorted([r for r in asset_rows if not r['is_sold_off']], key=_sort_key)
    sold_rows = sorted([r for r in asset_rows if r['is_sold_off']], key=_sort_key)

    # Subcategory grouping for active assets
    subcat_lookup = {sc['id']: sc for sc in subcategories}
    grouped_active = []
    if group_by == 'subcategory' and subcategories:
        groups_map = {}
        for r in active_rows:
            sc_id = r['asset'].get('subcategory_id')
            sc = subcat_lookup.get(sc_id)
            key = sc_id if sc else 0
            if key not in groups_map:
                groups_map[key] = {
                    'id': key,
                    'name': sc['name'] if sc else 'Unassigned',
                    'target_allocation': sc['target_allocation'] if sc else 0.0,
                    'rows': [],
                    'total_value': 0.0,
                    'total_invested': 0.0,
                }
            groups_map[key]['rows'].append(r)
            groups_map[key]['total_value'] += r['current_value']
            groups_map[key]['total_invested'] += r['invested']
        grouped_active = list(groups_map.values())
        if sort_by in ('investedDesc', 'currentValueDesc'):
            grouped_active.sort(key=lambda g: (g['id'] == 0, -g['total_value'], g['name'].lower()))
        else:
            grouped_active.sort(key=lambda g: (g['id'] == 0, g['name'].lower()))

    # Bank Category Integration (c4b7a7f BankCategoryDetailSection)
    bank_section = None
    if category.get('is_bank'):
        all_accs = BankAccountRepository.get_all(include_archived=False)
        linked_accs = [a for a in all_accs if a.get('category_id') == cat_id]
        unlinked_accs = [a for a in all_accs if not a.get('category_id')]
        rollup = BankingPortfolioIntegration.account_rollup_map()
        all_fds = FixedDepositRepository.get_all()
        all_cards = CreditCardRepository.get_all()

        bank_cards_data = []
        for acc in linked_accs:
            m = rollup.get(acc['id'], {'balance': 0.0, 'fd_principal': 0.0, 'fd_value': 0.0, 'cc_outstanding': 0.0, 'total_value': 0.0, 'total_interest_gross': 0.0})
            acc_fds = [f for f in all_fds if f['bank_account_id'] == acc['id'] and f['status'] in ('Active', 'Awaiting Instructions')]
            acc_cards = [c for c in all_cards if c['bank_account_id'] == acc['id'] and c['status'] != 'Closed']
            fd_items = []
            for f in acc_fds:
                ints = FDInterestRepository.get_by_fd(f['id'])
                fd_items.append({'fd': f, 'current_value': BankingCalculator.current_fd_value(f, ints), 'urgency': BankingCalculator.urgency_status(f)})
            cc_items = []
            for c in acc_cards:
                c_txs = CreditCardTransactionRepository.get_by_card(c['id'])
                cc_items.append({'card': c, 'metrics': BankingCalculator.credit_card_metrics(c, c_txs)})

            tot_inv += (m['balance'] + m['fd_principal'])
            tot_val += m['total_value']
            tot_lifetime_dividend += m['total_interest_gross']
            bank_cards_data.append({
                'account': acc,
                'metrics': m,
                'fds': fd_items,
                'cards': cc_items,
            })

        bank_section = {
            'linked_accounts': bank_cards_data,
            'unlinked_accounts': unlinked_accs,
            'all_active_accounts': all_accs,
            'total_balance': sum(b['metrics']['balance'] for b in bank_cards_data),
            'total_fd_value': sum(b['metrics']['fd_value'] for b in bank_cards_data),
            'total_cc_due': sum(b['metrics']['cc_outstanding'] for b in bank_cards_data),
            'net_banking_total': sum(b['metrics']['total_value'] for b in bank_cards_data),
        }

    tot_inv_disp = tot_inv * disp_rate
    tot_val_disp = tot_val * disp_rate
    tot_unrealized_disp = tot_val_disp - tot_inv_disp
    tot_realized_disp = tot_realized_pl * disp_rate
    tot_div_disp = tot_lifetime_dividend * disp_rate
    tot_total_pl = tot_unrealized_disp + tot_realized_disp + tot_div_disp
    lifetime_xirr = XirrService.calculate_xirr(all_lifetime_cfs)
    active_xirr = XirrService.calculate_xirr(all_active_cfs)

    active_count = len(active_rows)
    sold_count = len(sold_rows)

    # Asset Level Allocation
    asset_allocations = []
    for row in active_rows:
        if row['current_value'] > 0:
            asset_allocations.append({
                'label': row['asset']['name'],
                'value': row['current_value'],
                'pct': (row['current_value'] / tot_val_disp * 100.0) if tot_val_disp > 0 else 0.0
            })
    if bank_section:
        for b in bank_section['linked_accounts']:
            b_val = (b['metrics']['balance'] + b['metrics']['fd_value']) * disp_rate
            if b_val > 0:
                asset_allocations.append({
                    'label': b['account']['display_title'],
                    'value': b_val,
                    'pct': (b_val / tot_val_disp * 100.0) if tot_val_disp > 0 else 0.0
                })
    asset_allocations.sort(key=lambda x: x['value'], reverse=True)

    # Subcategory Level Allocation & Drift Analysis (709c47f)
    subcat_map = {}
    subcat_rows_by_name = {}
    for row in active_rows:
        sc_id = row['asset'].get('subcategory_id')
        sc_name = subcat_lookup[sc_id]['name'] if sc_id in subcat_lookup else 'Unassigned'
        subcat_map[sc_name] = subcat_map.get(sc_name, 0.0) + row['current_value']
        subcat_rows_by_name.setdefault(sc_name, []).append(row)

    subcategory_allocations = [
        {'label': k, 'value': v, 'pct': (v / tot_val_disp * 100.0) if tot_val_disp > 0 else 0.0}
        for k, v in subcat_map.items()
    ]
    subcategory_allocations.sort(key=lambda x: x['value'], reverse=True)

    subcat_drilldowns = {}
    for sc_item in subcategory_allocations:
        sc_name = sc_item['label']
        sc_total = sc_item['value']
        sc_assets = []
        for r in sorted(subcat_rows_by_name.get(sc_name, []), key=lambda x: x['current_value'], reverse=True):
            if r['current_value'] <= 0:
                continue
            sc_assets.append({
                'id': r['asset']['id'],
                'name': r['asset']['name'],
                'holding_type': r['asset'].get('holding_type', 'investment'),
                'units': r['units'],
                'value': r['current_value'],
                'sub_pct': (r['current_value'] / sc_total * 100.0) if sc_total > 0 else 0.0,
            })
        subcat_drilldowns[sc_name] = {
            'label': sc_name,
            'total_value': sc_total,
            'category_pct': sc_item['pct'],
            'assets': sc_assets,
        }

    broker_allocations = []
    broker_drilldowns = {}
    if not category.get('is_bank'):
        raw_brokers = PortfolioService.broker_allocation(cat_assets, tx_by_asset, rate=disp_rate, is_conversion_active=True)
        for bi in raw_brokers:
            b_name = bi['broker_name']
            b_total = bi['total_value']
            b_pct = (b_total / tot_val_disp * 100.0) if tot_val_disp > 0 else 0.0
            b_assets = [
                {
                    'id': item['asset']['id'],
                    'name': item['asset']['name'],
                    'holding_type': item['asset'].get('holding_type', 'investment'),
                    'value': item['value'],
                    'broker_pct': (item['value'] / b_total * 100.0) if b_total > 0 else 0.0,
                }
                for item in bi['assets']
            ]
            broker_allocations.append({
                'label': b_name,
                'value': b_total,
                'pct': b_pct,
            })
            broker_drilldowns[b_name] = {
                'label': b_name,
                'total_value': b_total,
                'category_pct': b_pct,
                'assets': b_assets,
            }

    tot_val_inr = tot_val * rate
    subcat_target_sum = sum(sc['target_allocation'] for sc in subcategories)
    is_subcat_target_valid = (len(subcategories) == 0) or (abs(subcat_target_sum - 100.0) < 0.01)

    subcat_drift_groups = []
    for sc in subcategories:
        sc_rows = [r for r in active_rows if r['asset'].get('subcategory_id') == sc['id']]
        sc_val_inr = sum(r['current_value_inr'] for r in sc_rows)
        act_pct = (sc_val_inr / tot_val_inr * 100.0) if tot_val_inr > 0 else 0.0
        tgt_pct = sc['target_allocation']
        drift_pct = act_pct - tgt_pct
        tgt_val_inr = tot_val_inr * (tgt_pct / 100.0)
        drift_amt_inr = sc_val_inr - tgt_val_inr

        asset_items = []
        for r in sorted(sc_rows, key=lambda x: x['current_value_inr'], reverse=True):
            a_cat_pct = (r['current_value_inr'] / tot_val_inr * 100.0) if tot_val_inr > 0 else 0.0
            a_sub_pct = (r['current_value_inr'] / sc_val_inr * 100.0) if sc_val_inr > 0 else 0.0
            a_tgt = r['asset'].get('target_allocation', 0.0)
            a_drift = a_cat_pct - a_tgt
            asset_items.append({
                'asset': r['asset'],
                'units': r['units'],
                'value_inr': r['current_value_inr'],
                'cat_pct': a_cat_pct,
                'sub_pct': a_sub_pct,
                'target_pct': a_tgt,
                'drift_pct': a_drift,
            })

        subcat_drift_groups.append({
            'id': sc['id'],
            'name': sc['name'],
            'value_inr': sc_val_inr,
            'actual_pct': act_pct,
            'target_pct': tgt_pct,
            'drift_pct': drift_pct,
            'drift_amount_inr': drift_amt_inr,
            'assets': asset_items,
        })

    unassigned_rows = [r for r in active_rows if not r['asset'].get('subcategory_id') or r['asset'].get('subcategory_id') not in subcat_lookup]
    if unassigned_rows:
        u_val_inr = sum(r['current_value_inr'] for r in unassigned_rows)
        u_pct = (u_val_inr / tot_val_inr * 100.0) if tot_val_inr > 0 else 0.0
        subcat_drift_groups.append({
            'id': 0,
            'name': 'Unassigned',
            'value_inr': u_val_inr,
            'actual_pct': u_pct,
            'target_pct': 0.0,
            'drift_pct': u_pct,
            'drift_amount_inr': u_val_inr,
            'assets': [
                {
                    'asset': r['asset'],
                    'units': r['units'],
                    'value_inr': r['current_value_inr'],
                    'cat_pct': (r['current_value_inr'] / tot_val_inr * 100.0) if tot_val_inr > 0 else 0.0,
                    'sub_pct': (r['current_value_inr'] / u_val_inr * 100.0) if u_val_inr > 0 else 0.0,
                    'target_pct': r['asset'].get('target_allocation', 0.0),
                    'drift_pct': ((r['current_value_inr'] / tot_val_inr * 100.0) if tot_val_inr > 0 else 0.0) - r['asset'].get('target_allocation', 0.0),
                }
                for r in sorted(unassigned_rows, key=lambda x: x['current_value_inr'], reverse=True)
            ],
        })

    # Holding Age Distribution (hidden for bank category per c4b7a7f)
    age_dist = None
    if not category.get('is_bank'):
        rate_map = {a['id']: disp_rate for a, _ in active_asset_tx_pairs}
        age_dist = FifoService.calculate_holding_age_distribution(active_asset_tx_pairs, rate_map=rate_map, currency_code=disp_curr_code)

    growth_timeline = calculate_category_growth_timeline(cat_assets, disp_rate)

    return render_template(
        'categories/detail.html',
        category=category,
        all_categories=all_categories,
        subcategories=subcategories,
        assets=active_rows + sold_rows,
        active_rows=active_rows,
        sold_rows=sold_rows,
        grouped_active=grouped_active,
        sort_by=sort_by,
        group_by=group_by,
        xirr_mode=xirr_mode,
        display_currency=disp_curr_code,
        use_inr=use_inr,
        tot_inv=tot_inv_disp,
        tot_val=tot_val_disp,
        tot_unrealized=tot_unrealized_disp,
        tot_realized_pl=tot_realized_disp,
        tot_total_pl=tot_total_pl,
        tot_lifetime_invested=tot_lifetime_invested * disp_rate,
        tot_lifetime_retrieved=tot_lifetime_retrieved * disp_rate,
        tot_lifetime_dividend=tot_div_disp,
        lifetime_xirr=lifetime_xirr,
        active_xirr=active_xirr,
        active_count=active_count,
        sold_count=sold_count,
        tot_gain=tot_unrealized_disp,
        tot_gain_pct=((tot_unrealized_disp) / tot_inv_disp * 100.0) if tot_inv_disp > 0 else 0.0,
        rate=rate,
        asset_allocations=asset_allocations,
        subcategory_allocations=subcategory_allocations,
        subcat_drilldowns=subcat_drilldowns,
        broker_allocations=broker_allocations,
        broker_drilldowns=broker_drilldowns,
        brokers=BrokerRepository.get_all(),
        subcat_drift_groups=subcat_drift_groups,
        subcat_target_sum=subcat_target_sum,
        is_subcat_target_valid=is_subcat_target_valid,
        age_dist=age_dist,
        bank_section=bank_section,
        allowed_passive_types=CategoryRepository.allowed_passive_transaction_types(cat_id, category['name']),
        cmp_presets=CMP_PRESETS,
        growth_timeline=growth_timeline
    )

@categories_bp.route('/categories/update-last-updated/<int:cat_id>', methods=['POST'])
def update_last_updated(cat_id: int):
    category = CategoryRepository.get_by_id(cat_id)
    if not category:
        if request.headers.get('X-Requested-With') == 'XMLHttpRequest':
            return {'status': 'error', 'message': 'Category not found'}, 404
        flash("Category not found.", "danger")
        return redirect(url_for('categories.list_categories'))

    action = request.form.get('action', 'today')
    dt = None

    if action == 'today':
        dt = datetime.now()
    elif action == 'custom':
        date_str = request.form.get('last_updated_date')
        if date_str:
            dt = parse_iso_date(date_str)
        else:
            dt = datetime.now()
    elif action == 'clear':
        dt = None

    CategoryRepository.update_last_updated_date(cat_id, dt)

    if request.headers.get('X-Requested-With') == 'XMLHttpRequest':
        updated_str = dt.strftime('%d-%m-%Y %I:%M %p') if dt else None
        return {'status': 'success', 'category_id': cat_id, 'last_updated_date': updated_str}

    flash("Category data updated timestamp updated.", "success")
    return redirect(url_for('categories.category_detail', cat_id=cat_id))

@categories_bp.route('/categories/add', methods=['POST'])
def add_category():
    if 'has_passive_types_field' in request.form or 'passive_types' in request.form:
        selected_passive = request.form.getlist('passive_types')
        raw_passive = CategoryRepository.serialize_passive_types(selected_passive)
    else:
        raw_passive = None

    track_updated = bool(request.form.get('track_last_updated'))
    last_updated = None
    if track_updated:
        date_str = request.form.get('last_updated_date')
        if date_str:
            try:
                last_updated = datetime.fromisoformat(date_str)
            except ValueError:
                last_updated = datetime.now()
        else:
            last_updated = datetime.now()

    is_bank = bool(request.form.get('is_bank'))
    is_equity = False if is_bank else bool(request.form.get('is_individual_equity'))
    data = {
        'name': request.form.get('name', '').strip(),
        'currency_code': request.form.get('currency_code', 'INR').upper(),
        'last_inr_exchange_rate': float(request.form.get('last_inr_exchange_rate', 1.0) or 1.0),
        'convert_to_inr': bool(request.form.get('convert_to_inr')),
        'is_individual_equity': is_equity,
        'is_bank': is_bank,
        'target_allocation': float(request.form.get('target_allocation', 0.0) or 0.0),
        'ltcg_threshold_months': int(request.form.get('ltcg_threshold_months', 12) or 12),
        'passive_transaction_types_raw': raw_passive,
        'last_updated_date': last_updated
    }
    cat_id = CategoryRepository.create(data)
    if is_bank:
        BankingService.ensure_default_cash_in_hand_account(cat_id)
    if request.headers.get('X-Requested-With') == 'XMLHttpRequest':
        return {'status': 'success', 'category_id': cat_id}
    flash(f"Category '{data['name']}' created.", "success")
    return redirect(url_for('categories.list_categories'))

@categories_bp.route('/categories/edit/<int:cat_id>', methods=['POST'])
def edit_category(cat_id: int):
    existing = CategoryRepository.get_by_id(cat_id) or {}
    if 'has_passive_types_field' in request.form or 'passive_types' in request.form:
        selected_passive = request.form.getlist('passive_types')
        raw_passive = CategoryRepository.serialize_passive_types(selected_passive)
    else:
        raw_passive = existing.get('passive_transaction_types_raw')

    if 'has_track_last_updated_field' in request.form or 'track_last_updated' in request.form:
        track_updated = bool(request.form.get('track_last_updated'))
        last_updated = None
        if track_updated:
            date_str = request.form.get('last_updated_date')
            if date_str:
                try:
                    last_updated = datetime.fromisoformat(date_str)
                except ValueError:
                    last_updated = datetime.now()
            else:
                last_updated = datetime.now()
    else:
        last_updated = existing.get('last_updated_date')

    if 'has_convert_to_inr_field' in request.form or 'convert_to_inr' in request.form:
        convert_to_inr = bool(request.form.get('convert_to_inr'))
    else:
        convert_to_inr = bool(existing.get('convert_to_inr'))

    is_bank = bool(request.form.get('is_bank'))
    is_equity = False if is_bank else bool(request.form.get('is_individual_equity'))
    data = {
        'name': request.form.get('name', '').strip(),
        'currency_code': request.form.get('currency_code', 'INR').upper(),
        'last_inr_exchange_rate': float(request.form.get('last_inr_exchange_rate', 1.0) or 1.0),
        'convert_to_inr': convert_to_inr,
        'is_individual_equity': is_equity,
        'is_bank': is_bank,
        'target_allocation': float(request.form.get('target_allocation', 0.0) or 0.0),
        'ltcg_threshold_months': int(request.form.get('ltcg_threshold_months', 12) or 12),
        'passive_transaction_types_raw': raw_passive,
        'last_updated_date': last_updated
    }
    CategoryRepository.update(cat_id, data)
    if is_bank:
        BankingService.ensure_default_cash_in_hand_account(cat_id)
    if request.headers.get('X-Requested-With') == 'XMLHttpRequest':
        return {'status': 'success', 'category_id': cat_id}
    flash("Category updated.", "success")
    return redirect(url_for('categories.category_detail', cat_id=cat_id))

@categories_bp.route('/categories/allowed-passive-types/<int:cat_id>')
def allowed_passive_types(cat_id: int):
    cat = CategoryRepository.get_by_id(cat_id)
    cat_name = cat['name'] if cat else ''
    allowed = CategoryRepository.allowed_passive_transaction_types(cat_id, cat_name)
    current_passive = list(CategoryRepository.resolve_passive_types(cat)) if cat else []
    return jsonify({'allowed': allowed, 'current': current_passive})

@categories_bp.route('/categories/delete/<int:cat_id>', methods=['POST'])
def delete_category(cat_id: int):
    CategoryRepository.delete(cat_id)
    if request.headers.get('X-Requested-With') == 'XMLHttpRequest':
        return {'status': 'success'}
    flash("Category deleted.", "success")
    return redirect(url_for('categories.list_categories'))

@categories_bp.route('/subcategories/add', methods=['POST'])
def add_subcategory():
    cat_id = int(request.form.get('category_id'))
    name = request.form.get('name', '').strip()
    if name:
        CategoryRepository.create_subcategory(cat_id, name)
        flash(f"Sub-category '{name}' added.", "success")
    if request.headers.get('X-Requested-With') == 'XMLHttpRequest':
        return {'status': 'success'}
    return redirect(url_for('categories.category_detail', cat_id=cat_id))

@categories_bp.route('/categories/update-passive-rules/<int:cat_id>', methods=['POST'])
def update_passive_rules(cat_id: int):
    category = CategoryRepository.get_by_id(cat_id)
    if not category:
        if request.headers.get('X-Requested-With') == 'XMLHttpRequest':
            return {'status': 'error', 'message': 'Category not found'}, 404
        flash("Category not found.", "danger")
        return redirect(url_for('categories.list_categories'))

    selected_types = request.form.getlist('passive_types')
    raw_str = CategoryRepository.serialize_passive_types(selected_types)

    data = {
        'name': category['name'],
        'currency_code': category['currency_code'],
        'last_inr_exchange_rate': category['last_inr_exchange_rate'],
        'convert_to_inr': category['convert_to_inr'],
        'is_individual_equity': category['is_individual_equity'],
        'is_bank': category['is_bank'],
        'target_allocation': category['target_allocation'],
        'ltcg_threshold_months': category['ltcg_threshold_months'],
        'passive_transaction_types_raw': raw_str,
        'last_updated_date': category['last_updated_date']
    }
    CategoryRepository.update(cat_id, data)
    if request.headers.get('X-Requested-With') == 'XMLHttpRequest':
        return {'status': 'success', 'category_id': cat_id}
    flash("Passive income rules updated.", "success")
    return redirect(url_for('categories.category_detail', cat_id=cat_id))


@categories_bp.route('/categories/<int:cat_id>/save-targets', methods=['POST'])
def save_subcategory_targets(cat_id: int):
    subcategories = CategoryRepository.get_subcategories(cat_id)
    for sc in subcategories:
        key = f"subcat_target_{sc['id']}"
        if key in request.form:
            try:
                val = float(request.form.get(key) or 0.0)
                CategoryRepository.update_subcategory_target(sc['id'], val)
            except ValueError:
                pass

    cat_assets = AssetRepository.get_by_category(cat_id)
    for a in cat_assets:
        key = f"asset_target_{a['id']}"
        if key in request.form:
            try:
                val = float(request.form.get(key) or 0.0)
                AssetRepository.update_target_allocation(a['id'], val)
            except ValueError:
                pass

    flash("Subcategory & asset target allocations updated.", "success")
    return redirect(request.referrer or url_for('categories.category_detail', cat_id=cat_id))
