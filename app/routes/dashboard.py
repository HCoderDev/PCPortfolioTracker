from flask import Blueprint, render_template, request, url_for
from app.repositories.category_repository import CategoryRepository
from app.repositories.asset_repository import AssetRepository
from app.repositories.currency_repository import CurrencyRepository
from app.repositories.transaction_repository import TransactionRepository
from app.repositories.reminder_repository import ReminderRepository
from app.repositories.user_repository import UserRepository
from app.repositories.banking_repository import (
    BankAccountRepository,
    BankTransactionRepository,
    FixedDepositRepository,
    FDInterestRepository,
    CreditCardRepository,
    CreditCardTransactionRepository,
    PassiveIncomeEntryRepository,
    ExpenseEntryRepository,
)
from app.services.portfolio_service import PortfolioService
from app.services.banking_service import BankingCalculator, BankingPortfolioIntegration
from app.services.fi_service import FiService
from app.services.xirr_service import XirrService
from app.utils.date_utils import parse_iso_date
from datetime import datetime, timezone

dashboard_bp = Blueprint('dashboard', __name__)

@dashboard_bp.route('/')
@dashboard_bp.route('/dashboard')
def index():
    categories = CategoryRepository.get_all()
    all_assets = AssetRepository.get_all()
    currencies = CurrencyRepository.get_all()

    display_currency = request.args.get('currency', 'INR')

    total_networth_inr = 0.0
    total_invested_inr = 0.0
    category_allocations = []
    category_cards = []
    all_portfolio_cfs = []
    underperforming_count = 0
    cash_val_inr = 0.0

    for cat in categories:
        cat_assets = [a for a in all_assets if a['category_id'] == cat['id']]
        cat_invested = 0.0
        cat_current_val = 0.0
        cat_val_inr = 0.0
        cat_inv_inr = 0.0
        asset_rows = []

        inr_rate = PortfolioService.current_inr_exchange_rate(cat, currencies)
        is_cash_cat = 'cash' in cat['name'].lower() or 'bank' in cat['name'].lower()

        for asset in cat_assets:
            txs = TransactionRepository.get_by_asset(asset['id'])
            if PortfolioService.is_sold_off(asset, txs):
                continue

            inv_inr = PortfolioService.invested_value_inr(asset, txs, inr_rate)
            val_inr = PortfolioService.current_value_inr(asset, txs, inr_rate)
            inv_native = PortfolioService.invested_value(asset, txs)
            val_native = PortfolioService.current_value(asset, txs)

            cat_invested += inv_native
            cat_current_val += val_native
            cat_val_inr += val_inr
            cat_inv_inr += inv_inr

            gain_loss_inr = val_inr - inv_inr
            gain_loss_pct = ((val_inr - inv_inr) / inv_inr * 100.0) if inv_inr > 0 else 0.0

            if gain_loss_pct < -10.0:
                underperforming_count += 1

            asset_rows.append({
                'asset': asset,
                'value': val_inr,
                'invested': inv_inr,
                'value_native': val_native,
                'invested_native': inv_native,
                'gain_loss': gain_loss_inr,
                'gain_loss_pct': gain_loss_pct
            })

            # Collect cash flows for XIRR computation
            cfs = PortfolioService.cash_flows_inr(asset, txs, inr_rate)
            all_portfolio_cfs.extend(cfs)

        total_networth_inr += cat_val_inr
        total_invested_inr += cat_inv_inr

        if is_cash_cat:
            cash_val_inr += cat_val_inr

        if cat_val_inr > 0:
            category_allocations.append({
                'label': cat['name'],
                'value': cat_val_inr
            })

        cat_gain_loss_inr = cat_val_inr - cat_inv_inr
        cat_gain_loss_pct = (cat_gain_loss_inr / cat_inv_inr * 100.0) if cat_inv_inr > 0 else 0.0

        cat_bank_rows = []
        if cat.get('is_bank'):
            rollup = BankingPortfolioIntegration.account_rollup_map()
            linked_accs = [a for a in BankAccountRepository.get_all(include_archived=False) if a.get('category_id') == cat['id']]
            for b_acc in linked_accs:
                m = rollup.get(b_acc['id'], {'balance': 0.0, 'fd_principal': 0.0, 'fd_value': 0.0, 'cc_outstanding': 0.0, 'total_value': 0.0})
                b_inv = (m['balance'] + m['fd_principal']) * inr_rate
                b_val = m['total_value'] * inr_rate
                cat_invested += (m['balance'] + m['fd_principal'])
                cat_current_val += m['total_value']
                cat_inv_inr += b_inv
                cat_val_inr += b_val
                total_invested_inr += b_inv
                total_networth_inr += b_val
                cat_bank_rows.append({'account': b_acc, 'metrics': m, 'value_inr': b_val})

            # Refresh allocation slice and gain/loss after banking items
            if cat_val_inr > 0:
                existing_slice = next((s for s in category_allocations if s['label'] == cat['name']), None)
                if existing_slice:
                    existing_slice['value'] = cat_val_inr
                else:
                    category_allocations.append({'label': cat['name'], 'value': cat_val_inr})
            cat_gain_loss_inr = cat_val_inr - cat_inv_inr
            cat_gain_loss_pct = (cat_gain_loss_inr / cat_inv_inr * 100.0) if cat_inv_inr > 0 else 0.0

        category_cards.append({
            'category': cat,
            'invested': cat_inv_inr,
            'current_value': cat_val_inr,
            'invested_native': cat_invested,
            'current_value_native': cat_current_val,
            'cat_val_inr': cat_val_inr,
            'cat_inv_inr': cat_inv_inr,
            'gain_loss': cat_gain_loss_inr,
            'gain_loss_pct': cat_gain_loss_pct,
            'assets': asset_rows,
            'bank_rows': cat_bank_rows,
        })

    # Include standalone (unlinked) bank accounts, standalone FDs, and subtract standalone credit card dues (c4b7a7f)
    all_active_accs = BankAccountRepository.get_all(include_archived=False)
    rollup_map = BankingPortfolioIntegration.account_rollup_map()
    standalone_bank_bal = 0.0
    for b_acc in all_active_accs:
        if not b_acc.get('category_id'):
            standalone_bank_bal += rollup_map.get(b_acc['id'], {}).get('balance', 0.0)

    all_fds = FixedDepositRepository.get_all()
    standalone_fd_val = 0.0
    standalone_fd_prin = 0.0
    linked_acc_ids = {a['id'] for a in all_active_accs if a.get('category_id')}
    for f in all_fds:
        if f['status'] in ('Active', 'Awaiting Instructions') and f.get('bank_account_id') not in linked_acc_ids:
            ints = FDInterestRepository.get_by_fd(f['id'])
            standalone_fd_val += BankingCalculator.current_fd_value(f, ints)
            standalone_fd_prin += float(f['principal_amount'] or 0.0)

    standalone_cc_out = 0.0
    for c in CreditCardRepository.get_all():
        if c['status'] != 'Closed' and c.get('bank_account_id') not in linked_acc_ids:
            standalone_cc_out += BankingCalculator.credit_card_outstanding(c, CreditCardTransactionRepository.get_by_card(c['id']))

    if standalone_bank_bal > 0:
        category_allocations.append({'label': 'Bank Balances', 'value': standalone_bank_bal})
    if standalone_fd_val > 0:
        category_allocations.append({'label': 'Fixed Deposits', 'value': standalone_fd_val})

    total_invested_inr += standalone_bank_bal + standalone_fd_prin
    total_networth_inr += standalone_bank_bal + standalone_fd_val - standalone_cc_out

    # Banking module summary card metrics
    banking_totals = BankingPortfolioIntegration.total_banking_assets_inr()
    now_dt = datetime.now(timezone.utc)
    cur_fy = BankingCalculator.indian_financial_year(now_dt)
    valid_pi_entries = BankingPortfolioIntegration.filter_valid_passive_income(PassiveIncomeEntryRepository.get_all())
    fy_interest = sum(float(p['gross_amount'] or 0.0) for p in valid_pi_entries if p['financial_year'] == cur_fy)
    month_spend = sum(
        float(e['amount'] or 0.0)
        for e in ExpenseEntryRepository.get_all()
        if e.get('expense_date') and e['expense_date'].year == now_dt.year and e['expense_date'].month == now_dt.month
    )
    fd_action_count = sum(1 for f in all_fds if BankingCalculator.urgency_status(f, now_dt)['key'] == 'actionRequired')
    fd_maturing_30d = sum(1 for f in all_fds if (BankingCalculator.urgency_status(f, now_dt)['days_remaining'] is not None and 0 <= BankingCalculator.urgency_status(f, now_dt)['days_remaining'] <= 30))

    banking_summary = {
        'net_banking_inr': banking_totals['net_banking_inr'],
        'total_bank_balance': banking_totals['total_bank_balance'],
        'total_fd_value': banking_totals['total_fd_value'],
        'total_cc_outstanding': banking_totals['total_cc_outstanding'],
        'fy_interest': round(fy_interest, 2),
        'this_month_spend': round(month_spend, 2),
        'action_count': fd_action_count,
        'maturing_30d_count': fd_maturing_30d,
    }

    # Portfolio Allocation Percentages
    for card in category_cards:
        card['allocation_pct'] = (card['cat_val_inr'] / total_networth_inr * 100.0) if total_networth_inr > 0 else 0.0

    total_gain_loss_inr = total_networth_inr - total_invested_inr
    total_gain_loss_pct = (total_gain_loss_inr / total_invested_inr * 100.0) if total_invested_inr > 0 else 0.0

    # Calculate overall portfolio XIRR
    portfolio_xirr = XirrService.calculate_xirr(all_portfolio_cfs) if all_portfolio_cfs else None

    # Allocation Drift Detection (> +-5% deviation from target allocation)
    targets_sum = sum(c['target_allocation'] for c in categories)
    drifted_categories = []
    if abs(targets_sum - 100.0) < 0.1 and total_networth_inr > 0:
        for card in category_cards:
            cat = card['category']
            actual_pct = card['allocation_pct']
            target_pct = cat['target_allocation']
            drift = actual_pct - target_pct
            if abs(drift) > 5.0:
                drifted_categories.append({
                    'name': cat['name'],
                    'actual_pct': actual_pct,
                    'target_pct': target_pct,
                    'drift': drift
                })

    # Generate Attention Items
    attention_items = []
    if drifted_categories:
        drift_desc = ", ".join([f"{d['name']} ({d['actual_pct']:.1f}% vs target {d['target_pct']:.1f}%)" for d in drifted_categories])
        attention_items.append({
            'type': 'warning',
            'icon': 'fa-triangle-exclamation',
            'title': 'Allocation Drift Detected',
            'description': f'Asset allocations drifted by > ±5% in: {drift_desc}.',
            'link': url_for('rebalancer.index'),
            'link_text': 'Rebalance Portfolio'
        })

    if underperforming_count > 0:
        attention_items.append({
            'type': 'danger',
            'icon': 'fa-arrow-trend-down',
            'title': 'Holdings Down > 10%',
            'description': f'{underperforming_count} active holding{"s are" if underperforming_count > 1 else " is"} currently down more than 10% from cost basis.',
            'link': url_for('assets.list_assets'),
            'link_text': 'View Assets'
        })

    # Check for pending reminders
    reminders = ReminderRepository.get_all()
    pending_reminders = [r for r in reminders if not r['is_completed']]
    if pending_reminders:
        first_rem = pending_reminders[0]
        rem_title = first_rem['title'] or "Upcoming Reminder"
        asset_str = f" for {first_rem['asset_name']}" if first_rem.get('asset_name') else ""
        attention_items.append({
            'type': 'info',
            'icon': 'fa-bell',
            'title': 'Upcoming Reminder',
            'description': f'{rem_title}{asset_str} (Total {len(pending_reminders)} pending)',
            'link': url_for('reminders.index'),
            'link_text': 'View Reminders'
        })

    # High concentration alert
    for card in category_cards:
        if card['allocation_pct'] > 45.0:
            attention_items.append({
                'type': 'info',
                'icon': 'fa-chart-pie',
                'title': 'High Category Concentration',
                'description': f'Portfolio is heavily concentrated in {card["category"]["name"]} ({card["allocation_pct"]:.1f}% of total).',
                'link': url_for('rebalancer.index'),
                'link_text': 'Check Target Allocation'
            })
            break

    # FI Progress Summary
    user = UserRepository.get_user() or {}
    birth_date_str = user.get('birth_date') or "1996-01-01"
    birth_date = parse_iso_date(birth_date_str) if birth_date_str else datetime(1996, 1, 1, tzinfo=timezone.utc)

    fi_result = FiService.project_fi(
        current_net_worth=total_networth_inr,
        target_goal=user.get('target_goal') if user.get('target_goal') is not None else FiService.DEFAULT_TARGET_GOAL,
        birth_date=birth_date,
        monthly_sip=user.get('monthly_sip') if user.get('monthly_sip') is not None else FiService.DEFAULT_MONTHLY_SIP,
        return_rate=user.get('return_rate') if user.get('return_rate') is not None else FiService.DEFAULT_RETURN_RATE,
        inflation_rate=user.get('inflation_rate') if user.get('inflation_rate') is not None else FiService.DEFAULT_INFLATION_RATE,
        safe_withdrawal_rate=user.get('swr') if user.get('swr') is not None else FiService.DEFAULT_SWR
    )

    return render_template(
        'dashboard.html',
        total_networth_inr=total_networth_inr,
        total_invested_inr=total_invested_inr,
        total_gain_loss_inr=total_gain_loss_inr,
        total_gain_loss_pct=total_gain_loss_pct,
        portfolio_xirr=portfolio_xirr,
        category_allocations=category_allocations,
        category_cards=category_cards,
        drifted_categories=drifted_categories,
        attention_items=attention_items,
        fi_result=fi_result,
        display_currency=display_currency,
        total_categories=len(categories),
        total_assets=len([a for a in all_assets if not PortfolioService.is_sold_off(a, TransactionRepository.get_by_asset(a['id']))]),
        banking_summary=banking_summary,
    )

