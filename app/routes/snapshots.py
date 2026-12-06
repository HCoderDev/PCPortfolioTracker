from flask import Blueprint, render_template, request, redirect, url_for, flash
from app.repositories.snapshot_repository import SnapshotRepository
from app.repositories.category_repository import CategoryRepository
from app.repositories.asset_repository import AssetRepository
from app.repositories.currency_repository import CurrencyRepository
from app.repositories.transaction_repository import TransactionRepository
from app.repositories.banking_repository import (
    BankAccountRepository,
    BankTransactionRepository,
    FixedDepositRepository,
    FDInterestRepository,
)
from app.services.portfolio_service import PortfolioService
from app.services.banking_service import BankingCalculator

snapshots_bp = Blueprint('snapshots', __name__)

@snapshots_bp.route('/snapshots')
def index():
    snapshots = SnapshotRepository.get_all()
    return render_template('snapshots.html', snapshots=snapshots)

@snapshots_bp.route('/snapshots/<int:snap_id>')
def detail(snap_id: int):
    snapshot = SnapshotRepository.get_by_id(snap_id)
    if not snapshot:
        flash("Snapshot not found.", "danger")
        return redirect(url_for('snapshots.index'))
    return render_template('snapshot_detail.html', snapshot=snapshot)

@snapshots_bp.route('/snapshots/create', methods=['POST'])
def create_snapshot():
    note = request.form.get('note', '').strip()
    categories = CategoryRepository.get_all()
    all_assets = AssetRepository.get_all()
    currencies = CurrencyRepository.get_all()

    total_inv_inr = 0.0
    total_val_inr = 0.0
    category_snapshots = []

    for cat in categories:
        cat_assets = [a for a in all_assets if a['category_id'] == cat['id']]
        rate = PortfolioService.current_inr_exchange_rate(cat, currencies)
        cat_inv = 0.0
        cat_val = 0.0
        cat_inv_inr = 0.0
        cat_val_inr = 0.0
        asset_snaps = []

        for asset in cat_assets:
            txs = TransactionRepository.get_by_asset(asset['id'])
            if PortfolioService.is_sold_off(asset, txs): continue

            inv = PortfolioService.invested_value(asset, txs)
            val = PortfolioService.current_value(asset, txs)
            inv_inr = PortfolioService.invested_value_inr(asset, txs, rate)
            val_inr = PortfolioService.current_value_inr(asset, txs, rate)
            units = PortfolioService.total_units(txs, asset.get('holding_type', 'investment'))

            cat_inv += inv
            cat_val += val
            cat_inv_inr += inv_inr
            cat_val_inr += val_inr

            asset_snaps.append({
                'asset_name': asset['name'],
                'units': units,
                'current_price': asset['current_price'],
                'invested_value': inv,
                'current_value': val,
                'invested_value_inr': inv_inr,
                'current_value_inr': val_inr
            })

        total_inv_inr += cat_inv_inr
        total_val_inr += cat_val_inr

        category_snapshots.append({
            'category_name': cat['name'],
            'currency_code': cat['currency_code'],
            'invested_value': cat_inv,
            'current_value': cat_val,
            'invested_value_inr': cat_inv_inr,
            'current_value_inr': cat_val_inr,
            'exchange_rate_to_inr': rate,
            'assets': asset_snaps
        })

    # Include Banking Accounts & Fixed Deposits synthetic category snapshots (c4b7a7f)
    bank_accounts = BankAccountRepository.get_all(include_archived=False)
    if bank_accounts:
        bank_snaps = []
        b_tot = 0.0
        for acc in bank_accounts:
            txs = BankTransactionRepository.get_by_account(acc['id'])
            bal = BankingCalculator.account_balance(acc, txs)
            if bal != 0:
                b_tot += bal
                bank_snaps.append({
                    'asset_name': acc['display_title'],
                    'units': 1.0,
                    'current_price': bal,
                    'invested_value': bal,
                    'current_value': bal,
                    'invested_value_inr': bal,
                    'current_value_inr': bal,
                })
        if bank_snaps:
            total_inv_inr += b_tot
            total_val_inr += b_tot
            category_snapshots.append({
                'category_name': 'Bank Accounts',
                'currency_code': 'INR',
                'invested_value': b_tot,
                'current_value': b_tot,
                'invested_value_inr': b_tot,
                'current_value_inr': b_tot,
                'exchange_rate_to_inr': 1.0,
                'assets': bank_snaps,
            })

    active_fds = [f for f in FixedDepositRepository.get_all() if f['status'] in ('Active', 'Awaiting Instructions')]
    if active_fds:
        fd_snaps = []
        fd_inv_tot = 0.0
        fd_val_tot = 0.0
        for fd in active_fds:
            ints = FDInterestRepository.get_by_fd(fd['id'])
            val = BankingCalculator.current_fd_value(fd, ints)
            prin = float(fd.get('principal_amount') or 0.0)
            fd_inv_tot += prin
            fd_val_tot += val
            fd_snaps.append({
                'asset_name': fd['fd_name'],
                'units': 1.0,
                'current_price': val,
                'invested_value': prin,
                'current_value': val,
                'invested_value_inr': prin,
                'current_value_inr': val,
            })
        total_inv_inr += fd_inv_tot
        total_val_inr += fd_val_tot
        category_snapshots.append({
            'category_name': 'Fixed Deposits',
            'currency_code': 'INR',
            'invested_value': fd_inv_tot,
            'current_value': fd_val_tot,
            'invested_value_inr': fd_inv_tot,
            'current_value_inr': fd_val_tot,
            'exchange_rate_to_inr': 1.0,
            'assets': fd_snaps,
        })

    new_id = SnapshotRepository.create_snapshot(note, total_inv_inr, total_val_inr, category_snapshots)
    flash("Portfolio Snapshot saved successfully.", "success")
    return redirect(url_for('snapshots.detail', snap_id=new_id))
