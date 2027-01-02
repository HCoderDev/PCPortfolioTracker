import io
import json
import re
import sqlite3
from datetime import datetime, timezone
import openpyxl
import pytest
from app import create_app
from app.repositories.app_idea_repository import AppIdeaRepository
from app.repositories.asset_repository import AssetRepository
from app.repositories.banking_repository import (
    BankAccountRepository,
    BankTransactionRepository,
    CreditCardRepository,
    CreditCardTransactionRepository,
    ExpenseCategoryRepository,
    ExpenseEntryRepository,
    FixedDepositRepository,
)
from app.repositories.broker_repository import BrokerRepository
from app.repositories.buy_decision_repository import BuyDecisionRepository
from app.repositories.category_repository import CategoryRepository
from app.repositories.currency_repository import CurrencyRepository
from app.repositories.note_repository import NoteRepository
from app.repositories.reminder_repository import ReminderRepository
from app.repositories.snapshot_repository import SnapshotRepository
from app.repositories.transaction_repository import TransactionRepository


@pytest.fixture()
def client_and_app():
    app = create_app()
    app.config['TESTING'] = True
    return app.test_client(), app


def _assert_ok(res):
    assert res.status_code in (200, 302), f"Unexpected status {res.status_code}: {res.data[:300]}"
    return res


def test_dashboard_and_core_read_routes(client_and_app):
    client, _ = client_and_app
    get_routes = [
        '/',
        '/dashboard',
        '/dashboard?currency=USD',
        '/categories',
        '/assets',
        '/assets?type=investment&recency=active&hide_sold=1&sort=value_desc&currency=USD',
        '/assets?type=contract&sort=gain_pct_desc',
        '/assets/bulk-update',
        '/flows',
        '/passive-income',
        '/passive-income?period=yearly&year=2026&filter=dividends',
        '/passive-income?period=lifetime&view=calendar',
        '/passive-income?period=custom&start_date=01-01-2026&end_date=31-12-2026&q=a',
        '/reminders',
        '/reminders?status=completed',
        '/reminders?status=all',
        '/fi-tracker',
        '/import',
        '/rebalancer',
        '/tax-planner',
        '/analysis/merger',
        '/snapshots',
        '/brokers',
        '/currencies',
        '/currencies/bulk-exchange-rates',
        '/settings',
        '/export',
        '/notes',
        '/app-ideas',
        '/buy-decision-helper',
        '/cmp-diagnostics',
        '/banking',
        '/banking/accounts',
        '/banking/accounts?status=archived',
        '/banking/transactions',
        '/banking/fds',
        '/banking/fds?status=closed',
        '/banking/maturity-calendar',
        '/banking/cards',
        '/expenses',
        '/expenses?period=yearly&year=2026',
        '/expenses?period=decadely&decade=2026',
        '/banking/interest',
        '/banking/diagnostics',
    ]
    for url in get_routes:
        res = client.get(url)
        assert res.status_code == 200, f"GET {url} failed with {res.status_code}"


def test_categories_subcategories_assets_transactions_and_rebalancer_e2e(client_and_app):
    client, app = client_and_app
    cat_id = None
    bank_cat_id = None
    broker_id = None
    curr_code = 'ZZT'
    curr_id = None
    try:
        # Broker & Currency CRUD
        _assert_ok(client.post('/brokers/add', data={'name': 'E2E Test Broker'}))
        with app.app_context():
            broker_id = next(b['id'] for b in BrokerRepository.get_all() if b['name'] == 'E2E Test Broker')

        _assert_ok(client.post('/currencies/add', data={'code': curr_code, 'exchange_rate': '85.5'}))
        with app.app_context():
            curr = CurrencyRepository.get_by_code(curr_code)
            assert curr is not None and curr['exchange_rate'] == 85.5
            curr_id = curr['id']
        _assert_ok(client.post(f'/currencies/update/{curr_id}', data={'code': curr_code, 'exchange_rate': '86.0'}))

        # Create regular equity category with DD-MM-YYYY date (Flatpickr format)
        _assert_ok(client.post('/categories/add', data={
            'name': 'E2E US Equity',
            'currency_code': curr_code,
            'last_inr_exchange_rate': '86.0',
            'convert_to_inr': '1',
            'is_individual_equity': '1',
            'target_allocation': '25',
            'ltcg_threshold_months': '24',
            'track_last_updated': '1',
            'last_updated_date': '15-11-2026',
            'has_passive_types_field': '1',
            'passive_types': ['DIVIDEND'],
        }))
        # Create bank category
        _assert_ok(client.post('/categories/add', data={
            'name': 'E2E Bank Cat',
            'currency_code': 'INR',
            'is_bank': '1',
            'target_allocation': '10',
        }))
        with app.app_context():
            cats = CategoryRepository.get_all()
            cat = next(c for c in cats if c['name'] == 'E2E US Equity')
            cat_id = cat['id']
            bank_cat = next(c for c in cats if c['name'] == 'E2E Bank Cat')
            bank_cat_id = bank_cat['id']
            assert cat['last_updated_date'].strftime('%Y-%m-%d') == '2026-11-15'
            assert bank_cat['is_bank'] is True

        # Rebalancer save must NOT clobber is_bank or last_updated_date!
        _assert_ok(client.post('/rebalancer/config', data={
            f'target_{cat_id}': '30',
            f'target_{bank_cat_id}': '15',
        }))
        with app.app_context():
            cat_after = CategoryRepository.get_by_id(cat_id)
            bank_cat_after = CategoryRepository.get_by_id(bank_cat_id)
            assert cat_after['target_allocation'] == 30.0
            assert cat_after['last_updated_date'] is not None
            assert bank_cat_after['is_bank'] is True
            assert bank_cat_after['target_allocation'] == 15.0

        # Subcategory add & targets
        _assert_ok(client.post('/subcategories/add', data={'category_id': str(cat_id), 'name': 'Mega Cap'}))
        with app.app_context():
            sub_id = CategoryRepository.get_subcategories(cat_id)[0]['id']

        # Category detail sorts + passive rules + last_updated AJAX
        for sort_opt in ('investedDesc', 'investedAsc', 'nameAsc', 'nameDesc', 'currentValueDesc', 'gainLossDesc', 'xirrDesc'):
            assert client.get(f'/categories/{cat_id}?sort={sort_opt}&currency=INR&xirr_mode=active').status_code == 200
        assert client.get(f'/categories/allowed-passive-types/{cat_id}').status_code == 200
        _assert_ok(client.post(f'/categories/update-passive-rules/{cat_id}', data={'passive_types': ['DIVIDEND', 'INTEREST']}))
        r_lu = client.post(f'/categories/update-last-updated/{cat_id}', data={'action': 'custom', 'last_updated_date': '20-12-2026'}, headers={'X-Requested-With': 'XMLHttpRequest'})
        assert r_lu.status_code == 200 and r_lu.get_json()['status'] == 'success'

        # Create market asset + contract asset + brokerCash asset
        _assert_ok(client.post('/assets/add', data={
            'name': 'E2E Stock A',
            'ticker': 'E2EA',
            'current_price': '120.0',
            'category_id': str(cat_id),
            'subcategory_id': str(sub_id),
            'tax_country': 'USA',
            'tax_asset_type': 'equity',
            'holding_type': 'investment',
            'target_allocation': '100',
        }))
        _assert_ok(client.post('/assets/add', data={
            'name': 'E2E Cash Wallet',
            'current_price': '5000.0',
            'category_id': str(cat_id),
            'holding_type': 'brokerCash',
            'broker_id': str(broker_id),
        }))
        with app.app_context():
            cat_assets = AssetRepository.get_by_category(cat_id)
            stock_a = next(a for a in cat_assets if a['name'] == 'E2E Stock A')
            cash_w = next(a for a in cat_assets if a['name'] == 'E2E Cash Wallet')

        # Save subcategory & asset targets
        _assert_ok(client.post(f'/categories/{cat_id}/save-targets', data={
            f'subcat_target_{sub_id}': '100',
            f'asset_target_{stock_a["id"]}': '100',
        }))

        # Edit asset & clear subcategory
        _assert_ok(client.post(f'/assets/edit/{stock_a["id"]}', data={
            'name': 'E2E Stock A Edited',
            'current_price': '125.0',
            'category_id': str(cat_id),
            'subcategory_id': '',
        }))
        with app.app_context():
            assert AssetRepository.get_by_id(stock_a['id'])['subcategory_id'] is None

        # Transactions: BUY, bulk SIP (amount + units), DIVIDEND, SELL + reinvestment toggle, edit, delete
        _assert_ok(client.post('/transactions/add', data={
            'asset_id': str(stock_a['id']),
            'type': 'BUY',
            'raw_type': 'BUY',
            'units': '10',
            'price_per_unit': '100',
            'date': '10-01-2026',
            'broker_id': str(broker_id),
            'notes': 'Initial lot',
        }))
        r_bulk = client.post('/transactions/add-bulk', json={
            'asset_id': stock_a['id'],
            'type': 'BUY',
            'raw_type': 'BUY',
            'frequency': 'Monthly',
            'day_of_month': 5,
            'start_date': '01-02-2026',
            'end_date': '15-04-2026',
            'entry_method': 'amount',
            'installment_amount': 1000.0,
            'price_per_unit': 100.0,
        })
        assert r_bulk.status_code == 200 and r_bulk.get_json()['count'] == 3

        _assert_ok(client.post('/transactions/add', data={
            'asset_id': str(stock_a['id']),
            'type': 'DIVIDEND',
            'raw_type': 'DIVIDEND',
            'price_per_unit': '50',
            'date': '01-06-2026',
        }))
        r_sell = client.post('/transactions/add', json={
            'asset_id': stock_a['id'],
            'type': 'SELL',
            'raw_type': 'SELL',
            'units': 5,
            'price_per_unit': 130,
            'date': '01-12-2026',
            'is_reinvested': 'false',
        })
        sell_id = r_sell.get_json()['id']
        r_re = client.post(f'/transactions/reinvest/{sell_id}', json={'is_reinvested': 'true'})
        assert r_re.status_code == 200 and r_re.get_json()['is_reinvested'] is True

        # Update balance on cash wallet (with & without value txs)
        _assert_ok(client.post('/transactions/add', data={
            'asset_id': str(cash_w['id']),
            'type': 'BUY',
            'raw_type': 'DEPOSIT',
            'units': '1',
            'price_per_unit': '5000',
            'date': '01-01-2026',
        }))
        r_bal = client.post(f'/assets/update-balance/{cash_w["id"]}', data={'current_balance': '7500'}, headers={'X-Requested-With': 'XMLHttpRequest'})
        assert r_bal.status_code == 200 and r_bal.get_json()['success'] is True

        # Asset detail renders cleanly
        assert client.get(f'/assets/{stock_a["id"]}').status_code == 200
        assert client.get(f'/assets/{cash_w["id"]}').status_code == 200

        # Bulk price update & bulk exchange rate update
        _assert_ok(client.post('/assets/bulk-update', data={f'price_{stock_a["id"]}': '135.0'}))
        with app.app_context():
            tx_first = TransactionRepository.get_by_asset(stock_a['id'])[0]
        _assert_ok(client.post('/currencies/bulk-exchange-rates', data={f'rate_{tx_first["id"]}': '87.0'}))

        # Value Analysis, DCF, Stock Split
        _assert_ok(client.post(f'/analysis/value/{stock_a["id"]}', data={'cmp': '135', 'intrinsic_pe': '20', 'eps_values_string': '5,6,7'}))
        _assert_ok(client.post(f'/analysis/dcf/{stock_a["id"]}', data={'cmp': '135', 'starting_fcf': '1000', 'growth_rate': '10', 'discount_rate': '12', 'terminal_growth': '3', 'shares': '100'}))
        _assert_ok(client.post(f'/analysis/split/{stock_a["id"]}', data={'split_ratio_new': '2', 'split_ratio_old': '1'}))
        # Invalid 0 split must not crash
        _assert_ok(client.post(f'/analysis/split/{stock_a["id"]}', data={'split_ratio_new': '0', 'split_ratio_old': '1'}))

        # Snapshot creation & view
        res_snap = client.post('/snapshots/create', data={'note': 'E2E Snapshot'})
        assert res_snap.status_code in (200, 302)
    finally:
        with app.app_context():
            if cat_id:
                for a in AssetRepository.get_by_category(cat_id):
                    AssetRepository.delete(a['id'])
                CategoryRepository.delete(cat_id)
            if bank_cat_id:
                for ba in BankAccountRepository.get_by_category(bank_cat_id):
                    BankAccountRepository.delete(ba['id'])
                CategoryRepository.delete(bank_cat_id)
            if broker_id:
                BrokerRepository.delete(broker_id)
            if curr_id:
                CurrencyRepository.delete(curr_id)


def test_company_merger_and_import_wizard_and_export_e2e(client_and_app):
    client, app = client_and_app
    cat_id = None
    src_id = None
    tgt_id = None
    try:
        with app.app_context():
            cat_id = CategoryRepository.create({'name': 'E2E Merger Cat', 'currency_code': 'INR', 'is_individual_equity': True})
            src_id = AssetRepository.create({'name': 'E2E Source Corp', 'ticker': 'ESRC', 'current_price': 100.0, 'category_id': cat_id, 'holding_type': 'investment'})
            tgt_id = AssetRepository.create({'name': 'E2E Target Corp', 'ticker': 'ETGT', 'current_price': 200.0, 'category_id': cat_id, 'holding_type': 'investment'})
            TransactionRepository.create({'asset_id': src_id, 'type': 'BUY', 'raw_type': 'BUY', 'units': 10.0, 'price_per_unit': 90.0, 'date': datetime(2025, 1, 1, tzinfo=timezone.utc)})

        # Merger preview with DD-MM-YYYY date
        r_prev = client.post('/analysis/merger/preview', json={
            'source_asset_id': src_id,
            'target_mode': 'existing',
            'target_asset_id': tgt_id,
            'merger_date': '15-06-2026',
            'source_shares': 2,
            'target_shares': 1,
            'fractional_handling': 'keepExact',
        })
        assert r_prev.status_code == 200 and r_prev.get_json()['preview'] is not None

        # Merger execute
        _assert_ok(client.post('/analysis/merger', data={
            'source_asset_id': str(src_id),
            'target_mode': 'existing',
            'target_asset_id': str(tgt_id),
            'merger_date': '15-06-2026',
            'source_shares': '2',
            'target_shares': '1',
            'fractional_handling': 'keepExact',
            'create_merger_summary_note': '1',
        }))

        # Import wizard CSV + XLSX
        csv_bytes = b"Asset,Type,Date,Units,Price,Notes\nETGT,BUY,01-07-2026,2,210,CSV import\n"
        _assert_ok(client.post('/import/process', data={'file': (io.BytesIO(csv_bytes), 'trades.csv')}, content_type='multipart/form-data'))

        wb = openpyxl.Workbook()
        ws = wb.active
        ws.append(['Asset', 'Type', 'Date', 'Units', 'Price', 'Notes'])
        ws.append(['ETGT', 'BUY', '02-07-2026', 3, 215, 'XLSX import'])
        xbuf = io.BytesIO()
        wb.save(xbuf)
        xbuf.seek(0)
        _assert_ok(client.post('/import/process', data={'file': (xbuf, 'trades.xlsx')}, content_type='multipart/form-data'))

        with app.app_context():
            txs = TransactionRepository.get_by_asset(tgt_id)
            assert any('XLSX import' in (t.get('notes') or '') for t in txs)

        # CSV exports & DB download & invalid DB import rejection
        assert client.get('/export/csv/transactions').status_code == 200
        assert client.get('/export/csv/assets').status_code == 200
        r_db = client.get('/export/db/download')
        assert r_db.status_code == 200 and r_db.data.startswith(b'SQLite format 3\x00')
        r_bad = client.post('/export/db/import', data={'db_file': (io.BytesIO(b'not sqlite'), 'bad.db')}, content_type='multipart/form-data', follow_redirects=True)
        assert r_bad.status_code == 200 and b'not a valid SQLite' in r_bad.data
    finally:
        with app.app_context():
            for aid in (src_id, tgt_id):
                if aid:
                    AssetRepository.delete(aid)
            if cat_id:
                CategoryRepository.delete(cat_id)


def test_banking_fds_cards_expenses_import_export_e2e(client_and_app):
    client, app = client_and_app
    acc1_id = None
    acc2_id = None
    fd_ids = []
    card_id = None
    exp_cat_id = None
    try:
        # Create two bank accounts
        _assert_ok(client.post('/banking/accounts/create', data={
            'bank_name': 'E2E Bank A',
            'nickname': 'Primary',
            'account_type': 'Savings',
            'opening_balance': '100000',
            'opening_balance_date': '01-01-2026',
            'interest_rate': '3.5',
        }))
        _assert_ok(client.post('/banking/accounts/create', data={
            'bank_name': 'E2E Bank B',
            'nickname': 'Secondary',
            'account_type': 'Savings',
            'opening_balance': '50000',
            'opening_balance_date': '01-01-2026',
        }))
        with app.app_context():
            accs = BankAccountRepository.get_all()
            acc1 = next(a for a in accs if a['bank_name'] == 'E2E Bank A')
            acc2 = next(a for a in accs if a['bank_name'] == 'E2E Bank B')
            acc1_id, acc2_id = acc1['id'], acc2['id']

        assert client.get(f'/banking/accounts/{acc1_id}').status_code == 200
        _assert_ok(client.post(f'/banking/accounts/{acc1_id}/edit', data={'bank_name': 'E2E Bank A', 'nickname': 'Primary Updated', 'account_type': 'Savings', 'opening_balance': '100000'}))
        _assert_ok(client.post(f'/banking/accounts/{acc1_id}/archive'))
        _assert_ok(client.post(f'/banking/accounts/{acc1_id}/archive'))

        # Transactions, salary toggle, transfer, withdraw cash, edit & unlink
        _assert_ok(client.post(f'/banking/accounts/{acc1_id}/transaction', data={
            'transaction_type': 'Salary / Income Credit',
            'amount': '80000',
            'transaction_date': '01-02-2026',
            'description': 'Feb Salary',
        }))
        _assert_ok(client.post(f'/banking/accounts/{acc1_id}/interest', data={
            'gross_interest': '1000',
            'tds_amount': '100',
            'credit_date': '31-03-2026',
        }))
        _assert_ok(client.post('/banking/transfer', data={
            'source_account_id': str(acc1_id),
            'destination_account_id': str(acc2_id),
            'amount': '10000',
            'transaction_date': '05-02-2026',
            'description': 'Fund transfer',
        }))
        _assert_ok(client.post('/banking/withdraw-cash', data={
            'source_account_id': str(acc1_id),
            'amount': '2000',
            'transaction_date': '06-02-2026',
        }))

        with app.app_context():
            sal_tx = next(t for t in BankTransactionRepository.get_by_account(acc1_id) if t['description'] == 'Feb Salary')
        r_sal = client.post(f'/banking/transactions/{sal_tx["id"]}/toggle-salary', json={'is_salary': False})
        assert r_sal.status_code == 200 and r_sal.get_json()['is_salary'] is False
        r_sal2 = client.post(f'/banking/transactions/{sal_tx["id"]}/toggle-salary', json={'is_salary': True})
        assert r_sal2.status_code == 200 and r_sal2.get_json()['is_salary'] is True

        # Statement Import (parse CSV, matching peers, execute, undo, bad file error)
        csv_stmt = (
            "Date,Type,Direction,Amount,TDS,Description,Reference,Notes\n"
            "2026-03-01,UPI / Online Transfer Out,Debit,500.00,0,Grocery Mart,UTR-E2E-1,Snacks\n"
            "2026-03-02,Interest Credit,Credit,400.00,40.00,Q4 Bank Interest,INT-E2E-1,Interest\n"
        )
        r_parse = client.post(
            f'/banking/accounts/{acc1_id}/import/parse',
            data={'file': (io.BytesIO(csv_stmt.encode('utf-8')), 'stmt.csv')},
            content_type='multipart/form-data',
        )
        assert r_parse.status_code == 200
        parsed_rows = r_parse.get_json()['rows']
        assert len(parsed_rows) == 2

        r_bad_parse = client.post(
            f'/banking/accounts/{acc1_id}/import/parse',
            data={'file': (io.BytesIO(b'not-an-xlsx'), 'broken.xlsx')},
            content_type='multipart/form-data',
        )
        assert r_bad_parse.status_code == 400 and r_bad_parse.get_json()['success'] is False

        r_exec = client.post(f'/banking/accounts/{acc1_id}/import/execute', json={'rows': parsed_rows})
        assert r_exec.status_code == 200 and r_exec.get_json()['report']['imported_count'] == 2
        rep = r_exec.get_json()['report']
        r_undo = client.post(f'/banking/accounts/{acc1_id}/import/undo', json={'inserted_ids': rep['inserted_ids']})
        assert r_undo.status_code == 200 and r_undo.get_json()['deleted_count'] == 2

        # Statement Export preview + XLSX download
        assert client.get(f'/banking/accounts/{acc1_id}/export').status_code == 200
        r_ep = client.post(f'/banking/accounts/{acc1_id}/export/preview', json={'mode': 'custom', 'start_date': '01-01-2026', 'end_date': '31-12-2026'})
        assert r_ep.status_code == 200 and r_ep.get_json()['success'] is True
        r_ed = client.get(f'/banking/accounts/{acc1_id}/export/download?mode=yearly&year=2026&yearly_basis=cy')
        assert r_ed.status_code == 200 and r_ed.data[:2] == b'PK'

        # Fixed Deposit + RD + Quote + Maturity Renewal + Duplicate Check
        _assert_ok(client.post('/banking/fds/create', data={
            'bank_account_id': str(acc1_id),
            'fd_name': 'E2E FD 1',
            'deposit_kind': 'Fixed Deposit (FD)',
            'principal_amount': '20000',
            'booking_date': '01-01-2026',
            'tenure_years': '1',
            'interest_rate': '7.5',
            'deduct_from_bank_balance': '1',
        }))
        with app.app_context():
            fd1 = next(f for f in FixedDepositRepository.get_by_account(acc1_id) if f['fd_name'] == 'E2E FD 1')
            fd_ids.append(fd1['id'])
        assert client.get(f'/banking/fds/{fd1["id"]}').status_code == 200
        assert client.get(f'/banking/fds/{fd1["id"]}/maturity-quote?execution_date=01-07-2026&is_premature=1&penalty_rate=1.0').status_code == 200
        _assert_ok(client.post(f'/banking/fds/{fd1["id"]}/confirmed-maturity', data={'bank_confirmed_maturity_amount': '21600'}))
        _assert_ok(client.post(f'/banking/fds/{fd1["id"]}/interest', data={'gross_interest': '500', 'tds_amount': '50', 'credit_date': '01-04-2026'}))
        _assert_ok(client.post(f'/banking/fds/{fd1["id"]}/execute-maturity', data={
            'instruction_type': 'Renew Principal + Interest',
            'execution_date': '01-01-2027',
            'new_fd_name': 'E2E FD 1 Renewed',
            'new_interest_rate': '7.75',
            'new_tenure_years': '1',
        }))
        with app.app_context():
            for f in FixedDepositRepository.get_by_account(acc1_id):
                if f['id'] not in fd_ids:
                    fd_ids.append(f['id'])

        # Credit Card + Transactions + Bill Pay
        _assert_ok(client.post('/banking/cards/create', data={
            'bank_account_id': str(acc1_id),
            'card_name': 'E2E Platinum Card',
            'last_four_digits': '4242',
            'credit_limit': '100000',
            'opening_outstanding': '1000',
        }))
        with app.app_context():
            card = next(c for c in CreditCardRepository.get_all() if c['card_name'] == 'E2E Platinum Card')
            card_id = card['id']
        _assert_ok(client.post(f'/banking/cards/{card_id}/transaction', data={
            'transaction_type': 'Purchase',
            'amount': '2500',
            'transaction_date': '10-03-2026',
            'description': 'Online Purchase',
            'mark_as_expense': '1',
        }))
        assert client.get(f'/banking/cards/{card_id}').status_code == 200
        _assert_ok(client.post(f'/banking/cards/{card_id}/pay-bill', data={
            'bank_account_id': str(acc1_id),
            'amount': '2000',
            'payment_date': '15-03-2026',
        }))

        # Expense Category + Standalone Expense
        _assert_ok(client.post('/expenses/categories/save', data={'name': 'E2E Dining', 'monthly_budget': '5000'}))
        with app.app_context():
            exp_cat_id = next(c['id'] for c in ExpenseCategoryRepository.get_all() if c['name'] == 'E2E Dining')
        _assert_ok(client.post('/expenses/create', data={
            'title': 'E2E Dinner',
            'amount': '750',
            'expense_date': '18-03-2026',
            'expense_category_id': str(exp_cat_id),
            'payment_source': 'Cash in Hand',
        }))
    finally:
        with app.app_context():
            for e in ExpenseEntryRepository.get_all():
                if e['title'] in ('E2E Dinner', 'Online Purchase'):
                    ExpenseEntryRepository.delete(e['id'])
            if exp_cat_id:
                ExpenseCategoryRepository.delete(exp_cat_id)
            if card_id:
                CreditCardRepository.delete(card_id)
            for fid in fd_ids:
                FixedDepositRepository.delete(fid)
            if acc1_id:
                BankAccountRepository.delete(acc1_id)
            if acc2_id:
                BankAccountRepository.delete(acc2_id)


def test_notes_reminders_buy_decision_fi_settings_e2e(client_and_app):
    client, app = client_and_app
    note_id = None
    rem_id = None
    hd_id = None
    try:
        # Notes CRUD
        _assert_ok(client.post('/notes/add', data={'title': 'E2E Thesis Note', 'description': 'Hold long term', 'date': '12-12-2026'}))
        with app.app_context():
            note_id = next(n['id'] for n in NoteRepository.get_all() if n['title'] == 'E2E Thesis Note')
        _assert_ok(client.post(f'/notes/edit/{note_id}', data={'title': 'E2E Thesis Note v2', 'description': 'Updated thesis', 'date': '13-12-2026'}))

        # Reminders CRUD
        _assert_ok(client.post('/reminders/add', data={'title': 'E2E Reminder', 'event_date': '20-12-2026', 'notes': 'Review'}))
        with app.app_context():
            rem_id = next(r['id'] for r in ReminderRepository.get_all() if r['title'] == 'E2E Reminder')
        _assert_ok(client.post(f'/reminders/toggle/{rem_id}', data={'is_completed': '1'}))
        _assert_ok(client.post(f'/reminders/edit/{rem_id}', data={'title': 'E2E Reminder v2', 'event_date': '21-12-2026', 'is_completed': '1'}))

        # Buy Decision Helper CRUD
        _assert_ok(client.post('/buy-decision-helper/save', data={
            'name': 'E2E Watchlist Stock',
            'ticker': 'E2EW',
            'current_price': '100',
            'currency_code': 'INR',
            'strong_buy_price': '80',
            'buy_price': '95',
            'accumulate_price': '110',
            'hold_price': '130',
            'avoid_price': '150',
        }))
        with app.app_context():
            hd_id = next(h['id'] for h in BuyDecisionRepository.get_all() if h['name'] == 'E2E Watchlist Stock')

        # FI Tracker & User Settings
        assert client.post('/fi-tracker', data={
            'target_goal': '50000000',
            'monthly_sip': '0',
            'return_rate': '10',
            'inflation_rate': '6',
            'swr': '4',
            'birth_date': '01-01-1995',
        }).status_code == 200
        _assert_ok(client.post('/settings', data={'username': 'E2E Tester', 'tax_slab_rate': '30', 'birth_date': '01-01-1995'}))
    finally:
        with app.app_context():
            if note_id:
                NoteRepository.delete(note_id)
            if rem_id:
                ReminderRepository.delete(rem_id)
            if hd_id:
                BuyDecisionRepository.delete(hd_id)


def test_spa_script_safety_and_helpers(client_and_app):
    client, app = client_and_app
    routes = []
    for rule in app.url_map.iter_rules():
        if 'GET' in rule.methods and not rule.arguments and rule.rule != '/static/<path:filename>':
            # Skip binary/download/API routes; test every HTML page route automatically
            if any(x in rule.rule for x in ('/export', '/download', '/api/', '/search', '/status', '/events', '/diagnostics')):
                continue
            routes.append(rule.rule)
    with app.app_context():
        cats = CategoryRepository.get_all()
        if cats:
            routes.append(f"/categories/{cats[0]['id']}")
        assets = AssetRepository.get_all()
        if assets:
            aid = assets[0]['id']
            routes.extend([f'/assets/{aid}', f'/analysis/value/{aid}', f'/analysis/dcf/{aid}'])
        accs = BankAccountRepository.get_all()
        if accs:
            bid = accs[0]['id']
            routes.extend([f'/banking/accounts/{bid}', f'/banking/accounts/{bid}/import', f'/banking/accounts/{bid}/export'])
        fds = FixedDepositRepository.get_all()
        if fds:
            routes.append(f"/banking/fds/{fds[0]['id']}")
        cards = CreditCardRepository.get_all()
        if cards:
            routes.append(f"/banking/cards/{cards[0]['id']}")

    for route in sorted(set(routes)):
        res = client.get(route)
        if res.status_code != 200 or 'text/html' not in (res.content_type or ''):
            assert res.status_code in (200, 302), f'{route} returned {res.status_code}'
            continue
        html = res.get_data(as_text=True)
        assert '₹₹' not in html, f'Duplicate rupee symbol rendered on {route}'
        assert 'FY FY ' not in html, f'Duplicate FY prefix rendered on {route}'
        assert 'applySpaDocument' in html
        assert 'window.onPageReady' in html
        assert 'window.toIsoDateStr' in html
        assert 'window.setAppDateInput' in html
        m = re.search(r'<main\b[^>]*>(.*?)</main>', html, re.S)
        assert m, f'Missing <main> in {route}'
        main_html = m.group(1)
        for script in re.findall(r'<script[^>]*>(.*?)</script>', main_html, re.S):
            for line in script.splitlines():
                if 'DOMContentLoaded' in line and 'onPageReady' not in line and '=> {}' not in line:
                    raise AssertionError(f'Bare DOMContentLoaded inside <main> script on {route}: {line.strip()}')
            depth = 0
            for line in script.splitlines():
                st = line.strip()
                if not st or st.startswith('//'):
                    continue
                if depth == 0:
                    assert not re.match(r'^(const|let)\s+\w+', st), (
                        f'Top-level const/let in <main> script on {route}: {st}'
                    )
                depth += st.count('{') - st.count('}')
                if depth < 0:
                    depth = 0

