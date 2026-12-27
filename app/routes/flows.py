from flask import Blueprint, render_template, request
from app.repositories.transaction_repository import TransactionRepository
from app.repositories.category_repository import CategoryRepository
from app.repositories.asset_repository import AssetRepository
from app.repositories.broker_repository import BrokerRepository
from app.repositories.currency_repository import CurrencyRepository
from app.repositories.banking_repository import BankTransactionRepository, ExpenseEntryRepository
from app.services.portfolio_service import PortfolioService
from app.services.banking_service import BankingService
from app.services.transaction_registry import TransactionTypeRegistry, CashDirection
from datetime import datetime, timezone

flows_bp = Blueprint('flows', __name__)

@flows_bp.route('/flows')
def index():
    all_txs = TransactionRepository.get_all()
    categories = CategoryRepository.get_all()
    all_assets = AssetRepository.get_all()
    brokers = BrokerRepository.get_all()
    currencies = CurrencyRepository.get_all()
    all_bank_txs = BankTransactionRepository.get_all()
    all_expenses = ExpenseEntryRepository.get_all()

    tx_years = [tx['date'].year for tx in all_txs if tx.get('date')]
    salary_years = [
        b['transaction_date'].year for b in all_bank_txs
        if b.get('transaction_date') and BankingService.is_salary_credit(b)
    ]
    exp_years = [e['expense_date'].year for e in all_expenses if e.get('expense_date')]
    current_year = datetime.now(timezone.utc).year
    combined_years = tx_years + salary_years + exp_years
    starting_year = min(min(combined_years), current_year) if combined_years else current_year
    available_years = sorted(list(set(combined_years + [current_year])), reverse=True)

    # Attach INR exchange rate to every transaction for multi-currency processing
    for tx in all_txs:
        cat = CategoryRepository.get_by_id(tx.get('category_id')) if tx.get('category_id') else None
        rate = PortfolioService.current_inr_exchange_rate(cat, currencies) if cat else 1.0
        tx['inr_rate'] = tx.get('inr_exchange_rate') or rate
        tx['amount_inr'] = tx['price_per_unit'] * (tx['units'] if tx['type'] in ['BUY', 'SELL'] else 1.0) * tx['inr_rate']

    bank_credit_txs = []
    for b in all_bank_txs:
        is_sal = BankingService.is_salary_credit(b)
        can_tgl = BankingService.can_toggle_salary_status(b)
        if not (is_sal or can_tgl):
            continue
        dt = b.get('transaction_date')
        bank_credit_txs.append({
            'id': b['id'],
            'dateStr': dt.strftime('%Y-%m-%d') if dt else '',
            'dateDisplay': dt.strftime('%d %b %Y') if dt else '',
            'year': dt.year if dt else current_year,
            'month': dt.month if dt else 1,
            'amount': round(float(b.get('amount') or 0.0), 2),
            'description': b.get('description') or b.get('transaction_type') or 'Deposit',
            'account_label': b.get('account_label') or 'Bank',
            'notes': b.get('notes') or '',
            'transaction_type': b.get('transaction_type') or 'Deposit',
            'is_salary_credit': is_sal,
            'can_toggle_salary_status': can_tgl,
        })

    expense_entries_json = []
    for e in all_expenses:
        dt = e.get('expense_date')
        expense_entries_json.append({
            'dateStr': dt.strftime('%Y-%m-%d') if dt else '',
            'year': dt.year if dt else current_year,
            'month': dt.month if dt else 1,
            'amount': round(float(e.get('amount') or 0.0), 2),
        })

    return render_template(
        'flows.html',
        transactions=all_txs,
        categories=categories,
        all_assets=all_assets,
        brokers=brokers,
        available_years=available_years,
        starting_year=starting_year,
        current_year=current_year,
        bank_credit_txs=bank_credit_txs,
        expense_entries=expense_entries_json,
    )
