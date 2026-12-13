import json
from datetime import datetime, timedelta, timezone
from unittest.mock import patch

from app import create_app
from app.db import get_db
from app.db_schema import ensure_schema
from app.repositories.asset_repository import AssetRepository
from app.repositories.banking_repository import (
    BankAccountRepository,
    CreditCardRepository,
    ExpenseCategoryRepository,
    ExpenseEntryRepository,
    FixedDepositRepository,
    PassiveIncomeEntryRepository,
)
from app.repositories.buy_decision_repository import BuyDecisionRepository, evaluate_rating
from app.repositories.category_repository import CategoryRepository
from app.services.banking_service import BankingCalculator, BankingService, run_banking_diagnostics
from app.services.cmp_service import CmpDataService, CmpSecurityValidator, JsonPathExtractor, run_cmp_diagnostics
from app.services.fifo_service import FifoService
from app.services.portfolio_service import PortfolioService
from app.services.transaction_registry import TransactionTypeRegistry
from app.utils.formatters import format_compact_currency


def _app_client():
    app = create_app()
    app.config['TESTING'] = True
    return app, app.test_client()


def test_schema_idempotency_and_columns():
    app, _ = _app_client()
    with app.app_context():
        db = get_db()
        ensure_schema(db)
        ensure_schema(db)
        tables = {r[0] for r in db.execute("SELECT name FROM sqlite_master WHERE type='table';").fetchall()}
        for expected in (
            'ZBUYDECISIONHELPER', 'ZBANKINSTITUTION', 'ZBANKACCOUNT', 'ZBANKTRANSACTION',
            'ZFIXEDDEPOSIT', 'ZFDINTERESTTRANSACTION', 'ZFDMATURITYINSTRUCTION',
            'ZFDRENEWALHISTORY', 'ZPASSIVEINCOMEENTRY', 'ZCREDITCARD',
            'ZCREDITCARDTRANSACTION', 'ZEXPENSECATEGORY', 'ZEXPENSEENTRY',
        ):
            assert expected in tables, f"Missing table {expected}"

        cat_cols = {r[1] for r in db.execute("PRAGMA table_info(ZCATEGORY);").fetchall()}
        assert 'ZISBANK' in cat_cols
        assert 'ZCMPJSONPATHRAW' in cat_cols
        tx_cols = {r[1] for r in db.execute("PRAGMA table_info(ZASSETTRANSACTION);").fetchall()}
        assert 'ZISREINVESTED' in tx_cols
        assert 'ZREINVESTEDINTOASSETNAME' in tx_cols


def test_holding_age_distribution_active_buckets_only():
    now = datetime.now(timezone.utc)
    asset = {'id': 9999, 'name': 'Test Equity', 'holding_type': 'investment', 'current_price': 100.0}
    txs = [
        {'id': 1, 'type': 'BUY', 'raw_type': 'BUY', 'date': now - timedelta(days=2000), 'created_at': now - timedelta(days=2000), 'units': 10.0, 'price_per_unit': 50.0},
        {'id': 2, 'type': 'BUY', 'raw_type': 'BUY', 'date': now - timedelta(days=100), 'created_at': now - timedelta(days=100), 'units': 5.0, 'price_per_unit': 80.0},
    ]
    dist = FifoService.calculate_holding_age_distribution([(asset, txs)], rate_map={9999: 1.0}, currency_code='INR')
    assert dist['has_data'] is True
    assert abs(dist['total_value'] - 1500.0) < 0.01
    # Only 2 non-zero buckets (<1Y and 5-7Y)
    assert len(dist['active_buckets']) == 2
    assert abs(dist['long_term_value'] - 1000.0) < 0.01
    assert abs(dist['long_term_pct'] - 66.666) < 0.2


def test_buy_decision_helper_crud_and_routes():
    assert evaluate_rating(80, 100, 120, 140, 160)['key'] == 'strongBuy'
    assert evaluate_rating(110, 100, 120, 140, 160)['key'] == 'buy'
    assert evaluate_rating(130, 100, 120, 140, 160)['key'] == 'accumulate'
    assert evaluate_rating(150, 100, 120, 140, 160)['key'] == 'hold'
    assert evaluate_rating(180, 100, 120, 140, 160)['key'] == 'avoidSell'

    app, client = _app_client()
    r_post = client.post('/buy-decision-helper/save', data={
        'name': 'Watchlist TestCo',
        'ticker': 'TESTCO',
        'current_price': '95',
        'currency_code': 'INR',
        'strong_buy_price': '100',
        'buy_price': '120',
        'accumulate_price': '140',
        'hold_price': '160',
        'notes': 'Margin of safety',
    }, follow_redirects=False)
    assert r_post.status_code in (302, 200)

    r_get = client.get('/buy-decision-helper')
    assert r_get.status_code == 200
    assert b'Watchlist TestCo' in r_get.data
    assert b'Strong Buy' in r_get.data

    with app.app_context():
        items = BuyDecisionRepository.get_all()
        created = [x for x in items if x['name'] == 'Watchlist TestCo']
        assert len(created) == 1
        assert created[0]['avoid_price'] == 160.0  # auto defaulted to hold
        BuyDecisionRepository.delete(created[0]['id'])


def test_recency_stale_and_compact_currency():
    now = datetime.now(timezone.utc)
    assert PortfolioService.recency_badge([{'type': 'BUY', 'raw_type': 'BUY', 'date': now - timedelta(days=10)}])['title'] == 'Active'
    assert PortfolioService.recency_badge([{'type': 'BUY', 'raw_type': 'BUY', 'date': now - timedelta(days=50)}])['title'] == 'Moderate'
    assert PortfolioService.recency_badge([{'type': 'BUY', 'raw_type': 'BUY', 'date': now - timedelta(days=120)}])['title'] == 'Stale'
    assert PortfolioService.recency_badge([])['title'] == 'Never'

    assert 'Cr' in format_compact_currency(15000000, 'INR')
    assert 'L' in format_compact_currency(250000, 'INR')
    assert 'K' in format_compact_currency(5000, 'INR')


def test_sale_time_tax_classification_and_capital_reinvestment():
    now = datetime.now(timezone.utc)
    asset = {'id': 8888, 'name': 'Tax Stock', 'holding_type': 'investment', 'tax_country': 'India', 'tax_asset_type': 'equity', 'current_price': 200.0}
    txs = [
        # Buy 10 @ 100 at T-400d, sold 100 days later (T-300d => held 100d = STCG at Sale, even though T-400d > 1yr now!)
        {'id': 10, 'type': 'BUY', 'raw_type': 'BUY', 'date': now - timedelta(days=400), 'created_at': now - timedelta(days=400), 'units': 10.0, 'price_per_unit': 100.0},
        {'id': 11, 'type': 'SELL', 'raw_type': 'SELL', 'date': now - timedelta(days=300), 'created_at': now - timedelta(days=300), 'units': 10.0, 'price_per_unit': 130.0, 'is_reinvested': True},
        {'id': 12, 'type': 'BUY', 'raw_type': 'BUY', 'date': now - timedelta(days=295), 'created_at': now - timedelta(days=295), 'units': 20.0, 'price_per_unit': 125.0},
    ]
    bd = FifoService.detailed_fifo_breakdown(asset, txs, 1.0)
    assert bd[10]['buy_status'] == 'fullySold'
    badge10 = PortfolioService.tax_badge_info(txs[0], asset, fifo_detail=bd[10], all_asset_txs=txs)
    assert badge10['label'] == 'STCG'
    assert badge10['is_realized_at_sale'] is True
    assert 95 <= badge10['days_held'] <= 105

    # Mixed STCG / LTCG buy lot (split sale across short & long dates)
    txs_mix = [
        {'id': 20, 'type': 'BUY', 'raw_type': 'BUY', 'date': now - timedelta(days=500), 'created_at': now - timedelta(days=500), 'units': 10.0, 'price_per_unit': 100.0},
        {'id': 21, 'type': 'SELL', 'raw_type': 'SELL', 'date': now - timedelta(days=400), 'created_at': now - timedelta(days=400), 'units': 5.0, 'price_per_unit': 110.0},
        {'id': 22, 'type': 'SELL', 'raw_type': 'SELL', 'date': now - timedelta(days=10), 'created_at': now - timedelta(days=10), 'units': 5.0, 'price_per_unit': 150.0},
    ]
    bd_mix = FifoService.detailed_fifo_breakdown(asset, txs_mix, 1.0)
    badge20 = PortfolioService.tax_badge_info(txs_mix[0], asset, fifo_detail=bd_mix[20], all_asset_txs=txs_mix)
    assert badge20['label'] == 'STCG / LTCG'
    assert badge20['is_mixed'] is True

    # Capital reinvestment math
    flow = PortfolioService.calculate_flow_summary(txs)
    # Total Buy = 1000 + 2500 = 3500, Reinvested Sell = 1300 -> new_investment_inflow = 2200, rebalanced_volume = 1300
    assert abs(flow['rebalanced_volume'] - 1300.0) < 0.01
    assert abs(flow['new_investment_inflow'] - 2200.0) < 0.01
    assert abs(flow['cashed_out_sell_volume']) < 0.01


def test_cmp_diagnostics_and_routes():
    app, client = _app_client()
    with app.app_context():
        cmp_results = run_cmp_diagnostics()
        assert len(cmp_results) >= 5
        assert all(r['passed'] for r in cmp_results), cmp_results

    r = client.get('/cmp-diagnostics')
    assert r.status_code == 200
    assert b'PASS' in r.data

    # Test Mocked CMP fetch on a category/asset
    with app.app_context():
        cat_id = CategoryRepository.create({'name': 'Test CMP Cat', 'currency_code': 'INR'})
        CategoryRepository.update_cmp_config(cat_id, {
            'is_enabled': True,
            'provider_name': 'MockAPI',
            'base_url': 'https://example.com/quote/{symbol}',
            'symbol_placeholder': '{symbol}',
            'cmp_json_path': 'price',
            'date_json_path': 'date',
            'date_format': 'dd-MM-yyyy',
            'timeout_seconds': 5,
            'retry_count': 0,
        })
        asset_id = AssetRepository.create({
            'name': 'MockCMPStock',
            'category_id': cat_id,
            'current_price': 100.0,
            'external_cmp_symbol': 'MOCK1',
        })

    mock_resp = {'success': True, 'status_code': 200, 'price': 155.5, 'price_date': datetime(2026, 12, 1, tzinfo=timezone.utc), 'price_date_str': '01-12-2026', 'currency': 'INR', 'raw_preview': '{}'}
    with patch.object(CmpDataService, 'fetch_cmp', return_value=mock_resp):
        r_fetch = client.post(f'/cmp/asset/{asset_id}/fetch')
        assert r_fetch.status_code == 200
        d = r_fetch.get_json()
        assert d['success'] is True and d['new_price'] == 155.5

        r_apply = client.post(f'/cmp/asset/{asset_id}/apply', json={'price': 155.5, 'price_date_iso': '2026-12-01'})
        assert r_apply.status_code == 200

        with app.app_context():
            updated = AssetRepository.get_by_id(asset_id)
            assert updated['current_price'] == 155.5
            AssetRepository.delete(asset_id)
            CategoryRepository.delete(cat_id)


def test_po_sell_registry_and_subcategory_targets_route():
    po_cfg = TransactionTypeRegistry.config('SELL', 'postOffice')
    assert po_cfg.raw_type == 'SELL'
    assert po_cfg.cash_direction == 'inflow'
    assert po_cfg.closes_asset is True

    app, client = _app_client()
    with app.app_context():
        cat_id = CategoryRepository.create({'name': 'Drift Test Cat', 'currency_code': 'INR'})
        sub_id = CategoryRepository.create_subcategory(cat_id, 'Large Cap', target_allocation=40.0)
        aid = AssetRepository.create({'name': 'Large Cap Fund', 'category_id': cat_id, 'subcategory_id': sub_id, 'current_price': 50.0})
        cid = AssetRepository.create({'name': 'Contract PPF', 'category_id': cat_id, 'holding_type': 'postOffice', 'current_price': 1000.0})

    r = client.post(f'/categories/{cat_id}/save-targets', data={
        f'subcat_target_{sub_id}': '65.5',
        f'asset_target_{aid}': '30.0',
    }, follow_redirects=False)
    assert r.status_code in (302, 200)

    r_detail = client.get(f'/categories/{cat_id}?sort=xirrDesc&group=subcategory')
    assert r_detail.status_code == 200
    assert b'65.5' in r_detail.data

    # Also verify market and contract asset detail templates render cleanly
    assert client.get(f'/assets/{aid}').status_code == 200
    assert client.get(f'/assets/{cid}').status_code == 200

    with app.app_context():
        AssetRepository.delete(cid)
        AssetRepository.delete(aid)
        CategoryRepository.delete(cat_id)


def test_banking_diagnostics_and_all_routes_e2e():
    app, client = _app_client()
    with app.app_context():
        checks = run_banking_diagnostics()
        assert len(checks) >= 5
        assert all(c['passed'] for c in checks), checks

    # Check all GET pages render HTTP 200 cleanly
    for path in (
        '/banking',
        '/banking/accounts',
        '/banking/transactions',
        '/banking/fds',
        '/banking/maturity-calendar',
        '/banking/cards',
        '/expenses',
        '/banking/interest',
        '/banking/diagnostics',
        '/flows',
        '/passive-income',
        '/passive-income?period=custom&start_date=2026-01-01&end_date=2026-12-31',
        '/rebalancer',
        '/',
        '/categories',
        '/assets',
    ):
        resp = client.get(path)
        assert resp.status_code == 200, f"GET {path} returned {resp.status_code}"

    # E2E Banking workflow via HTTP POST routes
    with app.app_context():
        ensure_schema(get_db())
        acc_id = BankingService.create_bank_account({
            'bank_name': 'RouteTest Bank',
            'nickname': 'Salary',
            'account_type': 'Savings',
            'opening_balance': 50000.0,
            'opening_balance_date': datetime(2026, 4, 1, tzinfo=timezone.utc),
        })
        fd_id = BankingService.create_fixed_deposit({
            'bank_account_id': acc_id,
            'fd_name': 'RouteTest FD',
            'principal_amount': 20000.0,
            'booking_date': datetime(2026, 4, 2, tzinfo=timezone.utc),
            'tenure_years': 1,
            'interest_rate': 7.5,
            'deduct_from_bank_balance': True,
        })
        card_id, _ = CreditCardRepository.create({
            'bank_account_id': acc_id,
            'card_name': 'RouteTest Card',
            'last_four_digits': '9999',
            'credit_limit': 100000.0,
        })

    assert client.get(f'/banking/accounts/{acc_id}').status_code == 200
    assert client.get(f'/banking/fds/{fd_id}').status_code == 200
    assert client.get(f'/banking/cards/{card_id}').status_code == 200
    q_res = client.get(f'/banking/fds/{fd_id}/maturity-quote?execution_date=2027-04-02&is_premature=0')
    assert q_res.status_code == 200
    assert q_res.get_json()['total_net_payout'] > 20000.0

    # Cleanup
    with app.app_context():
        CreditCardRepository.delete(card_id)
        FixedDepositRepository.delete(fd_id)
        BankAccountRepository.delete(acc_id)


def test_dec13_asset_last_updated_and_holding_age_units():
    app, client = _app_client()
    with app.app_context():
        db = get_db()
        ensure_schema(db)
        asset_cols = {r[1] for r in db.execute("PRAGMA table_info(ZASSET);").fetchall()}
        assert 'ZLASTUPDATEDDATERAW' in asset_cols

        cat_id = CategoryRepository.create({'name': 'FreshnessCat', 'currency_code': 'INR'})
        aid = AssetRepository.create({
            'name': 'FreshAsset',
            'category_id': cat_id,
            'current_price': 100.0,
            'last_updated_date': None,
        })
        a0 = AssetRepository.get_by_id(aid)
        assert a0['last_updated_date'] is None
        assert a0['last_updated_badge']['text'] == 'Not set'

        # Price update auto-stamps asset.last_updated_date
        AssetRepository.update_price(aid, 120.0)
        a1 = AssetRepository.get_by_id(aid)
        assert a1['last_updated_date'] is not None
        assert a1['last_updated_badge']['text'] == 'Today'

    # Route: POST /assets/update-last-updated/<aid> (clear & today)
    r_clr = client.post(
        f'/assets/update-last-updated/{aid}',
        data={'action': 'clear'},
        headers={'X-Requested-With': 'XMLHttpRequest'},
    )
    assert r_clr.status_code == 200
    assert r_clr.get_json()['last_updated_date'] is None

    r_tod = client.post(
        f'/assets/update-last-updated/{aid}',
        data={'action': 'today'},
        headers={'X-Requested-With': 'XMLHttpRequest'},
    )
    assert r_tod.status_code == 200
    assert r_tod.get_json()['last_updated_date'] is not None

    # Categories list shows per-asset freshness summary
    r_cats = client.get('/categories')
    assert r_cats.status_code == 200
    assert b'Assets updated: 1/1' in r_cats.data

    # Asset detail & bulk update render cleanly with Last Updated card
    r_det = client.get(f'/assets/{aid}')
    assert r_det.status_code == 200
    assert b'LAST UPDATED' in r_det.data or b'Last Updated' in r_det.data
    assert client.get('/assets/bulk-update').status_code == 200

    with app.app_context():
        AssetRepository.delete(aid)
        CategoryRepository.delete(cat_id)
