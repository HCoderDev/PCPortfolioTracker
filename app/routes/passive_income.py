from datetime import datetime, timezone, timedelta
from flask import Blueprint, render_template, request, redirect, url_for, flash
from app.repositories.transaction_repository import TransactionRepository
from app.repositories.category_repository import CategoryRepository
from app.repositories.asset_repository import AssetRepository
from app.repositories.currency_repository import CurrencyRepository
from app.repositories.broker_repository import BrokerRepository
from app.repositories.banking_repository import PassiveIncomeEntryRepository
from app.repositories.user_repository import UserRepository
from app.services.portfolio_service import PortfolioService
from app.services.banking_service import BankingCalculator, BankingPortfolioIntegration
from app.utils.date_utils import parse_iso_date

passive_income_bp = Blueprint('passive_income', __name__)

def is_passive_income_tx(tx: dict, category: dict = None, precomputed_active: set = None) -> bool:
    raw = (tx.get('raw_type') or tx.get('type') or '').strip().upper()
    if category:
        return (
            CategoryRepository.is_passive_transaction_type(category, raw, precomputed_active=precomputed_active)
            or (tx.get('type') == 'DIVIDEND' and CategoryRepository.is_passive_transaction_type(category, 'DIVIDEND', precomputed_active=precomputed_active))
        )

    excluded_keywords = [
        'EMPLOYER', 'EMPLOYEE', 'CONTRIBUTION', 'BUY', 'SELL',
        'DEPOSIT', 'WITHDRAWAL', 'MATURITY', 'SURRENDER', 'PREMIUM'
    ]
    for kw in excluded_keywords:
        if kw in raw:
            return False

    return (
        tx.get('type') == 'DIVIDEND' or
        any(k in raw for k in ['DIVIDEND', 'INTEREST', 'BONUS', 'SURVIVAL', 'COUPON', 'RENT', 'ROYALTY'])
    )

def is_tx_allowed_by_prefs(tx: dict, asset: dict, category: dict, prefs: dict) -> bool:
    raw = (tx.get('raw_type') or tx.get('type') or '').strip().upper()
    h_type = (asset.get('holding_type') or '').lower() if asset else ''
    cat_name = (category.get('name') or '').lower() if category else ''
    if h_type == 'epf' or 'epf' in cat_name or 'provident' in cat_name:
        return bool(prefs.get('include_epf_income', True))
    if 'DIVIDEND' in raw or tx.get('type') == 'DIVIDEND':
        return bool(prefs.get('include_dividends', True))
    if 'INTEREST' in raw:
        return bool(prefs.get('include_interest', True))
    if any(k in raw for k in ('COUPON', 'BONUS', 'SURVIVAL', 'RENT', 'ROYALTY')):
        return bool(prefs.get('include_benefits_and_other', True))
    return bool(prefs.get('include_benefits_and_other', True))

def is_bank_entry_allowed_by_prefs(entry: dict, prefs: dict) -> bool:
    inc_type = (entry.get('income_type') or 'Savings Interest').strip()
    if inc_type in ('Savings Interest', 'Other Bank Interest'):
        return bool(prefs.get('include_bank_savings_interest', True))
    if inc_type == 'Maturity Interest':
        return bool(prefs.get('include_bank_maturity_fd_interest', True))
    return bool(prefs.get('include_bank_periodic_fd_interest', True))

def compute_ignored_labels(prefs: dict, configurable_cats: list) -> list:
    labels = []
    if not prefs.get('include_dividends', True):
        labels.append('Dividends')
    if not prefs.get('include_interest', True):
        labels.append('Interest')
    if not prefs.get('include_epf_income', True):
        labels.append('EPF Payouts')
    if not prefs.get('include_benefits_and_other', True):
        labels.append('Coupons & Benefits')
    if not prefs.get('include_bank_savings_interest', True):
        labels.append('Bank Savings Int.')
    if not prefs.get('include_bank_periodic_fd_interest', True):
        labels.append('Periodic FD Int.')
    if not prefs.get('include_bank_maturity_fd_interest', True):
        labels.append('Maturity FD Int.')
    for c_info in configurable_cats:
        if c_info['status'] == 'IGNORED':
            labels.append(c_info['category']['name'])
        elif c_info['status'] == 'PARTIAL':
            labels.append(f"{c_info['category']['name']} (Partial)")
    return labels

def income_category_group(raw_type: str, tx_type: str) -> str:
    raw = (raw_type or tx_type or '').upper()
    if 'DIVIDEND' in raw or tx_type == 'DIVIDEND':
        return 'dividends'
    elif 'INTEREST' in raw:
        return 'interest'
    elif 'COUPON' in raw or 'BONUS' in raw or 'SURVIVAL' in raw:
        return 'benefits'
    return 'dividends'

@passive_income_bp.route('/passive-income/preferences', methods=['POST'])
def update_preferences():
    categories = CategoryRepository.get_all()
    all_assets = AssetRepository.get_all()
    assets_count_by_cat = {}
    for a in all_assets:
        cid = a.get('category_id')
        if cid is not None:
            assets_count_by_cat[cid] = assets_count_by_cat.get(cid, 0) + 1

    configurable = [c for c in categories if not c.get('is_bank') or assets_count_by_cat.get(c['id'], 0) > 0]
    allowed_map = CategoryRepository.batch_allowed_passive_types(configurable, include_existing_transactions=True)

    action = request.form.get('action', 'save')
    if action == 'reset_all':
        UserRepository.reset_passive_prefs()
        for cat in configurable:
            all_ids = [item['id'] for item in allowed_map.get(cat['id'], [])]
            CategoryRepository.update(cat['id'], {
                **cat,
                'passive_transaction_types_raw': CategoryRepository.serialize_passive_types(all_ids),
            })
        flash("All passive income types and categories included.", "success")
    else:
        pref_keys = [
            'include_dividends',
            'include_interest',
            'include_epf_income',
            'include_benefits_and_other',
            'include_bank_savings_interest',
            'include_bank_periodic_fd_interest',
            'include_bank_maturity_fd_interest',
        ]
        UserRepository.save_passive_prefs({k: (k in request.form) for k in pref_keys})

        for cat in configurable:
            cid = cat['id']
            mode = request.form.get(f'cat_mode_{cid}')
            if mode == 'ignore':
                selected_ids = []
            elif mode == 'include':
                selected_ids = [item['id'] for item in allowed_map.get(cid, [])]
            elif f'cat_present_{cid}' in request.form:
                selected_ids = request.form.getlist(f'cat_types_{cid}')
            else:
                continue
            CategoryRepository.update(cid, {
                **cat,
                'passive_transaction_types_raw': CategoryRepository.serialize_passive_types(selected_ids),
            })
        flash("Passive income settings saved.", "success")

    return redirect(url_for(
        'passive_income.index',
        period=request.form.get('return_period', 'monthly'),
        year=request.form.get('return_year', ''),
        month=request.form.get('return_month', ''),
        filter=request.form.get('return_filter', 'all'),
        start_date=request.form.get('return_start_date', ''),
        end_date=request.form.get('return_end_date', ''),
        q=request.form.get('return_q', ''),
    ))

@passive_income_bp.route('/passive-income')
def index():
    all_txs = TransactionRepository.get_all()
    categories = CategoryRepository.get_all()
    all_assets = AssetRepository.get_all()
    currencies = CurrencyRepository.get_all()
    brokers = BrokerRepository.get_all()
    passive_prefs = UserRepository.get_passive_prefs()

    now_dt = datetime.now(timezone.utc)
    current_year = now_dt.year
    current_month = now_dt.month

    period_type = request.args.get('period', 'monthly')  # monthly, yearly, custom, lifetime
    selected_year = request.args.get('year', type=int) or current_year
    selected_month = request.args.get('month', type=int) or current_month
    income_filter = request.args.get('filter', 'all')  # all, dividends, interest, benefits
    search_query = (request.args.get('q') or '').strip()
    search_low = search_query.lower()

    default_start = (now_dt - timedelta(days=30)).strftime('%Y-%m-%d')
    default_end = now_dt.strftime('%Y-%m-%d')
    start_date_str = request.args.get('start_date', default_start).strip() or default_start
    end_date_str = request.args.get('end_date', default_end).strip() or default_end
    start_dt = parse_iso_date(start_date_str).replace(hour=0, minute=0, second=0, microsecond=0)
    end_dt = parse_iso_date(end_date_str).replace(hour=23, minute=59, second=59, microsecond=999999)

    cat_map = {c['id']: c for c in categories}
    cat_by_name = {c['name']: c for c in categories}
    asset_map = {a['id']: a for a in all_assets}
    assets_count_by_cat = {}
    for a in all_assets:
        cid = a.get('category_id')
        if cid is not None:
            assets_count_by_cat[cid] = assets_count_by_cat.get(cid, 0) + 1

    # Single-batch preload of allowed & active rules across categories (no N+1 SQL queries)
    allowed_with_tx_map = CategoryRepository.batch_allowed_passive_types(categories, include_existing_transactions=True)
    allowed_default_map = CategoryRepository.batch_allowed_passive_types(categories, include_existing_transactions=False)
    active_types_by_cat = {}
    configurable_categories = []
    for cat in categories:
        cid = cat['id']
        default_ids = {item['id'] for item in allowed_default_map.get(cid, [])}
        active_set = CategoryRepository.resolve_passive_types(cat, default_allowed_ids=default_ids)
        active_types_by_cat[cid] = active_set
        if not cat.get('is_bank') or assets_count_by_cat.get(cid, 0) > 0:
            avail = allowed_with_tx_map.get(cid, [])
            if not active_set:
                status = 'IGNORED'
            elif len(active_set) < len(default_ids):
                status = 'PARTIAL'
            else:
                status = 'INCLUDED'
            configurable_categories.append({
                'category': cat,
                'allowed_types': avail,
                'active_types': active_set,
                'status': status,
            })

    ignored_rule_labels = compute_ignored_labels(passive_prefs, configurable_categories)
    category_rate_cache = {}

    # Filter base passive transactions (Investment + Bank/FD PassiveIncomeEntry unified)
    passive_tx_list = []
    years_set = set([current_year])

    for tx in all_txs:
        cat = cat_by_name.get(tx.get('category_name')) or (cat_map.get(tx.get('category_id')) if tx.get('category_id') else None)
        asset = asset_map.get(tx['asset_id'])
        if asset and asset.get('holding_type') == 'bankBalance':
            raw_u = (tx.get('raw_type') or tx.get('type') or '').upper()
            if 'INTEREST' not in raw_u:
                continue
        pre_active = active_types_by_cat.get(cat['id']) if cat else None
        if not is_passive_income_tx(tx, cat, precomputed_active=pre_active):
            continue
        if not is_tx_allowed_by_prefs(tx, asset, cat, passive_prefs):
            continue

        tx_year = tx['date'].year
        tx_month = tx['date'].month
        years_set.add(tx_year)

        grp = income_category_group(tx.get('raw_type'), tx.get('type'))
        if income_filter != 'all' and grp != income_filter:
            continue

        if search_low:
            hay = " ".join([
                tx.get('asset_name') or '',
                tx.get('category_name') or '',
                tx.get('notes') or '',
                tx.get('raw_type') or '',
                tx.get('type') or '',
            ]).lower()
            if search_low not in hay:
                continue

        if tx.get('inr_exchange_rate') is not None:
            rate = tx['inr_exchange_rate']
        elif cat:
            cid = cat['id']
            if cid not in category_rate_cache:
                category_rate_cache[cid] = PortfolioService.current_inr_exchange_rate(cat, currencies)
            rate = category_rate_cache[cid]
        else:
            rate = 1.0
        units = tx.get('units', 0.0)
        price = tx.get('price_per_unit', 0.0)
        raw_amt = (units * price) if (units > 0 and tx.get('type') == 'DIVIDEND') else price
        amt_inr = raw_amt * rate

        passive_tx_list.append({
            'tx': tx,
            'year': tx_year,
            'month': tx_month,
            'group': grp,
            'amount_inr': amt_inr,
            'category': cat,
            'asset': asset,
            'is_banking': False,
        })

    # Include Banking Module PassiveIncomeEntry (Savings Interest + FD Interest only)
    bank_pi_entries = BankingPortfolioIntegration.filter_valid_passive_income(PassiveIncomeEntryRepository.get_all())
    bank_pi_total = 0.0
    for entry in bank_pi_entries:
        c_dt = entry.get('credit_date')
        if not c_dt:
            continue
        years_set.add(c_dt.year)
        if not is_bank_entry_allowed_by_prefs(entry, passive_prefs):
            continue
        if income_filter not in ('all', 'interest'):
            continue

        if search_low:
            hay = " ".join([
                entry.get('bank_name') or '',
                entry.get('linked_fd_name') or '',
                entry.get('income_type') or '',
                entry.get('notes') or '',
            ]).lower()
            if search_low not in hay:
                continue

        amt = float(entry.get('gross_amount') or 0.0)
        bank_pi_total += amt
        is_fd = bool(entry.get('linked_fd_uuid')) or ('FD' in entry.get('income_type', '')) or ('Maturity' in entry.get('income_type', ''))
        cat_label = 'Banking & FDs'
        asset_label = entry.get('linked_fd_name') or entry.get('bank_name') or 'Bank Interest'
        synth_tx = {
            'id': f"bank-{entry['id']}",
            'asset_id': None,
            'asset_name': asset_label,
            'category_name': cat_label,
            'type': 'INTEREST',
            'raw_type': entry.get('income_type') or 'Bank Interest',
            'date': c_dt,
            'notes': entry.get('notes') or (f"TDS ₹{entry.get('tds_amount', 0):.2f}" if entry.get('tds_amount') else ''),
            'broker_name': entry.get('bank_name') or 'Bank',
        }
        passive_tx_list.append({
            'tx': synth_tx,
            'year': c_dt.year,
            'month': c_dt.month,
            'group': 'interest',
            'amount_inr': amt,
            'category': {'name': cat_label},
            'asset': None,
            'is_banking': True,
            'bank_bucket': 'FD Interest' if is_fd else 'Bank Savings Interest',
        })

    passive_tx_list.sort(key=lambda x: x['tx']['date'], reverse=True)

    sorted_years = sorted(list(years_set), reverse=True)
    starting_year = min(years_set) if years_set else current_year

    # Filter by period type
    period_txs = []
    for item in passive_tx_list:
        tx_dt = item['tx']['date']
        if period_type == 'lifetime':
            period_txs.append(item)
        elif period_type == 'yearly':
            if item['year'] == selected_year:
                period_txs.append(item)
        elif period_type == 'custom':
            if start_dt <= tx_dt <= end_dt:
                period_txs.append(item)
        else:  # monthly
            if item['year'] == selected_year and item['month'] == selected_month:
                period_txs.append(item)

    # Compute KPI Metrics
    total_income = sum(item['amount_inr'] for item in period_txs)
    total_count = len(period_txs)
    total_dividends = sum(item['amount_inr'] for item in period_txs if item['group'] == 'dividends')
    total_interest = sum(item['amount_inr'] for item in period_txs if item['group'] == 'interest')
    total_other = sum(item['amount_inr'] for item in period_txs if item['group'] == 'benefits')

    if period_type == 'monthly':
        monthly_avg = total_income
    elif period_type == 'yearly':
        monthly_avg = total_income / 12.0
    elif period_type == 'custom':
        days = max(1.0, float((end_dt - start_dt).days + 1))
        monthly_avg = total_income / max(1.0, days / 30.4375)
    else:
        num_months = max(1.0, float(current_year - starting_year + 1) * 12.0)
        monthly_avg = total_income / num_months

    # Top producing asset
    asset_totals = {}
    for item in period_txs:
        a_name = item['tx'].get('asset_name', 'Unknown Asset')
        asset_totals[a_name] = asset_totals.get(a_name, 0.0) + item['amount_inr']

    top_asset = None
    if asset_totals:
        best_name = max(asset_totals, key=asset_totals.get)
        top_asset = {'name': best_name, 'amount_inr': asset_totals[best_name]}

    # Category Flows Breakdown (for Monthly View)
    cat_flows_map = {}
    for item in period_txs:
        c_name = item['tx'].get('category_name', 'Uncategorized')
        if c_name not in cat_flows_map:
            cat_flows_map[c_name] = {
                'category_name': c_name,
                'total_income': 0.0,
                'count': 0,
                'dividends': 0.0,
                'interest': 0.0,
                'other': 0.0,
                'assets': {}
            }
        cat_flows_map[c_name]['total_income'] += item['amount_inr']
        cat_flows_map[c_name]['count'] += 1
        if item['group'] == 'dividends':
            cat_flows_map[c_name]['dividends'] += item['amount_inr']
        elif item['group'] == 'interest':
            cat_flows_map[c_name]['interest'] += item['amount_inr']
        else:
            cat_flows_map[c_name]['other'] += item['amount_inr']

        a_name = item['tx'].get('asset_name', 'Unknown Asset')
        if a_name not in cat_flows_map[c_name]['assets']:
            cat_flows_map[c_name]['assets'][a_name] = {'name': a_name, 'total_income': 0.0, 'count': 0}
        cat_flows_map[c_name]['assets'][a_name]['total_income'] += item['amount_inr']
        cat_flows_map[c_name]['assets'][a_name]['count'] += 1

    category_flows = []
    for c_name, c_data in cat_flows_map.items():
        sorted_asset_flows = sorted(list(c_data['assets'].values()), key=lambda x: x['total_income'], reverse=True)
        category_flows.append({
            'category_name': c_name,
            'total_income': c_data['total_income'],
            'count': c_data['count'],
            'dividends': c_data['dividends'],
            'interest': c_data['interest'],
            'other': c_data['other'],
            'asset_flows': sorted_asset_flows
        })
    category_flows.sort(key=lambda x: x['total_income'], reverse=True)

    # Interactive Trend Chart Data (Yearly & Lifetime)
    import calendar as _cal
    short_months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
    full_months = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December']
    trend_chart_points = []
    if period_type == 'yearly':
        buckets_m = {m: {'total': 0.0, 'count': 0, 'div': 0.0, 'int': 0.0, 'oth': 0.0} for m in range(1, 13)}
        for item in passive_tx_list:
            if item['year'] == selected_year:
                b = buckets_m[item['month']]
                b['total'] += item['amount_inr']
                b['count'] += 1
                grp = item['group']
                if grp == 'dividends':
                    b['div'] += item['amount_inr']
                elif grp == 'interest':
                    b['int'] += item['amount_inr']
                else:
                    b['oth'] += item['amount_inr']
        for m in range(1, 13):
            b = buckets_m[m]
            trend_chart_points.append({
                'label': short_months[m - 1],
                'full_label': f"{full_months[m - 1]} {selected_year}",
                'amount': round(b['total'], 2),
                'count': b['count'],
                'dividend_amount': round(b['div'], 2),
                'interest_amount': round(b['int'], 2),
                'other_amount': round(b['oth'], 2),
            })
    elif period_type == 'lifetime':
        buckets_y = {}
        for item in passive_tx_list:
            yr = item['year']
            if yr not in buckets_y:
                buckets_y[yr] = {'total': 0.0, 'count': 0, 'div': 0.0, 'int': 0.0, 'oth': 0.0}
            b = buckets_y[yr]
            b['total'] += item['amount_inr']
            b['count'] += 1
            grp = item['group']
            if grp == 'dividends':
                b['div'] += item['amount_inr']
            elif grp == 'interest':
                b['int'] += item['amount_inr']
            else:
                b['oth'] += item['amount_inr']
        for yr in range(starting_year, current_year + 1):
            b = buckets_y.get(yr, {'total': 0.0, 'count': 0, 'div': 0.0, 'int': 0.0, 'oth': 0.0})
            trend_chart_points.append({
                'label': str(yr),
                'full_label': f"Year {yr}",
                'amount': round(b['total'], 2),
                'count': b['count'],
                'dividend_amount': round(b['div'], 2),
                'interest_amount': round(b['int'], 2),
                'other_amount': round(b['oth'], 2),
            })

    # Monthly Calendar Data
    first_wd_mon0, days_in_month = _cal.monthrange(selected_year, selected_month)
    leading_empty_days = (first_wd_mon0 + 1) % 7  # Convert Mon=0..Sun=6 to Sun=0..Sat=6
    total_cal_slots = ((leading_empty_days + days_in_month + 6) // 7) * 7
    calendar_items_by_day = {}
    if period_type == 'monthly':
        for item in period_txs:
            tx = item['tx']
            dt = tx['date']
            day = dt.day
            is_bank = bool(item.get('is_banking'))
            sub_parts = []
            if is_bank:
                sub_parts.append(item.get('bank_bucket') or 'Bank Interest')
            else:
                if tx.get('category_name'):
                    sub_parts.append(tx['category_name'])
                if tx.get('broker_name'):
                    sub_parts.append(tx['broker_name'])
            if tx.get('notes'):
                sub_parts.append(tx['notes'])
            calendar_items_by_day.setdefault(str(day), []).append({
                'title': tx.get('asset_name') or 'Unknown Source',
                'subtitle': ' · '.join(sub_parts) or 'Passive Income',
                'type_badge': tx.get('raw_type') or tx.get('type') or 'INCOME',
                'amount': round(float(item['amount_inr']), 2),
                'tds_amount': round(float(tx.get('tds_amount') or 0.0), 2),
                'is_bank': is_bank,
                'date_label': dt.strftime('%a, %d %b %Y'),
            })
        for dk in calendar_items_by_day:
            calendar_items_by_day[dk].sort(key=lambda x: x['amount'], reverse=True)

    # Prev/Next month coordinates for instant steppers
    prev_m = 12 if selected_month == 1 else selected_month - 1
    prev_m_y = selected_year - 1 if selected_month == 1 else selected_year
    next_m = 1 if selected_month == 12 else selected_month + 1
    next_m_y = selected_year + 1 if selected_month == 12 else selected_year
    calendar_meta = {
        'year': selected_year,
        'month': selected_month,
        'month_name': full_months[selected_month - 1],
        'days_in_month': days_in_month,
        'leading_empty': leading_empty_days,
        'total_slots': total_cal_slots,
        'today_day': now_dt.day if (now_dt.year == selected_year and now_dt.month == selected_month) else None,
        'items_by_day': calendar_items_by_day,
    }

    # Yearly Matrix Grid Data (Selected Year)
    yearly_matrix = []
    year_tx_all = [item for item in passive_tx_list if item['year'] == selected_year]
    cat_year_groups = {}
    for item in year_tx_all:
        c_name = item['tx'].get('category_name', 'Uncategorized')
        if c_name not in cat_year_groups:
            cat_year_groups[c_name] = {'category_name': c_name, 'monthly': {m: 0.0 for m in range(1, 13)}, 'assets': {}}
        m = item['month']
        cat_year_groups[c_name]['monthly'][m] += item['amount_inr']

        a_name = item['tx'].get('asset_name', 'Unknown Asset')
        if a_name not in cat_year_groups[c_name]['assets']:
            cat_year_groups[c_name]['assets'][a_name] = {'name': a_name, 'monthly': {m: 0.0 for m in range(1, 13)}}
        cat_year_groups[c_name]['assets'][a_name]['monthly'][m] += item['amount_inr']

    for c_name, c_data in cat_year_groups.items():
        c_total = sum(c_data['monthly'].values())
        a_rows = []
        for a_name, a_data in c_data['assets'].items():
            a_total = sum(a_data['monthly'].values())
            a_rows.append({'name': a_name, 'monthly': a_data['monthly'], 'total': a_total})
        a_rows.sort(key=lambda x: x['total'], reverse=True)
        yearly_matrix.append({'category_name': c_name, 'monthly': c_data['monthly'], 'total': c_total, 'assets': a_rows})
    yearly_matrix.sort(key=lambda x: x['total'], reverse=True)

    # Lifetime Matrix Grid Data (All Years)
    lifetime_matrix = []
    lifetime_years = sorted(list(years_set))
    cat_life_groups = {}
    for item in passive_tx_list:
        c_name = item['tx'].get('category_name', 'Uncategorized')
        if c_name not in cat_life_groups:
            cat_life_groups[c_name] = {'category_name': c_name, 'yearly': {y: 0.0 for y in lifetime_years}, 'assets': {}}
        y = item['year']
        cat_life_groups[c_name]['yearly'][y] = cat_life_groups[c_name]['yearly'].get(y, 0.0) + item['amount_inr']

        a_name = item['tx'].get('asset_name', 'Unknown Asset')
        if a_name not in cat_life_groups[c_name]['assets']:
            cat_life_groups[c_name]['assets'][a_name] = {'name': a_name, 'yearly': {y: 0.0 for y in lifetime_years}}
        cat_life_groups[c_name]['assets'][a_name]['yearly'][y] = cat_life_groups[c_name]['assets'][a_name]['yearly'].get(y, 0.0) + item['amount_inr']

    for c_name, c_data in cat_life_groups.items():
        c_total = sum(c_data['yearly'].values())
        a_rows = []
        for a_name, a_data in c_data['assets'].items():
            a_total = sum(a_data['yearly'].values())
            a_rows.append({'name': a_name, 'yearly': a_data['yearly'], 'total': a_total})
        a_rows.sort(key=lambda x: x['total'], reverse=True)
        lifetime_matrix.append({'category_name': c_name, 'yearly': c_data['yearly'], 'total': c_total, 'assets': a_rows})
    lifetime_matrix.sort(key=lambda x: x['total'], reverse=True)

    # Consolidated Passive Income Section (6 Unified Buckets + FY Comparison per c4b7a7f)
    buckets = {
        'Bank Savings Interest': 0.0,
        'FD Interest': 0.0,
        'Bond Interest': 0.0,
        'Dividend Income': 0.0,
        'REIT Distributions': 0.0,
        'Other Investment Income': 0.0,
    }
    cur_fy = BankingCalculator.indian_financial_year(now_dt)
    prev_start_yr = (now_dt.year if now_dt.month >= 4 else now_dt.year - 1) - 1
    prev_fy = f"FY {prev_start_yr}-{(prev_start_yr + 1) % 100:02d}"
    q_idx = (now_dt.month - 1) // 3

    con_this_month = 0.0
    con_this_quarter = 0.0
    con_cur_fy = 0.0
    con_prev_fy = 0.0
    con_lifetime = 0.0
    fy_bank_vs_inv = {}

    for item in passive_tx_list:
        dt = item['tx']['date']
        amt = item['amount_inr']
        fy = BankingCalculator.indian_financial_year(dt)
        con_lifetime += amt
        if dt.year == now_dt.year and dt.month == now_dt.month:
            con_this_month += amt
        if dt.year == now_dt.year and ((dt.month - 1) // 3) == q_idx:
            con_this_quarter += amt
        if fy == cur_fy:
            con_cur_fy += amt
        elif fy == prev_fy:
            con_prev_fy += amt

        if fy not in fy_bank_vs_inv:
            fy_bank_vs_inv[fy] = {'bank': 0.0, 'investment': 0.0}

        if item.get('is_banking'):
            b_name = item.get('bank_bucket', 'Bank Savings Interest')
            buckets[b_name] += amt
            fy_bank_vs_inv[fy]['bank'] += amt
        else:
            fy_bank_vs_inv[fy]['investment'] += amt
            c_name_low = (item['tx'].get('category_name') or '').lower()
            a_name_low = (item['tx'].get('asset_name') or '').lower()
            if 'reit' in c_name_low or 'reit' in a_name_low or 'invit' in a_name_low:
                buckets['REIT Distributions'] += amt
            elif item['group'] == 'dividends':
                buckets['Dividend Income'] += amt
            elif 'bond' in c_name_low or 'bond' in a_name_low or 'ncd' in a_name_low:
                buckets['Bond Interest'] += amt
            elif item['group'] == 'interest':
                buckets['FD Interest'] += amt
            else:
                buckets['Other Investment Income'] += amt

    fy_growth_pct = ((con_cur_fy - con_prev_fy) / con_prev_fy * 100.0) if con_prev_fy > 0 else 0.0
    sorted_con_fys = sorted(fy_bank_vs_inv.keys())
    consolidated_income = {
        'this_month': round(con_this_month, 2),
        'this_quarter': round(con_this_quarter, 2),
        'current_fy': round(con_cur_fy, 2),
        'current_fy_label': cur_fy,
        'prev_fy_label': prev_fy,
        'fy_growth_pct': round(fy_growth_pct, 1),
        'lifetime': round(con_lifetime, 2),
        'avg_monthly': round(con_cur_fy / max(1, ((now_dt.month - 4) % 12) + 1), 2),
        'buckets': [
            {'name': k, 'amount': round(v, 2), 'pct': round((v / con_lifetime * 100.0) if con_lifetime > 0 else 0.0, 1)}
            for k, v in buckets.items() if v > 0
        ],
        'fy_labels': sorted_con_fys,
        'fy_bank_vals': [round(fy_bank_vs_inv[k]['bank'], 2) for k in sorted_con_fys],
        'fy_inv_vals': [round(fy_bank_vs_inv[k]['investment'], 2) for k in sorted_con_fys],
    }

    return render_template(
        'passive_income.html',
        categories=categories,
        all_assets=all_assets,
        brokers=brokers,
        period_type=period_type,
        selected_year=selected_year,
        selected_month=selected_month,
        start_date_str=start_date_str,
        end_date_str=end_date_str,
        income_filter=income_filter,
        available_years=sorted_years,
        starting_year=starting_year,
        current_year=current_year,
        total_income=total_income,
        total_count=total_count,
        total_dividends=total_dividends,
        total_interest=total_interest,
        total_other=total_other,
        monthly_avg=monthly_avg,
        top_asset=top_asset,
        category_flows=category_flows,
        yearly_matrix=yearly_matrix,
        lifetime_matrix=lifetime_matrix,
        lifetime_years=lifetime_years,
        period_txs=period_txs,
        consolidated_income=consolidated_income,
        bank_pi_total=round(bank_pi_total, 2),
        passive_prefs=passive_prefs,
        configurable_categories=configurable_categories,
        ignored_rule_labels=ignored_rule_labels,
        search_query=search_query,
        trend_chart_points=trend_chart_points,
        calendar_meta=calendar_meta,
        prev_month=prev_m,
        prev_month_year=prev_m_y,
        next_month=next_m,
        next_month_year=next_m_y,
        view_mode=request.args.get('view', 'breakdown'),
    )
