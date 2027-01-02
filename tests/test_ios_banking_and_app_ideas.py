from datetime import datetime, timezone
from app import create_app
from app.db import get_db
from app.repositories.app_idea_repository import AppIdeaRepository
from app.repositories.banking_repository import (
    BankAccountRepository,
    BankTransactionRepository,
    FixedDepositRepository,
)
from app.services.bank_statement_import_service import (
    detect_duplicates,
    execute_statement_import,
    infer_counterparty_account,
)
from app.services.banking_service import BankingCalculator, BankingService


def _utc(year, month, day, hour=0, minute=0):
    return datetime(year, month, day, hour, minute, tzinfo=timezone.utc)


def test_fd_duplicate_debit_detection_and_removal():
    app = create_app()
    with app.app_context():
        d_stmt = _utc(2026, 12, 5)
        d_fd = _utc(2026, 12, 6)
        acc_id = BankAccountRepository.create({
            'bank_name': 'Canara',
            'nickname': 'Savings Test FD',
            'opening_balance': 100000.0,
            'opening_balance_date': d_stmt,
        })
        fd1_id = None
        fd2_id = None
        try:
            BankingService.record_bank_transaction(
                account_id=acc_id,
                tx_type='Investment Outflow',
                amount=25000.0,
                tx_date=d_stmt,
                description='Initial payment into fixed deposit',
            )
            matches = BankingService.matching_unlinked_fd_creation_debits(acc_id, 25000.0, d_fd)
            assert len(matches) == 1

            fd1_id = BankingService.create_fixed_deposit({
                'bank_account_id': acc_id,
                'fd_name': 'Canara FD',
                'principal_amount': 25000.0,
                'booking_date': d_fd,
                'tenure_years': 1,
                'interest_rate': 7.0,
                'deduct_from_bank_balance': True,
            })
            acc = BankAccountRepository.get_by_id(acc_id)
            txs = BankTransactionRepository.get_by_account(acc_id)
            assert BankingCalculator.account_balance(acc, txs) == 50000.0

            removed = BankingService.remove_fd_creation_bank_debit(fd1_id)
            assert removed == 1
            fd1 = FixedDepositRepository.get_by_id(fd1_id)
            assert fd1['deduct_from_bank_balance'] is False
            txs = BankTransactionRepository.get_by_account(acc_id)
            assert BankingCalculator.account_balance(acc, txs) == 75000.0

            # Reverse order: FD created first -> statement import flags shifted duplicate
            fd2_id = BankingService.create_fixed_deposit({
                'bank_account_id': acc_id,
                'fd_name': 'Canara FD #2',
                'principal_amount': 10000.0,
                'booking_date': d_fd,
                'tenure_years': 1,
                'interest_rate': 7.0,
                'deduct_from_bank_balance': True,
            })
            row = {
                'row_index': 2,
                'date_iso': '2026-12-05',
                'raw_type': '',
                'transaction_type': 'Investment Outflow',
                'entry_side': 'Debit',
                'amount': 10000.0,
                'tds_amount': 0.0,
                'description': 'TD INITIAL PAYIN fixed deposit',
                'reference_number': '',
                'notes': '',
                'is_valid': True,
            }
            checked = detect_duplicates([row], BankTransactionRepository.get_by_account(acc_id))
            assert checked[0]['duplicate_status'] == 'fuzzy_shift'
            assert checked[0]['is_selected'] is False
        finally:
            if fd1_id:
                FixedDepositRepository.delete(fd1_id)
            if fd2_id:
                FixedDepositRepository.delete(fd2_id)
            BankAccountRepository.delete(acc_id)


def test_transfer_counterparty_inference_linking_and_shifted_dups():
    app = create_app()
    with app.app_context():
        d1 = _utc(2026, 12, 16)
        d2 = _utc(2026, 12, 26)
        d3 = _utc(2026, 12, 27)
        axis_id = BankAccountRepository.create({
            'bank_name': 'Axis',
            'nickname': 'Salary Account Test',
            'opening_balance': 100000.0,
            'opening_balance_date': d1,
        })
        canara_id = BankAccountRepository.create({
            'bank_name': 'Canara',
            'nickname': 'Savings Test',
            'opening_balance': 50000.0,
            'opening_balance_date': d1,
        })
        sbi_id = BankAccountRepository.create({
            'bank_name': 'SBI',
            'nickname': 'Shopping Test',
            'opening_balance': 20000.0,
            'opening_balance_date': d1,
        })
        try:
            others = [
                BankAccountRepository.get_by_id(axis_id),
                BankAccountRepository.get_by_id(canara_id),
                BankAccountRepository.get_by_id(sbi_id),
            ]
            inferred_axis = infer_counterparty_account(
                description='Transfer from own Axis Bank account',
                current_account_id=canara_id,
                other_accounts=others,
            )
            inferred_ext = infer_counterparty_account(
                description='Transfer from Hewitt Vijayan (India Post Payments Bank)',
                current_account_id=canara_id,
                other_accounts=others,
            )
            assert inferred_axis is not None and inferred_axis['id'] == axis_id
            assert inferred_ext is None

            axis_out_id = BankingService.record_bank_transaction(
                account_id=axis_id,
                tx_type='Bank Transfer Out',
                amount=30000.0,
                tx_date=d1,
                description='Transfer to Canara Bank account',
                reference_number='UTR123456',
            )
            canara_in_id = BankingService.record_bank_transaction(
                account_id=canara_id,
                tx_type='Bank Transfer In',
                amount=30000.0,
                tx_date=d1,
                description='Transfer from Axis Bank',
            )
            BankingService.link_existing_transfer_pair(canara_in_id, axis_out_id)
            axis_txs = BankTransactionRepository.get_by_account(axis_id)
            canara_txs = BankTransactionRepository.get_by_account(canara_id)
            assert len(axis_txs) == 1
            assert axis_txs[0]['transfer_group_uuid'] == canara_txs[0]['transfer_group_uuid']
            assert 'Paired with' in (axis_txs[0]['audit_log'] or '')
            assert BankingCalculator.account_balance(BankAccountRepository.get_by_id(axis_id), axis_txs) == 70000.0
            assert BankingCalculator.account_balance(BankAccountRepository.get_by_id(canara_id), canara_txs) == 80000.0

            BankingService.transfer_between_accounts(canara_id, sbi_id, 6500.0, d3)
            sbi_row = {
                'row_index': 2,
                'date_iso': '2026-12-26',
                'raw_type': '',
                'transaction_type': 'Bank Transfer Out',
                'entry_side': 'Debit',
                'amount': 6500.0,
                'tds_amount': 0.0,
                'description': 'Transfer to own SBI account',
                'reference_number': '',
                'notes': '',
                'is_valid': True,
            }
            checked = detect_duplicates([sbi_row], BankTransactionRepository.get_by_account(canara_id))
            assert checked[0]['duplicate_status'] == 'fuzzy_shift'
            assert checked[0]['is_selected'] is False
        finally:
            BankAccountRepository.delete(axis_id)
            BankAccountRepository.delete(canara_id)
            BankAccountRepository.delete(sbi_id)


def test_balance_history_monotonic_daily_series():
    app = create_app()
    with app.app_context():
        d_nov30 = _utc(2026, 11, 30, 16, 0)
        d_dec06 = _utc(2026, 12, 6, 13, 0)
        d_dec12_a = _utc(2026, 12, 12, 0, 0)
        d_dec12_b = _utc(2026, 12, 12, 7, 20)
        acc_id = BankAccountRepository.create({
            'bank_name': 'SBI',
            'nickname': 'Monotonic Chart Test',
            'opening_balance': 0.0,
            'opening_balance_date': d_dec06,
        })
        try:
            BankingService.record_bank_transaction(acc_id, 'Adjustment', 5000.0, d_nov30, 'Prior balance', entry_side='Credit')
            BankingService.record_bank_transaction(acc_id, 'UPI / Online Transfer Out', 20000.0, d_dec12_a, 'UPI spend')
            BankingService.record_bank_transaction(acc_id, 'Bank Transfer In', 25000.0, d_dec12_b, 'Transfer in')

            acc = BankAccountRepository.get_by_id(acc_id)
            txs = BankTransactionRepository.get_by_account(acc_id)
            hist = BankingCalculator.balance_history(acc, txs)
            assert len(hist) == 2
            assert hist[0]['date'] < hist[1]['date']
            assert hist[0]['balance'] == 5000.0
            assert hist[1]['balance'] == 10000.0
        finally:
            BankAccountRepository.delete(acc_id)


def test_app_ideas_crud_and_routes():
    app = create_app()
    client = app.test_client()
    created_ids = []
    with app.app_context():
        db = get_db()
        tables = {r[0] for r in db.execute("SELECT name FROM sqlite_master WHERE type='table';").fetchall()}
        assert 'ZAPPIDEANOTE' in tables

        id1 = AppIdeaRepository.create({
            'title': 'Low Priority Unpinned',
            'details': 'Details 1',
            'area': 'Dashboard',
            'status': 'Idea',
            'priority': 'Low',
            'is_pinned': False,
        })
        id2 = AppIdeaRepository.create({
            'title': 'High Priority Pinned',
            'details': 'Details 2',
            'area': 'Banking & FDs',
            'status': 'Planned',
            'priority': 'High',
            'is_pinned': True,
        })
        id3 = AppIdeaRepository.create({
            'title': 'Done Idea',
            'details': 'Details 3',
            'area': 'UI / UX',
            'status': 'Implemented',
            'priority': 'High',
            'is_pinned': False,
        })
        created_ids.extend([id1, id2, id3])

        try:
            all_ideas = AppIdeaRepository.get_all()
            ids_in_order = [i['id'] for i in all_ideas if i['id'] in created_ids]
            assert ids_in_order == [id2, id1, id3]
            assert AppIdeaRepository.get_by_id(id3)['implemented_at'] is not None

            AppIdeaRepository.set_status(id3, 'In Progress')
            assert AppIdeaRepository.get_by_id(id3)['implemented_at'] is None

            AppIdeaRepository.toggle_pin(id1)
            assert AppIdeaRepository.get_by_id(id1)['is_pinned'] is True

            res = client.get('/app-ideas')
            assert res.status_code == 200
            assert b'High Priority Pinned' in res.data

            res_post = client.post('/app-ideas/add', data={
                'title': 'Route Created Idea',
                'details': 'From test client',
                'area': 'Transactions',
                'priority': 'High',
                'status': 'Idea',
            })
            assert res_post.status_code in (200, 302)
            for item in AppIdeaRepository.get_all():
                if item['title'] == 'Route Created Idea':
                    created_ids.append(item['id'])
            assert any(i['title'] == 'Route Created Idea' for i in AppIdeaRepository.get_all())
        finally:
            for cid in created_ids:
                AppIdeaRepository.delete(cid)
