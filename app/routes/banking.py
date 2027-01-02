from datetime import datetime, timezone, timedelta
from flask import Blueprint, render_template, request, redirect, url_for, flash, jsonify, Response
from app.repositories.banking_repository import (
    BankAccountRepository,
    BankTransactionRepository,
    FixedDepositRepository,
    FDInterestRepository,
    FDRenewalHistoryRepository,
    PassiveIncomeEntryRepository,
    CreditCardRepository,
    CreditCardTransactionRepository,
    ExpenseCategoryRepository,
    ExpenseEntryRepository,
    DEFAULT_EXPENSE_CATEGORIES,
)
from app.repositories.category_repository import CategoryRepository
from app.services.banking_service import (
    BankingCalculator,
    BankingService,
    BankingPortfolioIntegration,
    BankingValidationError,
    BANK_ALL_CREDIT_TYPES,
    BANK_ALL_DEBIT_TYPES,
    EXPENSE_LINKABLE_BANK_TYPES,
    BANK_DEFAULT_DEBIT_TYPES,
    manual_bank_credit_types,
    manual_bank_debit_types,
    run_banking_diagnostics,
)
from app.services.cmp_service import run_cmp_diagnostics
from app.utils.date_utils import parse_iso_date

banking_bp = Blueprint('banking', __name__)


def _parse_date(val: str, default=None) -> datetime:
    if not val or not val.strip():
        return default or datetime.now(timezone.utc)
    return parse_iso_date(val.strip())


def _due_fd_payouts(fds, today=None):
    due = []
    for fd in fds:
        if fd['status'] not in ('Active', 'Awaiting Instructions'):
            continue
        ints = FDInterestRepository.get_by_fd(fd['id'])
        sched = BankingCalculator.periodic_payout_schedule(fd, ints, today=today)
        for item in sched:
            if item['is_due']:
                due.append({'fd': fd, 'payout': item})
    return due


@banking_bp.context_processor
def inject_banking_badge():
    try:
        fds = FixedDepositRepository.get_all()
        today = datetime.now(timezone.utc)
        awaiting = sum(
            1 for f in fds
            if BankingCalculator.urgency_status(f, today)['key'] == 'actionRequired'
        )
        due_cnt = len(_due_fd_payouts(fds, today))
        return {'banking_action_badge': awaiting + due_cnt}
    except Exception:
        return {'banking_action_badge': 0}


# ==================== OVERVIEW DASHBOARD ====================

@banking_bp.route('/banking')
def dashboard():
    accounts = BankAccountRepository.get_all(include_archived=False)
    fds = FixedDepositRepository.get_all()
    cards = CreditCardRepository.get_all()
    pi_entries = BankingPortfolioIntegration.filter_valid_passive_income(PassiveIncomeEntryRepository.get_all())
    expenses = ExpenseEntryRepository.get_all()
    exp_cats = ExpenseCategoryRepository.get_all()

    today = datetime.now(timezone.utc)
    current_fy = BankingCalculator.indian_financial_year(today)
    rollup = BankingPortfolioIntegration.account_rollup_map()

    total_bank_bal = sum(rollup[a['id']]['balance'] for a in accounts)
    active_fds = [f for f in fds if f['status'] in ('Active', 'Awaiting Instructions')]
    total_fd_principal = sum(float(f['principal_amount'] or 0.0) for f in active_fds)

    total_fd_val = 0.0
    total_expected_fd_int = 0.0
    action_required_fds = []
    maturing_30d = []
    for f in active_fds:
        ints = FDInterestRepository.get_by_fd(f['id'])
        val = BankingCalculator.current_fd_value(f, ints)
        total_fd_val += val
        exp_mat = BankingCalculator.effective_expected_maturity(f)
        total_expected_fd_int += max(0.0, exp_mat - float(f['principal_amount'] or 0.0))
        urg = BankingCalculator.urgency_status(f, today)
        if urg['key'] == 'actionRequired':
            action_required_fds.append({'fd': f, 'urgency': urg, 'current_value': val})
        elif urg['days_remaining'] is not None and 0 <= urg['days_remaining'] <= 30:
            maturing_30d.append({'fd': f, 'urgency': urg, 'current_value': val})

    due_payouts = _due_fd_payouts(active_fds, today)
    fy_interest = sum(float(p['gross_amount'] or 0.0) for p in pi_entries if p['financial_year'] == current_fy)
    lifetime_interest = sum(float(p['gross_amount'] or 0.0) for p in pi_entries)

    total_cc_outstanding = 0.0
    for c in cards:
        if c['status'] != 'Closed':
            total_cc_outstanding += BankingCalculator.credit_card_outstanding(c, CreditCardTransactionRepository.get_by_card(c['id']))

    this_month_spend = sum(
        float(e['amount'] or 0.0)
        for e in expenses
        if e.get('expense_date') and e['expense_date'].year == today.year and e['expense_date'].month == today.month
    )

    # Chart 1: Bank-wise Balance Distribution
    bank_bal_map = {}
    for a in accounts:
        b = 'Cash in Hand' if a['is_cash_in_hand'] else a['bank_name']
        bank_bal_map[b] = bank_bal_map.get(b, 0.0) + rollup[a['id']]['balance']

    # Chart 2: Bank-wise FD Distribution
    bank_fd_map = {}
    for f in active_fds:
        b = f.get('bank_name') or 'Other'
        ints = FDInterestRepository.get_by_fd(f['id'])
        bank_fd_map[b] = bank_fd_map.get(b, 0.0) + BankingCalculator.current_fd_value(f, ints)

    # Chart 3: Monthly Interest Income (Current FY Apr..Mar)
    fy_months = ['Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec', 'Jan', 'Feb', 'Mar']
    fy_month_nums = [4, 5, 6, 7, 8, 9, 10, 11, 12, 1, 2, 3]
    monthly_int_vals = []
    for m_num in fy_month_nums:
        val = sum(
            float(p['gross_amount'] or 0.0)
            for p in pi_entries
            if p['financial_year'] == current_fy and p.get('credit_date') and p['credit_date'].month == m_num
        )
        monthly_int_vals.append(round(val, 2))

    # Chart 4: FY-wise Interest Income
    fy_totals = {}
    for p in pi_entries:
        fy = p.get('financial_year') or 'Unknown'
        fy_totals[fy] = fy_totals.get(fy, 0.0) + float(p['gross_amount'] or 0.0)
    sorted_fys = sorted(fy_totals.keys())

    # Chart 5: Upcoming FD Maturity Timeline
    upcoming_timeline = [
        {
            'label': f['fd_name'][:18],
            'amount': round(BankingCalculator.effective_expected_maturity(f), 2),
            'date': f['maturity_date'].strftime('%d-%m-%Y'),
        }
        for f in sorted(
            [f for f in active_fds if f.get('maturity_date')],
            key=lambda x: x['maturity_date'],
        )[:8]
    ]

    bank_categories = [c for c in CategoryRepository.get_all() if c.get('is_bank')]

    return render_template(
        'banking/dashboard.html',
        accounts=accounts,
        active_fds=active_fds,
        cards=cards,
        exp_cats=exp_cats,
        bank_categories=bank_categories,
        rollup=rollup,
        current_fy=current_fy,
        total_bank_bal=total_bank_bal,
        total_fd_principal=total_fd_principal,
        total_fd_val=total_fd_val,
        total_expected_fd_int=total_expected_fd_int,
        fy_interest=fy_interest,
        lifetime_interest=lifetime_interest,
        total_cc_outstanding=total_cc_outstanding,
        this_month_spend=this_month_spend,
        action_required_fds=action_required_fds,
        maturing_30d=maturing_30d,
        due_payouts=due_payouts,
        bank_bal_labels=list(bank_bal_map.keys()),
        bank_bal_values=[round(v, 2) for v in bank_bal_map.values()],
        bank_fd_labels=list(bank_fd_map.keys()),
        bank_fd_values=[round(v, 2) for v in bank_fd_map.values()],
        fy_months=fy_months,
        monthly_int_vals=monthly_int_vals,
        fy_labels=sorted_fys,
        fy_values=[round(fy_totals[k], 2) for k in sorted_fys],
        upcoming_timeline=upcoming_timeline,
    )


# ==================== BANK ACCOUNTS ====================

@banking_bp.route('/banking/accounts')
def accounts_list():
    status_filter = request.args.get('status', 'active')
    q = request.args.get('q', '').strip().lower()
    all_accs = BankAccountRepository.get_all(include_archived=True)
    rollup = BankingPortfolioIntegration.account_rollup_map()
    exp_cats = ExpenseCategoryRepository.get_all()
    bank_categories = [c for c in CategoryRepository.get_all() if c.get('is_bank')]

    filtered = []
    for a in all_accs:
        if status_filter == 'active' and a['status'] == 'Archived':
            continue
        if status_filter == 'archived' and a['status'] != 'Archived':
            continue
        if q and q not in a['display_title'].lower() and q not in (a['account_number'] or '').lower():
            continue
        a_copy = dict(a)
        a_copy['metrics'] = rollup.get(a['id'], {'balance': 0.0, 'active_fd_count': 0, 'fd_value': 0.0, 'cc_count': 0, 'cc_outstanding': 0.0})
        filtered.append(a_copy)

    return render_template(
        'banking/accounts.html',
        accounts=filtered,
        all_active_accounts=[a for a in all_accs if a['status'] != 'Archived'],
        status_filter=status_filter,
        search_q=request.args.get('q', '').strip(),
        exp_cats=exp_cats,
        bank_categories=bank_categories,
    )


@banking_bp.route('/banking/accounts/create', methods=['POST'])
def create_account():
    try:
        is_cash = request.form.get('account_type') == 'Cash in Hand' or bool(request.form.get('is_cash_in_hand'))
        cat_raw = request.form.get('category_id', '').strip()
        acc_id = BankingService.create_bank_account({
            'bank_name': 'Cash' if is_cash else request.form.get('bank_name', '').strip(),
            'nickname': 'Cash in Hand' if is_cash else request.form.get('nickname', 'Primary').strip(),
            'account_type': 'Cash in Hand' if is_cash else request.form.get('account_type', 'Savings'),
            'is_cash_in_hand': is_cash,
            'account_number': request.form.get('account_number', '').strip(),
            'ifsc': request.form.get('ifsc', '').strip().upper(),
            'branch': request.form.get('branch', '').strip(),
            'account_holder': request.form.get('account_holder', '').strip(),
            'opening_balance': float(request.form.get('opening_balance') or 0.0),
            'opening_balance_date': _parse_date(request.form.get('opening_balance_date', '')),
            'interest_rate': float(request.form.get('interest_rate') or 0.0),
            'interest_calculation_frequency': request.form.get('interest_calculation_frequency', 'Quarterly'),
            'interest_credit_frequency': request.form.get('interest_credit_frequency', 'Quarterly'),
            'category_id': int(cat_raw) if cat_raw else None,
            'notes': request.form.get('notes', '').strip(),
        })
        flash("Bank account created.", "success")
        return redirect(request.form.get('redirect_to') or url_for('banking.account_detail', acc_id=acc_id))
    except Exception as e:
        flash(f"Failed to create account: {e}", "danger")
        return redirect(request.referrer or url_for('banking.accounts_list'))


@banking_bp.route('/banking/accounts/<int:acc_id>/edit', methods=['POST'])
def edit_account(acc_id: int):
    acc = BankAccountRepository.get_by_id(acc_id)
    if not acc:
        flash("Account not found.", "danger")
        return redirect(url_for('banking.accounts_list'))
    cat_raw = request.form.get('category_id', '').strip()
    BankAccountRepository.update(acc_id, {
        'bank_name': acc['bank_name'] if acc['is_cash_in_hand'] else request.form.get('bank_name', acc['bank_name']).strip(),
        'nickname': acc['nickname'] if acc['is_cash_in_hand'] else request.form.get('nickname', acc['nickname']).strip(),
        'account_type': acc['account_type'] if acc['is_cash_in_hand'] else request.form.get('account_type', acc['account_type']),
        'is_cash_in_hand': acc['is_cash_in_hand'],
        'account_number': request.form.get('account_number', '').strip(),
        'ifsc': request.form.get('ifsc', '').strip().upper(),
        'branch': request.form.get('branch', '').strip(),
        'account_holder': request.form.get('account_holder', '').strip(),
        'opening_balance': float(request.form.get('opening_balance') if request.form.get('opening_balance') not in (None, '') else acc['opening_balance']),
        'interest_rate': float(request.form.get('interest_rate') or 0.0),
        'interest_calculation_frequency': request.form.get('interest_calculation_frequency', acc['interest_calculation_frequency']),
        'interest_credit_frequency': request.form.get('interest_credit_frequency', acc['interest_credit_frequency']),
        'category_id': int(cat_raw) if cat_raw else None,
        'status': request.form.get('status', acc['status']),
        'notes': request.form.get('notes', '').strip(),
    })
    flash("Account updated.", "success")
    return redirect(request.referrer or url_for('banking.account_detail', acc_id=acc_id))


@banking_bp.route('/banking/accounts/link-category', methods=['POST'])
def link_accounts_to_category():
    cat_id = int(request.form.get('category_id'))
    acc_ids = request.form.getlist('account_ids')
    if not acc_ids:
        # Link all standalone unlinked active accounts
        for a in BankAccountRepository.get_all(include_archived=False):
            if not a.get('category_id'):
                BankAccountRepository.link_to_category(a['id'], cat_id)
    else:
        for aid in acc_ids:
            BankAccountRepository.link_to_category(int(aid), cat_id)
    flash("Bank accounts linked to category.", "success")
    return redirect(request.referrer or url_for('categories.category_detail', cat_id=cat_id))


@banking_bp.route('/banking/accounts/<int:acc_id>')
def account_detail(acc_id: int):
    acc = BankAccountRepository.get_by_id(acc_id)
    if not acc:
        flash("Bank account not found.", "danger")
        return redirect(url_for('banking.accounts_list'))

    tx_type_filter = request.args.get('tx_type', 'all')
    txs = BankTransactionRepository.get_by_account(acc_id)
    balance = BankingCalculator.account_balance(acc, txs)
    history = BankingCalculator.balance_history(acc, txs)

    pi_by_tx = {e['linked_bank_tx_uuid']: e for e in PassiveIncomeEntryRepository.get_all() if e.get('linked_bank_tx_uuid')}
    fd_int_by_tx = {fi['linked_bank_tx_uuid']: fi for f in FixedDepositRepository.get_by_account(acc_id) for fi in FDInterestRepository.get_by_fd(f['id']) if fi.get('linked_bank_tx_uuid')}
    exp_uuids = {e['uuid']: e for e in ExpenseEntryRepository.get_all() if e.get('uuid')}
    is_cash_acc = bool(acc.get('is_cash_in_hand') or acc.get('account_type') == 'Cash in Hand')

    all_accs_with_archived = BankAccountRepository.get_all(include_archived=True)
    acc_uuid_map = {a['uuid']: a for a in all_accs_with_archived if a.get('uuid')}

    filtered_txs = []
    for t in txs:
        if tx_type_filter != 'all' and t['transaction_type'] != tx_type_filter:
            continue
        pi_e = pi_by_tx.get(t['uuid'])
        fi_e = fd_int_by_tx.get(t['uuid'])
        exp_e = exp_uuids.get(t.get('linked_expense_uuid'))
        t['gross_amount'] = float(pi_e['gross_amount']) if pi_e else (float(fi_e['gross_interest']) if fi_e else float(t['amount']))
        t['tds_amount'] = float(pi_e['tds_amount']) if pi_e else (float(fi_e['tds_amount']) if fi_e else 0.0)
        t['is_marked_as_expense'] = bool(exp_e)
        t['expense_category_id'] = exp_e.get('expense_category_id') if exp_e else None
        t['expense_merchant'] = exp_e.get('merchant', '') if exp_e else ''
        t['is_type_locked'] = bool(
            fi_e
            or t.get('linked_fd_uuid')
            or t.get('linked_credit_card_tx_uuid')
            or t.get('transaction_type') in ('Opening Balance', 'FD Renewal')
        )
        t['is_paired_transfer'] = bool(t.get('transfer_group_uuid'))
        t['is_transfer_type'] = bool(t.get('transaction_type') in ('Bank Transfer Out', 'Bank Transfer In'))
        cp_acc = acc_uuid_map.get(t.get('counterparty_account_uuid'))
        t['counterparty_account_id'] = cp_acc['id'] if cp_acc else None
        t['counterparty_account_title'] = cp_acc['display_title'] if cp_acc else ''
        t['is_valid_passive_badge'] = bool((not is_cash_acc) and t.get('transaction_type') in ('Interest Credit', 'FD Interest Payout'))
        t['is_salary_credit'] = BankingService.is_salary_credit(t)
        t['can_toggle_salary_status'] = BankingService.can_toggle_salary_status(t)
        filtered_txs.append(t)

    fds = FixedDepositRepository.get_by_account(acc_id)
    fd_rows = []
    for f in fds:
        ints = FDInterestRepository.get_by_fd(f['id'])
        fd_rows.append({
            'fd': f,
            'current_value': BankingCalculator.current_fd_value(f, ints),
            'accrued_interest': BankingCalculator.accrued_interest(f, ints),
            'urgency': BankingCalculator.urgency_status(f),
        })

    cards = CreditCardRepository.get_by_account(acc_id)
    card_rows = []
    for c in cards:
        c_txs = CreditCardTransactionRepository.get_by_card(c['id'])
        card_rows.append({'card': c, 'metrics': BankingCalculator.credit_card_metrics(c, c_txs)})

    exp_cats = ExpenseCategoryRepository.get_all()
    all_active_accs = BankAccountRepository.get_all(include_archived=False)
    bank_categories = [c for c in CategoryRepository.get_all() if c.get('is_bank')]

    return render_template(
        'banking/account_detail.html',
        account=acc,
        balance=balance,
        history=history,
        transactions=filtered_txs,
        tx_type_filter=tx_type_filter,
        fd_rows=fd_rows,
        card_rows=card_rows,
        exp_cats=exp_cats,
        all_active_accounts=all_active_accs,
        all_accounts=all_accs_with_archived,
        bank_categories=bank_categories,
        credit_types=manual_bank_credit_types(is_cash_acc),
        debit_types=manual_bank_debit_types(is_cash_acc),
        all_credit_types=BANK_ALL_CREDIT_TYPES,
        all_debit_types=BANK_ALL_DEBIT_TYPES,
        expense_linkable_types=sorted(EXPENSE_LINKABLE_BANK_TYPES),
        default_debit_types=sorted(BANK_DEFAULT_DEBIT_TYPES),
    )


@banking_bp.route('/banking/accounts/<int:acc_id>/archive', methods=['POST'])
def toggle_archive_account(acc_id: int):
    acc = BankAccountRepository.get_by_id(acc_id)
    if acc:
        new_status = 'Active' if acc['status'] == 'Archived' else 'Archived'
        BankAccountRepository.set_status(acc_id, new_status)
        flash(f"Account set to {new_status}.", "info")
    return redirect(request.referrer or url_for('banking.accounts_list'))


@banking_bp.route('/banking/accounts/<int:acc_id>/delete', methods=['POST'])
def delete_account(acc_id: int):
    BankAccountRepository.delete(acc_id)
    flash("Bank account deleted.", "info")
    return redirect(url_for('banking.accounts_list'))


@banking_bp.route('/banking/accounts/<int:acc_id>/transaction', methods=['POST'])
def add_account_transaction(acc_id: int):
    try:
        tx_type = request.form.get('transaction_type', 'Deposit')
        amt = float(request.form.get('amount') or 0.0)
        tx_dt = _parse_date(request.form.get('transaction_date', ''))
        desc = request.form.get('description', '').strip()
        notes = request.form.get('notes', '').strip()
        ref = request.form.get('reference_number', '').strip()
        exp_cat_raw = request.form.get('expense_category_id', '').strip()

        if tx_type in ('Withdrawal', 'ATM / Branch Cash Withdrawal') and bool(request.form.get('move_to_cash')):
            BankingService.withdraw_cash_to_hand(
                acc_id, amt, tx_dt,
                description=desc or tx_type,
                notes=notes,
            )
            flash("Cash withdrawn to Cash in Hand.", "success")
        elif tx_type == 'Interest Credit':
            acc = BankAccountRepository.get_by_id(acc_id)
            if acc and (acc.get('is_cash_in_hand') or acc.get('account_type') == 'Cash in Hand'):
                BankingService.record_bank_transaction(
                    account_id=acc_id, tx_type=tx_type, amount=amt, tx_date=tx_dt,
                    description=desc, notes=notes, reference_number=ref,
                )
                flash("Bank transaction recorded.", "success")
            else:
                tds = float(request.form.get('tds_amount') or 0.0)
                BankingService.record_savings_interest(
                    acc_id, amt, tds, tx_dt, notes=notes, ref=ref
                )
                flash("Interest credit recorded and added to Passive Income." if tds <= 0 else "Interest credit and TDS recorded.", "success")
        else:
            BankingService.record_bank_transaction(
                account_id=acc_id,
                tx_type=tx_type,
                amount=amt,
                tx_date=tx_dt,
                description=desc,
                entry_side=request.form.get('entry_side') or None,
                notes=notes,
                reference_number=ref,
                link_as_expense=bool(request.form.get('link_as_expense')),
                expense_category_id=int(exp_cat_raw) if exp_cat_raw else None,
                merchant=request.form.get('merchant', '').strip(),
            )
            flash("Bank transaction recorded.", "success")
    except Exception as e:
        flash(f"Error: {e}", "danger")
    next_url = request.form.get('next', '').strip()
    if next_url and next_url.startswith('/'):
        return redirect(next_url)
    return redirect(request.referrer or url_for('banking.account_detail', acc_id=acc_id))


@banking_bp.route('/banking/accounts/<int:acc_id>/interest', methods=['POST'])
def add_savings_interest(acc_id: int):
    try:
        gross = float(request.form.get('gross_interest') or 0.0)
        tds = float(request.form.get('tds_amount') or 0.0)
        dt = _parse_date(request.form.get('credit_date', ''))
        BankingService.record_savings_interest(acc_id, gross, tds, dt, notes=request.form.get('notes', ''), ref=request.form.get('reference_number', ''))
        flash("Savings interest recorded and added to Passive Income.", "success")
    except Exception as e:
        flash(f"Error: {e}", "danger")
    return redirect(request.referrer or url_for('banking.account_detail', acc_id=acc_id))


@banking_bp.route('/banking/transfer', methods=['POST'])
def transfer():
    try:
        src = int(request.form.get('source_account_id'))
        dst = int(request.form.get('destination_account_id'))
        amt = float(request.form.get('amount') or 0.0)
        dt = _parse_date(request.form.get('transaction_date', ''))
        BankingService.transfer_between_accounts(
            src, dst, amt, dt,
            description=request.form.get('description', ''),
            notes=request.form.get('notes', ''),
            ref=request.form.get('reference_number', ''),
        )
        flash("Account transfer completed (net-worth neutral).", "success")
    except Exception as e:
        flash(f"Transfer failed: {e}", "danger")
    return redirect(request.referrer or url_for('banking.accounts_list'))


@banking_bp.route('/banking/withdraw-cash', methods=['POST'])
def withdraw_cash():
    try:
        src = int(request.form.get('source_account_id'))
        amt = float(request.form.get('amount') or 0.0)
        dt = _parse_date(request.form.get('transaction_date', ''))
        BankingService.withdraw_cash_to_hand(
            src, amt, dt,
            description=request.form.get('description', '').strip(),
            notes=request.form.get('notes', '').strip(),
        )
        flash("Cash withdrawn to Cash in Hand.", "success")
    except Exception as e:
        flash(f"Error: {e}", "danger")
    next_url = request.form.get('next', '').strip()
    if next_url and next_url.startswith('/'):
        return redirect(next_url)
    return redirect(request.referrer or url_for('banking.accounts_list'))


@banking_bp.route('/banking/transactions/<int:tx_id>/toggle-salary', methods=['POST'])
def toggle_bank_tx_salary(tx_id: int):
    wants_json = (
        request.headers.get('X-Requested-With') == 'XMLHttpRequest'
        or 'application/json' in (request.headers.get('Accept') or '')
        or request.is_json
    )
    force_val = None
    if request.is_json and isinstance(request.get_json(silent=True), dict):
        body = request.get_json(silent=True) or {}
        if 'is_salary' in body:
            force_val = bool(body.get('is_salary'))
    elif 'is_salary' in request.form:
        force_val = request.form.get('is_salary', '').lower() in ('1', 'true', 'yes')
    try:
        res = BankingService.toggle_salary_status(tx_id, force_salary=force_val)
        if wants_json:
            return jsonify({'ok': True, **res})
        flash(f"Transaction marked as {res['transaction_type']}.", "success")
    except Exception as e:
        if wants_json:
            return jsonify({'ok': False, 'error': str(e)}), 400
        flash(f"Could not update Salary status: {e}", "danger")
    return redirect(request.referrer or url_for('banking.ledger'))


# ==================== LEDGER ====================

@banking_bp.route('/banking/transactions')
def ledger():
    q = request.args.get('q', '').strip().lower()
    acc_filter = request.args.get('account_id', '').strip()
    type_filter = request.args.get('tx_type', 'all')

    txs = BankTransactionRepository.get_all()
    accounts = BankAccountRepository.get_all()
    exp_cats = ExpenseCategoryRepository.get_all()

    acc_map = {a['id']: a for a in accounts}
    pi_by_tx = {e['linked_bank_tx_uuid']: e for e in PassiveIncomeEntryRepository.get_all() if e.get('linked_bank_tx_uuid')}
    fd_int_by_tx = {}
    for f in FixedDepositRepository.get_all():
        for fi in FDInterestRepository.get_by_fd(f['id']):
            if fi.get('linked_bank_tx_uuid'):
                fd_int_by_tx[fi['linked_bank_tx_uuid']] = fi
    exp_uuids = {e['uuid']: e for e in ExpenseEntryRepository.get_all() if e.get('uuid')}

    all_accs_with_archived = BankAccountRepository.get_all(include_archived=True)
    acc_uuid_map = {a['uuid']: a for a in all_accs_with_archived if a.get('uuid')}

    filtered = []
    for t in txs:
        if acc_filter and str(t['account_id']) != acc_filter:
            continue
        if type_filter != 'all' and t['transaction_type'] != type_filter:
            continue
        if q:
            hay = f"{t['description']} {t['account_label']} {t['linked_fd_name']} {t['reference_number']}".lower()
            if q not in hay:
                continue
        pi_e = pi_by_tx.get(t['uuid'])
        fi_e = fd_int_by_tx.get(t['uuid'])
        exp_e = exp_uuids.get(t.get('linked_expense_uuid'))
        acc_obj = acc_map.get(t['account_id'])
        t['is_cash_acc'] = bool(acc_obj and (acc_obj.get('is_cash_in_hand') or acc_obj.get('account_type') == 'Cash in Hand'))
        t['gross_amount'] = float(pi_e['gross_amount']) if pi_e else (float(fi_e['gross_interest']) if fi_e else float(t['amount']))
        t['tds_amount'] = float(pi_e['tds_amount']) if pi_e else (float(fi_e['tds_amount']) if fi_e else 0.0)
        t['is_marked_as_expense'] = bool(exp_e)
        t['expense_category_id'] = exp_e.get('expense_category_id') if exp_e else None
        t['expense_merchant'] = exp_e.get('merchant', '') if exp_e else ''
        t['is_type_locked'] = bool(
            fi_e
            or t.get('linked_fd_uuid')
            or t.get('linked_credit_card_tx_uuid')
            or t.get('transaction_type') in ('Opening Balance', 'FD Renewal')
        )
        t['is_paired_transfer'] = bool(t.get('transfer_group_uuid'))
        t['is_transfer_type'] = bool(t.get('transaction_type') in ('Bank Transfer Out', 'Bank Transfer In'))
        cp_acc = acc_uuid_map.get(t.get('counterparty_account_uuid'))
        t['counterparty_account_id'] = cp_acc['id'] if cp_acc else None
        t['counterparty_account_title'] = cp_acc['display_title'] if cp_acc else ''
        t['is_salary_credit'] = BankingService.is_salary_credit(t)
        t['can_toggle_salary_status'] = BankingService.can_toggle_salary_status(t)
        filtered.append(t)

    return render_template(
        'banking/ledger.html',
        transactions=filtered,
        accounts=accounts,
        all_accounts=all_accs_with_archived,
        exp_cats=exp_cats,
        acc_filter=acc_filter,
        type_filter=type_filter,
        search_q=request.args.get('q', '').strip(),
        credit_types_non_cash=manual_bank_credit_types(False),
        debit_types_non_cash=manual_bank_debit_types(False),
        credit_types_cash=manual_bank_credit_types(True),
        debit_types_cash=manual_bank_debit_types(True),
        all_credit_types=BANK_ALL_CREDIT_TYPES,
        all_debit_types=BANK_ALL_DEBIT_TYPES,
        expense_linkable_types=sorted(EXPENSE_LINKABLE_BANK_TYPES),
        default_debit_types=sorted(BANK_DEFAULT_DEBIT_TYPES),
    )


@banking_bp.route('/banking/transactions/matching-peers', methods=['POST'])
def transaction_matching_peers():
    payload = request.get_json(silent=True) or {}
    raw_cp_id = payload.get('counterparty_account_id')
    raw_amt = payload.get('amount')
    raw_date = (payload.get('transaction_date') or '').strip()
    is_out = bool(payload.get('is_transfer_out'))
    if not raw_cp_id:
        return jsonify({'success': True, 'peers': []})
    try:
        cp_id = int(raw_cp_id)
        amt = float(raw_amt or 0.0)
        tx_dt = _parse_date(raw_date)
    except Exception:
        return jsonify({'success': True, 'peers': []})
    peers = BankingService.matching_unlinked_peers(tx_dt, amt, is_out, cp_id)
    return jsonify({'success': True, 'peers': peers})


@banking_bp.route('/banking/transactions/<int:tx_id>/edit', methods=['POST'])
def edit_bank_tx(tx_id: int):
    try:
        tx_before = BankTransactionRepository.get_by_id(tx_id)
        if not tx_before:
            raise BankingValidationError("Transaction not found.")
        pi_before = PassiveIncomeEntryRepository.find_by_bank_tx(tx_before['uuid'])
        is_locked = bool(
            (pi_before and pi_before.get('linked_fd_interest_uuid'))
            or tx_before.get('linked_fd_uuid')
            or tx_before.get('linked_credit_card_tx_uuid')
            or tx_before.get('transaction_type') in ('Opening Balance', 'FD Renewal')
        )
        tds_raw = request.form.get('tds_amount', '').strip()
        exp_cat_raw = request.form.get('expense_category_id', '').strip()
        is_transfer_mode = (not is_locked) and request.form.get('is_transfer_mode') in ('1', 'true', 'on')
        is_transfer_out = request.form.get('is_transfer_out', '1') in ('1', 'true', 'Bank Transfer Out')
        cp_acc_raw = (request.form.get('counterparty_account_id') or '').strip()
        peer_tx_raw = (request.form.get('existing_peer_tx_id') or '').strip()
        delete_peer_flag = request.form.get('delete_peer_when_unlinking', '1') in ('1', 'true', 'on')

        tx_type_arg = request.form.get('transaction_type') or None
        entry_side_arg = request.form.get('entry_side') or None
        tds_arg = float(tds_raw) if tds_raw else None
        link_exp_arg = bool(request.form.get('link_as_expense'))
        if is_transfer_mode:
            tx_type_arg = 'Bank Transfer Out' if is_transfer_out else 'Bank Transfer In'
            entry_side_arg = 'Debit' if is_transfer_out else 'Credit'
            tds_arg = None
            link_exp_arg = False

        BankingService.update_bank_transaction(
            tx_id=tx_id,
            amount=float(request.form.get('amount') or 0.0),
            tx_date=_parse_date(request.form.get('transaction_date', '')),
            description=request.form.get('description', '').strip(),
            notes=request.form.get('notes', '').strip(),
            reference_number=request.form.get('reference_number', '').strip(),
            transaction_type=None if is_locked else tx_type_arg,
            entry_side=None if is_locked else entry_side_arg,
            tds_amount=tds_arg,
            link_as_expense=link_exp_arg,
            expense_category_id=int(exp_cat_raw) if exp_cat_raw else None,
            merchant=request.form.get('merchant', '').strip(),
        )

        if not is_locked:
            if is_transfer_mode and cp_acc_raw:
                BankingService.apply_transfer_linkage(
                    tx_id=tx_id,
                    counterparty_acc_id=int(cp_acc_raw),
                    is_transfer_out=is_transfer_out,
                    existing_unlinked_peer_id=int(peer_tx_raw) if (peer_tx_raw and not tx_before.get('transfer_group_uuid')) else None,
                )
            elif tx_before.get('transfer_group_uuid'):
                BankingService.unlink_transfer_relationship(
                    tx_id=tx_id,
                    delete_counterparty_entry=delete_peer_flag,
                )
        flash("Transaction updated and linked records synced.", "success")
    except Exception as e:
        flash(f"Update failed: {e}", "danger")
    return redirect(request.referrer or url_for('banking.ledger'))


@banking_bp.route('/banking/transactions/<int:tx_id>/delete', methods=['POST'])
def delete_bank_tx(tx_id: int):
    BankingService.delete_bank_transaction(tx_id)
    flash("Bank transaction and linked entries deleted.", "info")
    return redirect(request.referrer or url_for('banking.ledger'))


# ==================== FIXED DEPOSITS & RD ====================

@banking_bp.route('/banking/fds')
def fds_list():
    status_filter = request.args.get('status', 'active')
    bank_filter = request.args.get('bank', 'all')
    q = request.args.get('q', '').strip().lower()

    fds = FixedDepositRepository.get_all()
    accounts = BankAccountRepository.get_all(include_archived=False)
    banks = sorted(list({f['bank_name'] for f in fds if f.get('bank_name')}))
    today = datetime.now(timezone.utc)

    rows = []
    for f in fds:
        is_open = f['status'] in ('Active', 'Awaiting Instructions')
        if status_filter == 'active' and f['status'] != 'Active':
            continue
        if status_filter == 'awaiting' and f['status'] != 'Awaiting Instructions':
            continue
        if status_filter == 'closed' and is_open:
            continue
        if bank_filter != 'all' and f.get('bank_name') != bank_filter:
            continue
        if q and q not in f['fd_name'].lower() and q not in (f['fd_number'] or '').lower() and q not in (f['bank_name'] or '').lower():
            continue

        ints = FDInterestRepository.get_by_fd(f['id'])
        cur_val = BankingCalculator.current_fd_value(f, ints, today)
        accrued = BankingCalculator.accrued_interest(f, ints, today)
        urg = BankingCalculator.urgency_status(f, today)
        total_days = max(1, (f['maturity_date'] - f['booking_date']).days) if f.get('maturity_date') and f.get('booking_date') else 1
        elapsed_days = max(0, min(total_days, (today - f['booking_date']).days)) if f.get('booking_date') else 0
        progress_pct = round(elapsed_days / total_days * 100.0, 1)

        rows.append({
            'fd': f,
            'current_value': cur_val,
            'accrued_interest': accrued,
            'expected_maturity': BankingCalculator.effective_expected_maturity(f),
            'urgency': urg,
            'progress_pct': progress_pct,
        })

    return render_template(
        'banking/fds.html',
        fd_rows=rows,
        accounts=accounts,
        banks=banks,
        status_filter=status_filter,
        bank_filter=bank_filter,
        search_q=request.args.get('q', '').strip(),
    )


@banking_bp.route('/banking/fds/create', methods=['POST'])
def create_fd():
    try:
        booking_dt = _parse_date(request.form.get('booking_date', ''))
        mat_raw = request.form.get('maturity_date', '').strip()
        mat_dt = _parse_date(mat_raw) if mat_raw else None
        acc_raw = request.form.get('bank_account_id', '').strip()
        conf_raw = request.form.get('bank_confirmed_maturity_amount', '').strip()

        fd_id = BankingService.create_fixed_deposit({
            'bank_account_id': int(acc_raw) if acc_raw else None,
            'fd_name': request.form.get('fd_name', 'Fixed Deposit').strip(),
            'fd_number': request.form.get('fd_number', '').strip(),
            'deposit_kind': request.form.get('deposit_kind', 'Fixed Deposit (FD)'),
            'principal_amount': float(request.form.get('principal_amount') or 0.0),
            'monthly_installment': float(request.form.get('monthly_installment') or 0.0) if request.form.get('monthly_installment') else None,
            'total_installments_count': int(request.form.get('total_installments_count')) if request.form.get('total_installments_count') else None,
            'installments_paid_count': int(request.form.get('installments_paid_count')) if request.form.get('installments_paid_count') else None,
            'booking_date': booking_dt,
            'tenure_years': int(request.form.get('tenure_years') or 0),
            'tenure_months': int(request.form.get('tenure_months') or 0),
            'tenure_days': int(request.form.get('tenure_days') or 0),
            'maturity_date': mat_dt,
            'interest_rate': float(request.form.get('interest_rate') or 0.0),
            'interest_type': request.form.get('interest_type', 'Cumulative'),
            'compounding_frequency': request.form.get('compounding_frequency', 'Quarterly'),
            'payout_frequency': request.form.get('payout_frequency', 'At Maturity'),
            'calculation_convention': request.form.get('calculation_convention', 'Indian Bank Quarterly Compounding'),
            'bank_confirmed_maturity_amount': float(conf_raw) if conf_raw else None,
            'deduct_from_bank_balance': bool(request.form.get('deduct_from_bank_balance')),
            'nominee': request.form.get('nominee', '').strip(),
            'notes': request.form.get('notes', '').strip(),
        })
        flash("Deposit created successfully.", "success")
        return redirect(url_for('banking.fd_detail', fd_id=fd_id))
    except Exception as e:
        flash(f"Failed to create deposit: {e}", "danger")
        return redirect(request.referrer or url_for('banking.fds_list'))


@banking_bp.route('/banking/fds/matching-bank-debits', methods=['POST'])
def fd_matching_bank_debits():
    payload = request.get_json(silent=True) or {}
    raw_acc_id = payload.get('bank_account_id')
    raw_amt = payload.get('amount')
    raw_date = (payload.get('booking_date') or '').strip()
    if not raw_acc_id:
        return jsonify({'success': True, 'matches': []})
    try:
        acc_id = int(raw_acc_id)
        amt = float(raw_amt or 0.0)
        b_dt = _parse_date(raw_date)
    except Exception:
        return jsonify({'success': True, 'matches': []})
    matches = BankingService.matching_unlinked_fd_creation_debits(acc_id, amt, b_dt)
    return jsonify({'success': True, 'matches': matches})


@banking_bp.route('/banking/fds/<int:fd_id>')
def fd_detail(fd_id: int):
    fd = FixedDepositRepository.get_by_id(fd_id)
    if not fd:
        flash("Fixed Deposit not found.", "danger")
        return redirect(url_for('banking.fds_list'))

    ints = FDInterestRepository.get_by_fd(fd_id)
    today = datetime.now(timezone.utc)
    cur_val = BankingCalculator.current_fd_value(fd, ints, today)
    accrued = BankingCalculator.accrued_interest(fd, ints, today)
    expected_mat = BankingCalculator.effective_expected_maturity(fd)
    urg = BankingCalculator.urgency_status(fd, today)
    schedule = BankingCalculator.periodic_payout_schedule(fd, ints, today)
    mat_quote = BankingCalculator.maturity_quote(fd, ints, fd.get('maturity_date') or today)

    total_days = max(1, (fd['maturity_date'] - fd['booking_date']).days) if fd.get('maturity_date') and fd.get('booking_date') else 1
    elapsed_days = max(0, min(total_days, (today - fd['booking_date']).days)) if fd.get('booking_date') else 0
    progress_pct = round(elapsed_days / total_days * 100.0, 1)

    all_renewals = FDRenewalHistoryRepository.get_all()
    root_uuid = BankingService._find_root_fd_uuid(fd)
    renewal_chain = [r for r in all_renewals if r['root_fd_uuid'] == root_uuid]

    linked_fd_creation_txs = BankingService.linked_fd_creation_transactions(fd)
    matching_statement_debits = (
        BankingService.matching_unlinked_fd_creation_debits(
            fd['bank_account_id'],
            fd.get('principal_amount') or 0.0,
            fd.get('booking_date') or today,
        )
        if fd.get('bank_account_id')
        else []
    )

    return render_template(
        'banking/fd_detail.html',
        fd=fd,
        interest_txs=ints,
        current_value=cur_val,
        accrued_interest=accrued,
        expected_maturity=expected_mat,
        urgency=urg,
        schedule=schedule,
        maturity_quote=mat_quote,
        progress_pct=progress_pct,
        renewal_chain=renewal_chain,
        linked_fd_creation_txs=linked_fd_creation_txs,
        matching_statement_debits=matching_statement_debits,
        today_iso=today.strftime('%Y-%m-%d'),
    )


@banking_bp.route('/banking/fds/<int:fd_id>/remove-duplicate-debit', methods=['POST'])
def remove_fd_duplicate_debit(fd_id: int):
    try:
        removed = BankingService.remove_fd_creation_bank_debit(fd_id)
        if removed > 0:
            flash(f"Removed {removed} FD Creation debit entry. Linked bank balance has been recalculated.", "success")
        else:
            flash("No auto-generated FD Creation debit was found on the linked bank account.", "info")
    except Exception as e:
        flash(f"Failed to remove FD creation debit: {e}", "danger")
    return redirect(url_for('banking.fd_detail', fd_id=fd_id))


@banking_bp.route('/banking/fds/<int:fd_id>/rd-installment', methods=['POST'])
def rd_installment(fd_id: int):
    try:
        BankingService.record_rd_installment(fd_id, deduct_from_bank=True)
        flash("RD installment recorded.", "success")
    except Exception as e:
        flash(f"Error: {e}", "danger")
    return redirect(url_for('banking.fd_detail', fd_id=fd_id))


@banking_bp.route('/banking/fds/<int:fd_id>/interest', methods=['POST'])
def record_fd_interest(fd_id: int):
    try:
        BankingService.record_fd_interest(
            fd_id=fd_id,
            gross_interest=float(request.form.get('gross_interest') or 0.0),
            tds_amount=float(request.form.get('tds_amount') or 0.0),
            credit_date=_parse_date(request.form.get('credit_date', '')),
            interest_kind=request.form.get('interest_kind', 'Periodic Payout'),
            credited_to_bank=bool(request.form.get('credited_to_bank_account', '1') in ('1', 'true', 'on')),
            schedule_period_key=request.form.get('schedule_period_key', '').strip() or None,
            notes=request.form.get('notes', '').strip(),
        )
        flash("FD interest recorded and added to Passive Income.", "success")
    except Exception as e:
        flash(f"Error: {e}", "danger")
    return redirect(request.referrer or url_for('banking.fd_detail', fd_id=fd_id))


@banking_bp.route('/banking/fds/<int:fd_id>/confirmed-maturity', methods=['POST'])
def set_confirmed_maturity(fd_id: int):
    raw = request.form.get('bank_confirmed_maturity_amount', '').strip()
    val = float(raw) if raw else None
    FixedDepositRepository.update_fields(fd_id, {'ZBANKCONFIRMEDMATURITYAMOUNT': val})
    flash("Bank-confirmed maturity override updated.", "success")
    return redirect(url_for('banking.fd_detail', fd_id=fd_id))


@banking_bp.route('/banking/fds/<int:fd_id>/maturity-quote', methods=['GET'])
def fd_maturity_quote_api(fd_id: int):
    fd = FixedDepositRepository.get_by_id(fd_id)
    if not fd:
        return jsonify({'error': 'Not found'}), 404
    ints = FDInterestRepository.get_by_fd(fd_id)
    exec_dt = _parse_date(request.args.get('execution_date', ''))
    is_premature = request.args.get('is_premature') == '1'
    penalty = float(request.args.get('penalty_rate') or 0.0)
    tds = float(request.args.get('tds_amount') or 0.0)
    manual_raw = request.args.get('manual_override', '').strip()
    manual = float(manual_raw) if manual_raw else None
    q = BankingCalculator.maturity_quote(fd, ints, exec_dt, is_premature=is_premature, penalty_rate_percent=penalty, tds_amount=tds, manual_maturity_override=manual)
    return jsonify(q)


@banking_bp.route('/banking/fds/<int:fd_id>/execute-maturity', methods=['POST'])
def execute_fd_maturity(fd_id: int):
    try:
        inst_type = request.form.get('instruction_type', 'Close FD')
        exec_dt = _parse_date(request.form.get('execution_date', ''))
        is_premature = str(request.form.get('is_premature', '')).strip().lower() in ('1', 'true', 'on', 'yes')
        penalty = float(request.form.get('penalty_rate') or 0.0)
        tds = float(request.form.get('tds_amount') or 0.0)
        manual_raw = request.form.get('manual_maturity_override', '').strip()
        manual = float(manual_raw) if manual_raw else None

        new_cfg = {
            'fd_name': request.form.get('new_fd_name', '').strip(),
            'interest_rate': float(request.form.get('new_interest_rate')) if request.form.get('new_interest_rate') else None,
            'tenure_years': int(request.form.get('new_tenure_years')) if request.form.get('new_tenure_years') not in (None, '') else None,
            'tenure_months': int(request.form.get('new_tenure_months')) if request.form.get('new_tenure_months') not in (None, '') else None,
            'tenure_days': int(request.form.get('new_tenure_days')) if request.form.get('new_tenure_days') not in (None, '') else None,
            'interest_type': request.form.get('new_interest_type') or None,
            'compounding_frequency': request.form.get('new_compounding') or None,
            'payout_frequency': request.form.get('new_payout_frequency') or None,
            'calculation_convention': request.form.get('new_convention') or None,
        }
        res = BankingService.execute_fd_maturity_instruction(
            fd_id=fd_id,
            instruction_type=inst_type,
            execution_date=exec_dt,
            is_premature=is_premature,
            penalty_rate=penalty,
            tds_amount=tds,
            manual_maturity_override=manual,
            new_fd_config=new_cfg,
            notes=request.form.get('notes', '').strip(),
        )
        flash(f"Executed '{inst_type}' successfully.", "success")
        if res.get('new_fd_id'):
            return redirect(url_for('banking.fd_detail', fd_id=res['new_fd_id']))
        return redirect(url_for('banking.fd_detail', fd_id=fd_id))
    except Exception as e:
        flash(f"Maturity execution failed: {e}", "danger")
        return redirect(request.referrer or url_for('banking.fd_detail', fd_id=fd_id))


@banking_bp.route('/banking/fds/<int:fd_id>/delete', methods=['POST'])
def delete_fd(fd_id: int):
    FixedDepositRepository.delete(fd_id)
    flash("Fixed Deposit deleted.", "info")
    return redirect(url_for('banking.fds_list'))


# ==================== MATURITY CALENDAR ====================

@banking_bp.route('/banking/maturity-calendar')
def maturity_calendar():
    window_days = int(request.args.get('window', 30))
    bank_filter = request.args.get('bank', 'all')
    status_scope = request.args.get('scope', 'open')
    min_rate = float(request.args.get('min_rate') or 0.0)
    min_principal = float(request.args.get('min_principal') or 0.0)

    fds = FixedDepositRepository.get_all()
    banks = sorted(list({f['bank_name'] for f in fds if f.get('bank_name')}))
    today = datetime.now(timezone.utc)

    buckets = {
        'actionRequired': [],
        'near': [],
        'upcoming': [],
        'next90': [],
        'beyond90': [],
        'closed': [],
    }

    for f in fds:
        is_open = f['status'] in ('Active', 'Awaiting Instructions')
        if status_scope == 'open' and not is_open:
            continue
        if status_scope == 'closed' and is_open:
            continue
        if bank_filter != 'all' and f.get('bank_name') != bank_filter:
            continue
        if float(f['interest_rate'] or 0.0) < min_rate:
            continue
        if float(f['principal_amount'] or 0.0) < min_principal:
            continue

        ints = FDInterestRepository.get_by_fd(f['id'])
        urg = BankingCalculator.urgency_status(f, today)
        item = {
            'fd': f,
            'urgency': urg,
            'current_value': BankingCalculator.current_fd_value(f, ints, today),
            'expected_maturity': BankingCalculator.effective_expected_maturity(f),
        }
        rem = urg['days_remaining']
        if urg['key'] == 'closed':
            buckets['closed'].append(item)
        elif urg['key'] == 'actionRequired':
            buckets['actionRequired'].append(item)
        elif rem <= 7:
            buckets['near'].append(item)
        elif rem <= window_days:
            buckets['upcoming'].append(item)
        elif rem <= 90:
            buckets['next90'].append(item)
        else:
            buckets['beyond90'].append(item)

    return render_template(
        'banking/maturity_calendar.html',
        buckets=buckets,
        banks=banks,
        window_days=window_days,
        bank_filter=bank_filter,
        status_scope=status_scope,
        min_rate=min_rate,
        min_principal=min_principal,
    )


# ==================== CREDIT CARDS ====================

@banking_bp.route('/banking/cards')
def cards_list():
    cards = CreditCardRepository.get_all()
    accounts = [a for a in BankAccountRepository.get_all(include_archived=False) if not a['is_cash_in_hand']]
    exp_cats = ExpenseCategoryRepository.get_all()

    card_rows = []
    tot_outstanding = 0.0
    tot_limit = 0.0
    for c in cards:
        txs = CreditCardTransactionRepository.get_by_card(c['id'])
        m = BankingCalculator.credit_card_metrics(c, txs)
        card_rows.append({'card': c, 'metrics': m})
        if c['status'] != 'Closed':
            tot_outstanding += m['outstanding']
            tot_limit += float(c['credit_limit'] or 0.0)

    return render_template(
        'banking/cards.html',
        card_rows=card_rows,
        accounts=accounts,
        exp_cats=exp_cats,
        total_outstanding=round(tot_outstanding, 2),
        total_limit=round(tot_limit, 2),
        total_available=round(max(0.0, tot_limit - tot_outstanding), 2),
    )


@banking_bp.route('/banking/cards/create', methods=['POST'])
def create_card():
    try:
        acc_raw = request.form.get('bank_account_id', '').strip()
        card_id, _ = CreditCardRepository.create({
            'bank_account_id': int(acc_raw) if acc_raw else None,
            'card_name': request.form.get('card_name', 'Credit Card').strip(),
            'last_four_digits': request.form.get('last_four_digits', '').strip(),
            'credit_limit': float(request.form.get('credit_limit') or 0.0),
            'opening_outstanding': float(request.form.get('opening_outstanding') or 0.0),
            'billing_cycle_day': int(request.form.get('billing_cycle_day') or 15),
            'payment_due_day': int(request.form.get('payment_due_day') or 5),
            'notes': request.form.get('notes', '').strip(),
        })
        flash("Credit Card added.", "success")
        return redirect(url_for('banking.card_detail', card_id=card_id))
    except Exception as e:
        flash(f"Error: {e}", "danger")
        return redirect(request.referrer or url_for('banking.cards_list'))


@banking_bp.route('/banking/cards/<int:card_id>')
def card_detail(card_id: int):
    card = CreditCardRepository.get_by_id(card_id)
    if not card:
        flash("Credit Card not found.", "danger")
        return redirect(url_for('banking.cards_list'))
    txs = CreditCardTransactionRepository.get_by_card(card_id)
    metrics = BankingCalculator.credit_card_metrics(card, txs)
    accounts = [a for a in BankAccountRepository.get_all(include_archived=False) if not a['is_cash_in_hand']]
    exp_cats = ExpenseCategoryRepository.get_all()
    return render_template('banking/card_detail.html', card=card, metrics=metrics, transactions=txs, accounts=accounts, exp_cats=exp_cats)


@banking_bp.route('/banking/cards/<int:card_id>/transaction', methods=['POST'])
def add_card_tx(card_id: int):
    try:
        exp_cat_raw = request.form.get('expense_category_id', '').strip()
        BankingService.record_credit_card_transaction(
            card_id=card_id,
            tx_type=request.form.get('transaction_type', 'Purchase'),
            amount=float(request.form.get('amount') or 0.0),
            tx_date=_parse_date(request.form.get('transaction_date', '')),
            description=request.form.get('description', '').strip(),
            merchant=request.form.get('merchant', '').strip(),
            mark_as_expense=bool(request.form.get('mark_as_expense')),
            expense_category_id=int(exp_cat_raw) if exp_cat_raw else None,
            notes=request.form.get('notes', '').strip(),
            reference_number=request.form.get('reference_number', '').strip(),
        )
        flash("Credit card transaction recorded.", "success")
    except Exception as e:
        flash(f"Error: {e}", "danger")
    return redirect(request.referrer or url_for('banking.card_detail', card_id=card_id))


@banking_bp.route('/banking/cards/<int:card_id>/pay-bill', methods=['POST'])
def pay_card_bill(card_id: int):
    try:
        bank_id = int(request.form.get('bank_account_id'))
        amt = float(request.form.get('amount') or 0.0)
        dt = _parse_date(request.form.get('payment_date', ''))
        BankingService.pay_credit_card_bill(card_id, bank_id, amt, dt, notes=request.form.get('notes', ''), ref=request.form.get('reference_number', ''))
        flash("Credit card bill settled (net-worth neutral).", "success")
    except Exception as e:
        flash(f"Payment failed: {e}", "danger")
    return redirect(request.referrer or url_for('banking.card_detail', card_id=card_id))


@banking_bp.route('/banking/cards/<int:card_id>/delete', methods=['POST'])
def delete_card(card_id: int):
    CreditCardRepository.delete(card_id)
    flash("Credit card deleted.", "info")
    return redirect(url_for('banking.cards_list'))


# ==================== EXPENSES ====================

@banking_bp.route('/expenses')
def expenses_dashboard():
    period = request.args.get('period', 'monthly')  # monthly, yearly, decadely
    now = datetime.now(timezone.utc)
    default_year = max(BankingPortfolioIntegration.EXPENSE_START_YEAR, now.year)
    default_month = BankingPortfolioIntegration.EXPENSE_START_MONTH if now.year == 2026 else now.month
    sel_year = int(request.args.get('year', default_year))
    sel_month = int(request.args.get('month', default_month))
    sel_decade_start = int(request.args.get('decade', 2026))
    source_filter = request.args.get('source', 'all')
    cat_filter = request.args.get('category_id', 'all')
    q = request.args.get('q', '').strip().lower()

    all_expenses = ExpenseEntryRepository.get_all()
    exp_cats = ExpenseCategoryRepository.get_all(include_archived=True)
    active_exp_cats = [c for c in exp_cats if not c['is_archived']]
    accounts = BankAccountRepository.get_all(include_archived=False)
    cards = [c for c in CreditCardRepository.get_all() if c['status'] != 'Closed']

    filtered = []
    for e in all_expenses:
        dt = e.get('expense_date')
        if not dt:
            continue
        if period == 'monthly' and (dt.year != sel_year or dt.month != sel_month):
            continue
        elif period == 'yearly' and dt.year != sel_year:
            continue
        elif period == 'decadely' and not (sel_decade_start <= dt.year <= sel_decade_start + 9):
            continue

        if source_filter != 'all' and e['payment_source'] != source_filter:
            continue
        if cat_filter != 'all' and str(e['expense_category_id'] or '') != cat_filter:
            continue
        if q:
            hay = f"{e['title']} {e['merchant']} {e['category_name']} {e['source_label']}".lower()
            if q not in hay:
                continue
        filtered.append(e)

    total_spend = round(sum(float(e['amount'] or 0.0) for e in filtered), 2)
    avg_tx = round(total_spend / len(filtered), 2) if filtered else 0.0

    # Category breakdown + budgets
    cat_totals = {}
    for e in filtered:
        cid = e['expense_category_id'] or 0
        if cid not in cat_totals:
            cat_totals[cid] = {
                'id': cid,
                'name': e['category_name'],
                'color': e['category_color'],
                'icon': e['category_fa_icon'],
                'total': 0.0,
                'count': 0,
                'budget': None,
            }
        cat_totals[cid]['total'] += float(e['amount'] or 0.0)
        cat_totals[cid]['count'] += 1

    cat_map = {c['id']: c for c in exp_cats}
    for cid, row in cat_totals.items():
        if cid in cat_map and cat_map[cid].get('monthly_budget'):
            b = float(cat_map[cid]['monthly_budget'])
            row['budget'] = b
            row['budget_pct'] = round((row['total'] / b * 100.0) if b > 0 else 0.0, 1)

    cat_breakdown = sorted(cat_totals.values(), key=lambda x: x['total'], reverse=True)

    # Source breakdown
    src_totals = {}
    for e in filtered:
        s = e['payment_source']
        src_totals[s] = src_totals.get(s, 0.0) + float(e['amount'] or 0.0)

    # Trend chart data
    if period == 'decadely':
        chart_labels = [str(y) for y in range(sel_decade_start, sel_decade_start + 10)]
        chart_values = [
            round(sum(float(e['amount'] or 0.0) for e in filtered if e['expense_date'].year == y), 2)
            for y in range(sel_decade_start, sel_decade_start + 10)
        ]
    else:
        chart_labels = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
        chart_values = [
            round(sum(
                float(e['amount'] or 0.0)
                for e in all_expenses
                if e.get('expense_date') and e['expense_date'].year == sel_year and e['expense_date'].month == m
            ), 2)
            for m in range(1, 13)
        ]

    years_avail = sorted(list({default_year, 2026, 2027} | {e['expense_date'].year for e in all_expenses if e.get('expense_date')}), reverse=True)

    return render_template(
        'banking/expenses.html',
        expenses=filtered,
        exp_cats=active_exp_cats,
        all_exp_cats=exp_cats,
        accounts=accounts,
        cards=cards,
        period=period,
        selected_year=sel_year,
        selected_month=sel_month,
        selected_decade=sel_decade_start,
        available_years=years_avail,
        source_filter=source_filter,
        cat_filter=cat_filter,
        search_q=request.args.get('q', '').strip(),
        total_spend=total_spend,
        avg_tx=avg_tx,
        cat_breakdown=cat_breakdown,
        src_totals=src_totals,
        chart_labels=chart_labels,
        chart_values=chart_values,
    )


@banking_bp.route('/expenses/create', methods=['POST'])
def create_expense():
    try:
        cat_raw = request.form.get('expense_category_id', '').strip()
        acc_raw = request.form.get('bank_account_id', '').strip()
        card_raw = request.form.get('credit_card_id', '').strip()
        BankingService.record_expense(
            title=request.form.get('title', 'Expense').strip(),
            amount=float(request.form.get('amount') or 0.0),
            expense_date=_parse_date(request.form.get('expense_date', '')),
            expense_category_id=int(cat_raw) if cat_raw else None,
            payment_source=request.form.get('payment_source', 'Bank Account'),
            bank_account_id=int(acc_raw) if acc_raw else None,
            credit_card_id=int(card_raw) if card_raw else None,
            merchant=request.form.get('merchant', '').strip(),
            notes=request.form.get('notes', '').strip(),
        )
        flash("Expense recorded.", "success")
    except Exception as e:
        flash(f"Failed to record expense: {e}", "danger")
    return redirect(request.referrer or url_for('banking.expenses_dashboard'))


@banking_bp.route('/expenses/<int:exp_id>/delete', methods=['POST'])
def delete_expense(exp_id: int):
    ExpenseEntryRepository.delete(exp_id)
    flash("Expense deleted.", "info")
    return redirect(request.referrer or url_for('banking.expenses_dashboard'))


@banking_bp.route('/expenses/categories/save', methods=['POST'])
def save_expense_category():
    cid = request.form.get('category_id', '').strip()
    budget_raw = request.form.get('monthly_budget', '').strip()
    payload = {
        'name': request.form.get('name', '').strip(),
        'icon_name': request.form.get('icon_name', 'tag.fill').strip(),
        'color_hex': request.form.get('color_hex', '#0A84FF').strip(),
        'monthly_budget': float(budget_raw) if budget_raw else None,
        'is_archived': bool(request.form.get('is_archived')),
        'notes': request.form.get('notes', '').strip(),
    }
    if cid:
        ExpenseCategoryRepository.update(int(cid), payload)
        flash("Expense category updated.", "success")
    else:
        ExpenseCategoryRepository.create(payload)
        flash("Expense category created.", "success")
    return redirect(request.referrer or url_for('banking.expenses_dashboard'))


@banking_bp.route('/expenses/categories/<int:cat_id>/delete', methods=['POST'])
def delete_expense_category(cat_id: int):
    ExpenseCategoryRepository.delete(cat_id)
    flash("Expense category deleted.", "info")
    return redirect(request.referrer or url_for('banking.expenses_dashboard'))


# ==================== BANK INTEREST INCOME ====================

@banking_bp.route('/banking/interest')
def interest_income():
    fy_filter = request.args.get('fy', 'all')
    type_filter = request.args.get('type', 'all')  # all, savings, fd

    entries = BankingPortfolioIntegration.filter_valid_passive_income(PassiveIncomeEntryRepository.get_all())
    fds = FixedDepositRepository.get_all()
    accounts = BankAccountRepository.get_all(include_archived=False)
    due_payouts = _due_fd_payouts(fds)

    available_fys = sorted(list({e['financial_year'] for e in entries if e.get('financial_year')} | {BankingCalculator.indian_financial_year(datetime.now(timezone.utc))}), reverse=True)

    filtered = []
    for e in entries:
        if fy_filter != 'all' and e['financial_year'] != fy_filter:
            continue
        is_fd = bool(e.get('linked_fd_uuid')) or ('FD' in e['income_type']) or ('Maturity' in e['income_type'])
        if type_filter == 'savings' and is_fd:
            continue
        if type_filter == 'fd' and not is_fd:
            continue
        filtered.append(e)

    tot_gross = round(sum(float(e['gross_amount'] or 0.0) for e in filtered), 2)
    tot_tds = round(sum(float(e['tds_amount'] or 0.0) for e in filtered), 2)
    tot_net = round(sum(float(e['net_amount'] or 0.0) for e in filtered), 2)

    return render_template(
        'banking/interest_income.html',
        entries=filtered,
        due_payouts=due_payouts,
        accounts=accounts,
        fds=fds,
        available_fys=available_fys,
        fy_filter=fy_filter,
        type_filter=type_filter,
        tot_gross=tot_gross,
        tot_tds=tot_tds,
        tot_net=tot_net,
    )


# ==================== DIAGNOSTICS ====================

@banking_bp.route('/banking/cards/<int:card_id>/edit', methods=['POST'])
def edit_card(card_id: int):
    try:
        BankingService.update_credit_card(card_id, {
            'card_name': request.form.get('card_name', '').strip(),
            'last_four_digits': request.form.get('last_four_digits', '').strip(),
            'credit_limit': float(request.form.get('credit_limit', 0) or 0),
            'billing_cycle_day': int(request.form.get('billing_cycle_day', 15) or 15),
            'payment_due_day': int(request.form.get('payment_due_day', 5) or 5),
            'bank_account_id': int(request.form.get('bank_account_id')) if request.form.get('bank_account_id') else None,
            'status': request.form.get('status', 'Active'),
            'notes': request.form.get('notes', '').strip(),
        })
        flash("Credit card updated.", "success")
    except Exception as e:
        flash(str(e), "danger")
    next_url = request.form.get('next', '').strip()
    if next_url and next_url.startswith('/'):
        return redirect(next_url)
    return redirect(request.referrer or url_for('banking.card_detail', card_id=card_id))


@banking_bp.route('/banking/cards/transactions/<int:tx_id>/edit', methods=['POST'])
def edit_card_tx(tx_id: int):
    cc_tx = CreditCardTransactionRepository.get_by_id(tx_id)
    card_id = cc_tx['credit_card_id'] if cc_tx else None
    try:
        amt = float(request.form.get('amount') or 0)
        dt = _parse_date(request.form.get('transaction_date', ''))
        desc = request.form.get('description', '').strip()
        merch = request.form.get('merchant', '').strip()
        mark_exp = bool(request.form.get('mark_as_expense'))
        exp_cat_id = int(request.form.get('expense_category_id')) if request.form.get('expense_category_id') else None
        ref = request.form.get('reference_number', '').strip()
        notes = request.form.get('notes', '').strip()
        BankingService.update_credit_card_transaction(
            tx_id, amt, dt, desc, merch, mark_exp, exp_cat_id, ref, notes
        )
        flash("Credit card transaction updated.", "success")
    except Exception as e:
        flash(str(e), "danger")
    if card_id:
        return redirect(url_for('banking.card_detail', card_id=card_id))
    return redirect(url_for('banking.cards_list'))


@banking_bp.route('/banking/cards/transactions/<int:tx_id>/delete', methods=['POST'])
def delete_card_tx(tx_id: int):
    cc_tx = CreditCardTransactionRepository.get_by_id(tx_id)
    card_id = cc_tx['credit_card_id'] if cc_tx else None
    try:
        BankingService.delete_credit_card_transaction(tx_id)
        flash("Credit card transaction deleted.", "info")
    except Exception as e:
        flash(str(e), "danger")
    if card_id:
        return redirect(url_for('banking.card_detail', card_id=card_id))
    return redirect(url_for('banking.cards_list'))


@banking_bp.route('/banking/interest/add', methods=['POST'])
def add_manual_interest():
    try:
        acc_id = int(request.form.get('bank_account_id') or 0)
        income_type = request.form.get('income_type', 'Savings Interest')
        gross = float(request.form.get('gross_interest') or 0)
        tds = float(request.form.get('tds_amount') or 0)
        dt = _parse_date(request.form.get('credit_date', ''))
        fd_id = int(request.form.get('linked_fd_id')) if request.form.get('linked_fd_id') else None
        notes = request.form.get('notes', '').strip()
        BankingService.record_manual_interest_income(acc_id, income_type, gross, tds, dt, fd_id=fd_id, notes=notes)
        flash("Interest income recorded.", "success")
    except Exception as e:
        flash(f"Error: {e}", "danger")
    next_url = request.form.get('next', '').strip()
    if next_url and next_url.startswith('/'):
        return redirect(next_url)
    return redirect(request.referrer or url_for('banking.interest_income'))


@banking_bp.route('/banking/diagnostics')
def diagnostics():
    bank_checks = run_banking_diagnostics()
    cmp_checks = run_cmp_diagnostics()
    all_checks = bank_checks + cmp_checks
    passed = sum(1 for c in all_checks if c['passed'])
    return render_template('banking/diagnostics.html', checks=all_checks, passed_count=passed, total_count=len(all_checks))


# ==================== STATEMENT IMPORT (EXCEL / CSV + LLM) ====================

@banking_bp.route('/banking/accounts/<int:acc_id>/import')
def import_statement_wizard(acc_id: int):
    acc = BankAccountRepository.get_by_id(acc_id)
    if not acc:
        flash("Bank account not found.", "danger")
        return redirect(url_for('banking.accounts_list'))
    from app.services.bank_statement_import_service import (
        BANK_IMPORT_FIELDS,
        ALL_BANK_TX_TYPES,
        generate_llm_prompt,
    )
    txs = BankTransactionRepository.get_by_account(acc_id)
    now = datetime.now(timezone.utc)
    default_from = now - timedelta(days=30)
    accounts = BankAccountRepository.get_all(include_archived=False)
    other_accounts = [a for a in accounts if a['id'] != acc_id]
    prompt = generate_llm_prompt(acc, txs, default_from, now)
    return render_template(
        'banking/statement_import.html',
        account=acc,
        accounts=accounts,
        other_accounts=other_accounts,
        import_fields=BANK_IMPORT_FIELDS,
        all_tx_types=ALL_BANK_TX_TYPES,
        default_debit_types=sorted(BANK_DEFAULT_DEBIT_TYPES),
        default_from=default_from.strftime('%Y-%m-%d'),
        default_to=now.strftime('%Y-%m-%d'),
        initial_prompt=prompt,
    )


@banking_bp.route('/banking/accounts/<int:acc_id>/import/sample-csv')
def import_sample_csv(acc_id: int):
    from app.services.bank_statement_import_service import sample_csv
    return Response(
        sample_csv(),
        mimetype='text/csv',
        headers={'Content-Disposition': 'attachment; filename=sample_bank_statement.csv'},
    )


@banking_bp.route('/banking/accounts/<int:acc_id>/import/prompt', methods=['POST'])
def import_llm_prompt(acc_id: int):
    acc = BankAccountRepository.get_by_id(acc_id)
    if not acc:
        return jsonify({'success': False, 'error': 'Account not found'}), 404
    from app.services.bank_statement_import_service import generate_llm_prompt, parse_import_date
    data = request.get_json(silent=True) or {}
    now = datetime.now(timezone.utc)
    from_dt = parse_import_date(data.get('from_date')) or (now - timedelta(days=30))
    to_dt = parse_import_date(data.get('to_date')) or now
    txs = BankTransactionRepository.get_by_account(acc_id)
    return jsonify({'success': True, 'prompt': generate_llm_prompt(acc, txs, from_dt, to_dt)})


@banking_bp.route('/banking/accounts/<int:acc_id>/import/parse', methods=['POST'])
def import_parse_statement(acc_id: int):
    acc = BankAccountRepository.get_by_id(acc_id)
    if not acc:
        return jsonify({'success': False, 'error': 'Account not found'}), 404
    from app.services.bank_statement_import_service import (
        parse_uploaded_statement_file,
        detect_initial_header_offset,
        auto_detect_columns,
        build_parsed_rows,
        detect_duplicates,
    )
    import json

    if request.is_json:
        payload = request.get_json(silent=True) or {}
        if 'rows_to_recheck' in payload:
            rows = payload['rows_to_recheck'] or []
            existing = BankTransactionRepository.get_by_account(acc_id)
            detect_duplicates(rows, existing)
            return jsonify({'success': True, 'rows': rows})
        grid = payload.get('grid') or []
        header_offset = int(payload.get('header_offset') or 0)
        headers = grid[header_offset] if 0 <= header_offset < len(grid) else []
        col_map = payload.get('col_map') or auto_detect_columns(headers)
        type_overrides = payload.get('type_overrides') or {}
        built = build_parsed_rows(grid, header_offset, col_map, type_overrides, acc)
        return jsonify({
            'success': True,
            'headers': built['headers'],
            'col_map': col_map,
            'rows': built['rows'],
            'unique_raw_types': built['unique_raw_types'],
            'header_offset': header_offset,
        })

    f = request.files.get('file')
    if not f or not f.filename:
        return jsonify({'success': False, 'error': 'No file uploaded.'}), 400
    raw = f.read()
    sheet_name = request.form.get('sheet_name') or None
    try:
        parsed_file = parse_uploaded_statement_file(f.filename, raw, sheet_name=sheet_name)
        grid = parsed_file['grid']
        offset_raw = request.form.get('header_offset')
        header_offset = int(offset_raw) if (offset_raw is not None and offset_raw.isdigit()) else detect_initial_header_offset(grid)
        headers = grid[header_offset] if 0 <= header_offset < len(grid) else []
        col_map_raw = request.form.get('col_map_json')
        col_map = json.loads(col_map_raw) if col_map_raw else auto_detect_columns(headers)
        overrides_raw = request.form.get('type_overrides_json')
        type_overrides = json.loads(overrides_raw) if overrides_raw else {}
        built = build_parsed_rows(grid, header_offset, col_map, type_overrides, acc)
    except Exception as e:
        return jsonify({'success': False, 'error': str(e)}), 400
    return jsonify({
        'success': True,
        'filename': f.filename,
        'sheet_names': parsed_file['sheet_names'],
        'selected_sheet': parsed_file['selected_sheet'],
        'grid': grid,
        'header_offset': header_offset,
        'headers': built['headers'],
        'col_map': col_map,
        'rows': built['rows'],
        'unique_raw_types': built['unique_raw_types'],
    })


@banking_bp.route('/banking/accounts/<int:acc_id>/import/counterparty-matches', methods=['POST'])
def import_counterparty_matches(acc_id: int):
    from app.services.bank_statement_import_service import find_matching_unlinked_counterparty_txs
    payload = request.get_json(silent=True) or {}
    row = payload.get('row') or {}
    raw_cp_id = payload.get('counterparty_account_id')
    if not raw_cp_id:
        return jsonify({'success': True, 'matches': []})
    try:
        cp_id = int(raw_cp_id)
    except (TypeError, ValueError):
        return jsonify({'success': False, 'error': 'Invalid counterparty account.'}), 400
    if cp_id == acc_id:
        return jsonify({'success': True, 'matches': []})
    matches = find_matching_unlinked_counterparty_txs(row, cp_id)
    return jsonify({'success': True, 'matches': matches})


@banking_bp.route('/banking/accounts/<int:acc_id>/import/execute', methods=['POST'])
def import_execute_statement(acc_id: int):
    from app.services.bank_statement_import_service import execute_statement_import
    payload = request.get_json(silent=True) or {}
    rows = payload.get('rows') or []
    try:
        report = execute_statement_import(acc_id, rows)
        return jsonify({'success': True, 'report': report})
    except Exception as e:
        return jsonify({'success': False, 'error': str(e)}), 400


@banking_bp.route('/banking/accounts/<int:acc_id>/import/undo', methods=['POST'])
def import_undo_statement(acc_id: int):
    from app.services.bank_statement_import_service import undo_statement_import
    payload = request.get_json(silent=True) or {}
    deleted = undo_statement_import(
        payload.get('inserted_ids') or [],
        payload.get('linked_existing_transfers') or [],
    )
    return jsonify({'success': True, 'deleted_count': deleted})


# ==================== STATEMENT EXPORT (XLSX + LLM RECONCILIATION) ====================

@banking_bp.route('/banking/accounts/<int:acc_id>/export')
def export_statement_wizard(acc_id: int):
    acc = BankAccountRepository.get_by_id(acc_id)
    if not acc:
        flash("Bank account not found.", "danger")
        return redirect(url_for('banking.accounts_list'))
    from app.services.bank_statement_export_service import (
        compute_export_period,
        build_export_snapshot,
        generate_llm_reconciliation_prompt,
        default_export_filename,
    )
    now = datetime.now(timezone.utc)
    txs = BankTransactionRepository.get_by_account(acc_id)
    dated = [t['transaction_date'] for t in txs if t.get('transaction_date')]
    earliest = min(dated) if dated else (acc.get('opening_balance_date') or now)
    if acc.get('opening_balance_date') and acc['opening_balance_date'] < earliest:
        earliest = acc['opening_balance_date']
    years = sorted(list({d.year for d in dated} | {now.year, now.year - 1}), reverse=True)
    period_info = compute_export_period('monthly', year=now.year, month=now.month)
    snap = build_export_snapshot(acc, txs, period_info)
    prompt = generate_llm_reconciliation_prompt(acc, snap)
    accounts = BankAccountRepository.get_all(include_archived=False)
    return render_template(
        'banking/statement_export.html',
        account=acc,
        accounts=accounts,
        years=years,
        current_year=now.year,
        current_month=now.month,
        earliest_date=earliest.strftime('%Y-%m-%d'),
        today_date=now.strftime('%Y-%m-%d'),
        initial_snapshot=snap,
        initial_prompt=prompt,
        initial_filename=default_export_filename(acc, snap),
    )


@banking_bp.route('/banking/accounts/<int:acc_id>/export/preview', methods=['POST'])
def export_statement_preview(acc_id: int):
    acc = BankAccountRepository.get_by_id(acc_id)
    if not acc:
        return jsonify({'success': False, 'error': 'Account not found'}), 404
    from app.services.bank_statement_export_service import (
        compute_export_period,
        build_export_snapshot,
        generate_llm_reconciliation_prompt,
        default_export_filename,
    )
    d = request.get_json(silent=True) or {}
    p_info = compute_export_period(
        mode=d.get('mode', 'monthly'),
        year=d.get('year'),
        month=d.get('month'),
        yearly_basis=d.get('yearly_basis', 'fy'),
        start_str=d.get('start_date', ''),
        end_str=d.get('end_date', ''),
    )
    txs = BankTransactionRepository.get_by_account(acc_id)
    snap = build_export_snapshot(acc, txs, p_info)
    return jsonify({
        'success': True,
        'snapshot': snap,
        'prompt': generate_llm_reconciliation_prompt(acc, snap),
        'filename': default_export_filename(acc, snap),
    })


@banking_bp.route('/banking/accounts/<int:acc_id>/export/download')
def export_statement_download(acc_id: int):
    acc = BankAccountRepository.get_by_id(acc_id)
    if not acc:
        flash("Bank account not found.", "danger")
        return redirect(url_for('banking.accounts_list'))
    from app.services.bank_statement_export_service import (
        compute_export_period,
        build_export_snapshot,
        generate_xlsx_bytes,
        default_export_filename,
    )
    p_info = compute_export_period(
        mode=request.args.get('mode', 'monthly'),
        year=request.args.get('year', type=int),
        month=request.args.get('month', type=int),
        yearly_basis=request.args.get('yearly_basis', 'fy'),
        start_str=request.args.get('start_date', ''),
        end_str=request.args.get('end_date', ''),
    )
    txs = BankTransactionRepository.get_by_account(acc_id)
    snap = build_export_snapshot(acc, txs, p_info)
    xlsx_bytes = generate_xlsx_bytes(acc, snap)
    fname = default_export_filename(acc, snap)
    return Response(
        xlsx_bytes,
        mimetype='application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        headers={'Content-Disposition': f'attachment; filename="{fname}"'},
    )
