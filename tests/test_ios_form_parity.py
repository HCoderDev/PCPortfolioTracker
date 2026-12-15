import os
import shutil
import sqlite3
import tempfile
from datetime import datetime, timezone

from app import create_app
from app.db import get_db
from app.db_schema import ensure_schema
from app.repositories.analysis_repository import AnalysisRepository
from app.repositories.asset_repository import AssetRepository
from app.repositories.banking_repository import (
    BankAccountRepository,
    BankTransactionRepository,
    CreditCardRepository,
    CreditCardTransactionRepository,
    ExpenseCategoryRepository,
    ExpenseEntryRepository,
    FixedDepositRepository,
    PassiveIncomeEntryRepository,
)
from app.repositories.category_repository import CategoryRepository
from app.repositories.currency_repository import CurrencyRepository
from app.repositories.note_repository import NoteRepository
from app.repositories.reminder_repository import ReminderRepository
from app.repositories.transaction_repository import TransactionRepository
from app.services.banking_service import BankingCalculator, BankingService


def _app_client():
    app = create_app()
    app.config['TESTING'] = True
    return app, app.test_client()


def test_ios_and_pc_db_schema_interchangeability():
    sample_dbs = [
        r"H:\iPortfolioTracker-main\PortfolioTracker\DB\PortfolioTrackerBackup-2026-05-30.db",
        r"h:\PCPortfolioManager\Data\PortfolioTrackerBackup-2026-07-26.db",
    ]
    for src in sample_dbs:
        if not os.path.exists(src):
            continue
        tmp_dir = tempfile.mkdtemp()
        try:
            dst = os.path.join(tmp_dir, "copy.db")
            shutil.copy2(src, dst)
            conn = sqlite3.connect(dst)
            conn.row_factory = sqlite3.Row
            ensure_schema(conn)

            asset_cols = {r[1] for r in conn.execute("PRAGMA table_info(ZASSET);").fetchall()}
            for col in (
                'ZTARGETALLOCATIONRAW', 'ZEXTERNALCMPSYMBOLRAW', 'ZALIASESRAW', 'ZTICKERRAW',
                'ZINTERESTRATERAW', 'ZPOLICYNUMBERRAW', 'ZPRINCIPALAMOUNTRAW',
                'ZPREMIUMTERMYEARSRAW', 'ZPAYOUTFREQUENCYRAW', 'ZPREMIUMAMOUNTRAW',
                'ZMATURITYDATERAW', 'ZINSTITUTIONNAMERAW', 'ZISCOMPLETEDRAW',
            ):
                assert col in asset_cols, f"{col} missing in ZASSET for {src}"

            tx_cols = {r[1] for r in conn.execute("PRAGMA table_info(ZASSETTRANSACTION);").fetchall()}
            for col in ('ZISREINVESTED', 'ZREINVESTEDINTOASSETNAME', 'ZNOTES', 'ZRAWTYPERAW'):
                assert col in tx_cols, f"{col} missing in ZASSETTRANSACTION for {src}"

            cat_cols = {r[1] for r in conn.execute("PRAGMA table_info(ZCATEGORY);").fetchall()}
            for col in ('ZLASTUPDATEDDATE', 'ZLTCGTHRESHOLDMONTHS', 'ZPASSIVETRANSACTIONTYPESRAW', 'ZISBANK'):
                assert col in cat_cols, f"{col} missing in ZCATEGORY for {src}"
            conn.close()
        finally:
            shutil.rmtree(tmp_dir, ignore_errors=True)


def test_banking_transfer_withdraw_interest_fd_cc_and_expenses():
    app, client = _app_client()

    # 1. Create Bank Account & Cash in Hand Account (Quarterly default, no NRO/NRE)
    r_create1 = client.post('/banking/accounts/create', data={
        'account_type': 'Savings',
        'bank_name': 'HDFC TestBank',
        'nickname': 'Primary Savings',
        'opening_balance': '50000',
        'interest_rate': '3.5',
        'interest_calculation_frequency': 'Quarterly',
        'interest_credit_frequency': 'Quarterly',
        'account_holder': 'Test Holder',
        'notes': 'iOS compatible note',
    }, follow_redirects=False)
    assert r_create1.status_code == 302

    r_create2 = client.post('/banking/accounts/create', data={
        'account_type': 'Cash in Hand',
        'bank_name': 'Cash',
        'nickname': 'Wallet Cash',
        'opening_balance': '1000',
    }, follow_redirects=False)
    assert r_create2.status_code == 302

    with app.app_context():
        accs = BankAccountRepository.get_all()
        bank_acc = next(a for a in accs if a['bank_name'] == 'HDFC TestBank')
        cash_acc = next(a for a in accs if a.get('is_cash_in_hand') or a['account_type'] == 'Cash in Hand')
        assert bank_acc['interest_calculation_frequency'] == 'Quarterly'
        assert bank_acc['account_holder'] == 'Test Holder'
        bank_id = bank_acc['id']
        cash_id = cash_acc['id']

    # 2. Edit Bank Account with all iOS fields
    r_edit = client.post(f'/banking/accounts/{bank_id}/edit', data={
        'bank_name': 'HDFC TestBank',
        'nickname': 'Salary Main',
        'account_type': 'Salary',
        'status': 'Active',
        'ifsc': 'HDFC0001234',
        'branch': 'MG Road',
        'account_holder': 'Updated Holder',
        'interest_rate': '3.0',
        'interest_calculation_frequency': 'Monthly',
        'interest_credit_frequency': 'Half-yearly',
        'notes': 'Updated notes',
    }, follow_redirects=False)
    assert r_edit.status_code == 302
    with app.app_context():
        updated_acc = BankAccountRepository.get_by_id(bank_id)
        assert updated_acc['account_type'] == 'Salary'
        assert updated_acc['interest_calculation_frequency'] == 'Monthly'
        assert updated_acc['interest_credit_frequency'] == 'Half-yearly'

    # 3. Transfer to Bank / Between Accounts + Withdraw to Cash in Hand toggle
    r_tr = client.post('/banking/transfer', data={
        'source_account_id': str(bank_id),
        'destination_account_id': str(cash_id),
        'amount': '2500',
        'transaction_date': '2026-07-01',
        'description': 'ATM Transfer',
        'reference_number': 'UTR9991',
        'notes': 'Cash reserve',
    }, follow_redirects=False)
    assert r_tr.status_code == 302

    r_wd_cash = client.post(f'/banking/accounts/{bank_id}/transaction', data={
        'transaction_type': 'Withdrawal',
        'move_to_cash': '1',
        'amount': '1500',
        'transaction_date': '2026-07-02',
        'description': 'Counter cash withdrawal',
    }, follow_redirects=False)
    assert r_wd_cash.status_code == 302

    # 4. Interest Credit with TDS inside account_detail tx route + Manual Interest route
    r_int = client.post(f'/banking/accounts/{bank_id}/transaction', data={
        'transaction_type': 'Interest Credit',
        'amount': '500',
        'tds_amount': '50',
        'transaction_date': '2026-07-05',
        'reference_number': 'INT01',
        'notes': 'Q1 credit',
    }, follow_redirects=False)
    assert r_int.status_code == 302

    r_man_int = client.post('/banking/interest/add', data={
        'bank_account_id': str(bank_id),
        'income_type': 'Half-Yearly FD Interest',
        'gross_interest': '1200',
        'tds_amount': '120',
        'credit_date': '2026-07-10',
        'notes': 'Manual historical entry',
    }, follow_redirects=False)
    assert r_man_int.status_code == 302

    with app.app_context():
        txs = BankTransactionRepository.get_by_account(bank_id)
        bal = BankingCalculator.account_balance(updated_acc, txs)
        # 50000 - 2500 (transfer) - 1500 (move_to_cash) + 450 (500 gross - 50 tds) = 46450
        assert abs(bal - 46450.0) < 0.01
        entries = PassiveIncomeEntryRepository.get_all()
        assert any(e['income_type'] == 'Half-Yearly FD Interest' and abs(e['net_amount'] - 1080.0) < 0.01 for e in entries)

    # 5. Create Half-yearly FD + Maturity instruction ('Renew Principal Only')
    r_fd = client.post('/banking/fds/create', data={
        'bank_account_id': str(bank_id),
        'deposit_kind': 'Fixed Deposit (FD)',
        'fd_name': 'HDFC HalfYearly Parity FD',
        'principal_amount': '10000',
        'interest_rate': '7.0',
        'booking_date': '2026-01-01',
        'tenure_years': '1',
        'tenure_months': '0',
        'tenure_days': '0',
        'interest_type': 'Non-Cumulative',
        'compounding_frequency': 'Half-yearly',
        'payout_frequency': 'Half-yearly',
        'calculation_convention': 'Indian Bank Quarterly Compounding',
        'nominee': 'Test Nominee',
        'notes': 'FD parity',
    }, follow_redirects=False)
    assert r_fd.status_code == 302
    with app.app_context():
        fd = next(f for f in FixedDepositRepository.get_all() if f['fd_name'] == 'HDFC HalfYearly Parity FD')
        fd_id = fd['id']
        assert fd['compounding_frequency'] == 'Half-yearly'
        assert fd['nominee'] == 'Test Nominee'

    client.post(f'/banking/fds/{fd_id}/interest', data={
        'gross_interest': '350',
        'tds_amount': '0',
        'credit_date': '2026-07-01',
        'interest_kind': 'Periodic Payout',
        'credited_to_bank_account': '1',
        'notes': 'HY payout',
    }, follow_redirects=False)
    with app.app_context():
        entries = PassiveIncomeEntryRepository.get_all()
        assert any(e['linked_fd_uuid'] == fd['uuid'] and e['income_type'] == 'Half-Yearly FD Interest' for e in entries)

    # 6. Credit Card create, edit, tx add/edit/delete + Expense Category book.fill
    client.post('/expenses/categories/save', data={
        'name': 'Education Books',
        'icon_name': 'book.fill',
        'color_hex': '#0A84FF',
        'monthly_budget': '3000',
        'notes': 'Books & courses',
    }, follow_redirects=False)

    r_card = client.post('/banking/cards/create', data={
        'bank_account_id': str(bank_id),
        'card_name': 'Parity Visa Card',
        'last_four_digits': '4242',
        'credit_limit': '100000',
        'opening_outstanding': '0',
        'billing_cycle_day': '15',
        'payment_due_day': '5',
        'notes': 'Primary card',
    }, follow_redirects=False)
    assert r_card.status_code == 302
    with app.app_context():
        card = next(c for c in CreditCardRepository.get_all() if c['card_name'] == 'Parity Visa Card')
        card_id = card['id']
        book_cat = next(c for c in ExpenseCategoryRepository.get_all() if c['name'] == 'Education Books')
        assert book_cat['fa_icon'] == 'fa-solid fa-book'
        book_cat_id = book_cat['id']

    client.post(f'/banking/cards/{card_id}/edit', data={
        'card_name': 'Parity Visa Infinite',
        'last_four_digits': '4242',
        'credit_limit': '150000',
        'billing_cycle_day': '18',
        'payment_due_day': '8',
        'bank_account_id': str(bank_id),
        'status': 'Active',
        'notes': 'Upgraded limit',
    }, follow_redirects=False)

    client.post(f'/banking/cards/{card_id}/transaction', data={
        'transaction_type': 'Purchase',
        'amount': '1200',
        'transaction_date': '2026-07-08',
        'description': 'Bookstore Purchase',
        'merchant': 'Crossword',
        'mark_as_expense': '1',
        'expense_category_id': str(book_cat_id),
        'reference_number': 'POS11',
        'notes': 'Hardcover',
    }, follow_redirects=False)

    with app.app_context():
        cc_tx = CreditCardTransactionRepository.get_by_card(card_id)[0]
        cc_tx_id = cc_tx['id']
        linked_exp = ExpenseEntryRepository.find_by_credit_card_tx(cc_tx['uuid'])
        assert linked_exp is not None
        assert abs(linked_exp['amount'] - 1200.0) < 0.01

    client.post(f'/banking/cards/transactions/{cc_tx_id}/edit', data={
        'amount': '1450',
        'transaction_date': '2026-07-08',
        'description': 'Bookstore Purchase Edited',
        'merchant': 'Crossword',
        'mark_as_expense': '1',
        'expense_category_id': str(book_cat_id),
        'reference_number': 'POS11-ED',
        'notes': 'Updated price',
    }, follow_redirects=False)

    with app.app_context():
        linked_exp2 = ExpenseEntryRepository.find_by_credit_card_tx(cc_tx['uuid'])
        assert linked_exp2['title'] == 'Bookstore Purchase Edited'
        assert abs(linked_exp2['amount'] - 1450.0) < 0.01

    client.post(f'/banking/cards/transactions/{cc_tx_id}/delete', follow_redirects=False)
    with app.app_context():
        assert CreditCardTransactionRepository.get_by_id(cc_tx_id) is None
        assert ExpenseEntryRepository.find_by_credit_card_tx(cc_tx['uuid']) is None


def test_asset_duplicate_price_fix_sip_bulk_category_preserve_and_forms():
    app, client = _app_client()

    # 1. Create Category with Passive Types & Last Updated Date, then edit from detail modal fields
    client.post('/categories/add', data={
        'name': 'US Stocks Parity',
        'currency_code': 'USD',
        'last_inr_exchange_rate': '84.0',
        'convert_to_inr': '1',
        'is_individual_equity': '1',
        'target_allocation': '25',
        'ltcg_threshold_months': '24',
        'passive_types': ['DIVIDEND'],
    }, follow_redirects=False)

    with app.app_context():
        cat = next(c for c in CategoryRepository.get_all() if c['name'] == 'US Stocks Parity')
        cat_id = cat['id']

    # Editing category without passive_types field must preserve existing passive_types!
    client.post(f'/categories/edit/{cat_id}', data={
        'name': 'US Stocks Parity',
        'currency_code': 'USD',
        'last_inr_exchange_rate': '85.0',
        'target_allocation': '30',
        'ltcg_threshold_months': '24',
        'is_individual_equity': '1',
    }, follow_redirects=False)

    with app.app_context():
        cat_after = CategoryRepository.get_by_id(cat_id)
        assert 'DIVIDEND' in (cat_after.get('passive_transaction_types_raw') or '')
        assert cat_after['convert_to_inr'] is True

    # 2. Add Contract Asset with non-zero balance (single current_price field disabled for hidden group)
    client.post('/assets/add', data={
        'holding_type': 'bankBalance',
        'category_id': str(cat_id),
        'name': 'Parity Contract Balance',
        'institution_name': 'ICICI',
        'current_price': '75000',
    }, follow_redirects=False)

    with app.app_context():
        c_asset = next(a for a in AssetRepository.get_all() if a['name'] == 'Parity Contract Balance')
        assert abs(c_asset['current_price'] - 75000.0) < 0.01

    # 3. Add Market Asset, test set_as_current_price & /transactions/add-bulk SIP generation
    client.post('/assets/add', data={
        'holding_type': 'investment',
        'category_id': str(cat_id),
        'name': 'Parity Equity Asset',
        'ticker': 'PARITY',
        'current_price': '100',
    }, follow_redirects=False)

    with app.app_context():
        m_asset = next(a for a in AssetRepository.get_all() if a['name'] == 'Parity Equity Asset')
        m_id = m_asset['id']

    client.post('/transactions/add', data={
        'asset_id': str(m_id),
        'type': 'BUY',
        'date': '2026-01-10',
        'units': '5',
        'price_per_unit': '125',
        'inr_exchange_rate': '85.5',
        'set_as_current_price': '1',
        'notes': 'Initial lot',
    }, follow_redirects=False)

    with app.app_context():
        assert abs(AssetRepository.get_by_id(m_id)['current_price'] - 125.0) < 0.01

    r_bulk = client.post('/transactions/add-bulk', data={
        'asset_id': str(m_id),
        'type': 'BUY',
        'frequency': 'Monthly',
        'day_of_month': '5',
        'start_date': '2026-02-01',
        'end_date': '2026-04-30',
        'entry_method': 'amount',
        'installment_amount': '500',
        'price_per_unit': '100',
        'inr_exchange_rate': '86.0',
    }, follow_redirects=False)
    assert r_bulk.status_code == 302

    with app.app_context():
        txs = TransactionRepository.get_by_asset(m_id)
        # 1 initial + 3 monthly SIPs (Feb 5, Mar 5, Apr 5)
        assert len(txs) == 4
        assert any(abs(t['units'] - 5.0) < 0.01 and abs((t['inr_exchange_rate'] or 0) - 86.0) < 0.01 for t in txs)

    # 4. Notes edit, Reminders edit, StockValueAnalysis price_to_sales & investment_period, Currencies CRUD
    client.post('/notes/add', data={
        'asset_id': str(m_id),
        'title': 'Initial Note',
        'description': 'Body 1',
        'date': '2026-07-01',
    }, follow_redirects=False)
    with app.app_context():
        note = [n for n in NoteRepository.get_by_asset(m_id) if n['title'] == 'Initial Note'][0]
        note_id = note['id']
    client.post(f'/notes/edit/{note_id}', data={
        'title': 'Updated Note',
        'description': 'Body 2',
        'date': '2026-07-02',
    }, follow_redirects=False)
    with app.app_context():
        note2 = [n for n in NoteRepository.get_by_asset(m_id) if n['id'] == note_id][0]
        assert note2['title'] == 'Updated Note'

    client.post('/reminders/add', data={
        'asset_id': str(m_id),
        'title': 'Initial Rem',
        'notes': 'Note A',
        'event_date': '2026-08-01T10:30',
    }, follow_redirects=False)
    with app.app_context():
        rem = [r for r in ReminderRepository.get_by_asset(m_id) if r['title'] == 'Initial Rem'][0]
        rem_id = rem['id']
    client.post(f'/reminders/edit/{rem_id}', data={
        'asset_id': str(m_id),
        'title': 'Updated Rem',
        'notes': 'Note B',
        'event_date': '2026-08-02T14:00',
        'is_completed': '1',
    }, follow_redirects=False)
    with app.app_context():
        rem2 = [r for r in ReminderRepository.get_by_asset(m_id) if r['id'] == rem_id][0]
        assert rem2['title'] == 'Updated Rem'
        assert rem2['is_completed'] is True

    client.post(f'/analysis/value/{m_id}', data={
        'industry': 'Tech',
        'cmp': '125',
        'intrinsic_pe': '20',
        'industry_pe': '22',
        'book_value': '30',
        'debt_to_equity': '0.2',
        'price_to_sales': '4.5',
        'free_cash_flow': '500',
        'fcf_ratio': '85',
        'best_case_pe': '25',
        'consensus_growth_rate': '15',
        'consensus_div_payout_ratio': '10',
        'investment_period': '5',
        'eps_values_string': '10,8,6,5',
        'dps_values_string': '1,0.8,0.6,0.5',
    }, follow_redirects=False)
    with app.app_context():
        val_a = AnalysisRepository.get_stock_value_analysis(m_id)
        assert abs(val_a['price_to_sales'] - 4.5) < 0.01
        assert val_a['investment_period'] == 5

    # Currencies add, update, delete
    client.post('/currencies/add', data={'code': 'GBP', 'exchange_rate': '106.5', 'is_default': '1'}, follow_redirects=False)
    with app.app_context():
        gbp = CurrencyRepository.get_by_code('GBP')
        assert gbp is not None and gbp['is_default'] is True
        gbp_id = gbp['id']
    client.post(f'/currencies/update/{gbp_id}', data={'code': 'GBP', 'exchange_rate': '107.0'}, follow_redirects=False)
    client.post('/currencies/add', data={'code': 'INR', 'exchange_rate': '1.0', 'is_default': '1'}, follow_redirects=False)
    client.post(f'/currencies/delete/{gbp_id}', follow_redirects=False)
    with app.app_context():
        assert CurrencyRepository.get_by_code('GBP') is None
        # Ensure INR stays default
        inr = CurrencyRepository.get_by_code('INR')
        assert inr['is_default'] is True

    # Ensure key pages render 200 without Jinja/UndefinedError regressions
    for route in (
        '/banking',
        '/banking/accounts',
        '/banking/transactions',
        '/banking/fds',
        '/banking/cards',
        '/expenses',
        '/banking/interest',
        '/assets',
        f'/assets/{m_id}',
        f'/categories/{cat_id}',
        f'/analysis/value/{m_id}',
        '/currencies',
        '/notes',
        '/reminders',
    ):
        resp = client.get(route)
        assert resp.status_code == 200, f"GET {route} returned {resp.status_code}"
