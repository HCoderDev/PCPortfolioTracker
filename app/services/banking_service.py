import calendar
import uuid
from datetime import datetime, timezone, timedelta
from app.repositories.banking_repository import (
    BankInstitutionRepository,
    BankAccountRepository,
    BankTransactionRepository,
    FixedDepositRepository,
    FDInterestRepository,
    FDMaturityInstructionRepository,
    FDRenewalHistoryRepository,
    PassiveIncomeEntryRepository,
    CreditCardRepository,
    CreditCardTransactionRepository,
    ExpenseCategoryRepository,
    ExpenseEntryRepository,
)
from app.db import uuid_to_bytes
from app.utils.date_utils import datetime_to_core_data_timestamp


PERIODS_PER_YEAR = {
    'Monthly': 12,
    'Quarterly': 4,
    'Half-yearly': 2,
    'Yearly': 1,
    'At Maturity': 1,
}

MONTHS_PER_PERIOD = {
    'Monthly': 1,
    'Quarterly': 3,
    'Half-yearly': 6,
    'Yearly': 12,
    'At Maturity': 0,
}

BANK_MANUAL_CREDIT_CASH = [
    'Deposit',
    'Salary / Income Credit',
    'Refund / Cashback',
    'Reimbursement',
    'Rental / Side Income',
    'Loan / Borrowed Credit',
]

BANK_MANUAL_CREDIT_NON_CASH = [
    'Deposit',
    'Salary / Income Credit',
    'Interest Credit',
    'Dividend / Payout Credit',
    'Refund / Cashback',
    'Reimbursement',
    'Rental / Side Income',
    'Loan / Borrowed Credit',
    'Investment Redemption',
]

BANK_MANUAL_DEBIT_CASH = [
    'Cash Spend',
    'Withdrawal',
    'UPI / Online Transfer Out',
    'Bill / Utility Payment',
    'EMI / Loan Repayment',
    'Subscription / Auto-Debit',
    'Bank Charges',
]

BANK_MANUAL_DEBIT_NON_CASH = [
    'Withdrawal',
    'UPI / Online Transfer Out',
    'Bill / Utility Payment',
    'ATM / Branch Cash Withdrawal',
    'Cash Spend',
    'EMI / Loan Repayment',
    'Subscription / Auto-Debit',
    'Insurance Premium',
    'Tax / Advance Tax',
    'TDS Deduction',
    'Bank Charges',
    'Investment Outflow',
]

BANK_DEFAULT_DEBIT_TYPES = {
    'Withdrawal',
    'UPI / Online Transfer Out',
    'Bill / Utility Payment',
    'ATM / Branch Cash Withdrawal',
    'Cash Spend',
    'EMI / Loan Repayment',
    'Subscription / Auto-Debit',
    'Insurance Premium',
    'Tax / Advance Tax',
    'Bank Transfer Out',
    'FD Creation',
    'TDS Deduction',
    'Bank Charges',
    'Investment Outflow',
    'Credit Card Bill Payment',
}

BANK_ALL_CREDIT_TYPES = [
    'Opening Balance',
    'Deposit',
    'Salary / Income Credit',
    'Dividend / Payout Credit',
    'Refund / Cashback',
    'Reimbursement',
    'Rental / Side Income',
    'Loan / Borrowed Credit',
    'Interest Credit',
    'Bank Transfer In',
    'FD Closure',
    'FD Interest Payout',
    'Investment Redemption',
]

BANK_ALL_DEBIT_TYPES = [
    'Withdrawal',
    'UPI / Online Transfer Out',
    'Bill / Utility Payment',
    'ATM / Branch Cash Withdrawal',
    'Cash Spend',
    'EMI / Loan Repayment',
    'Subscription / Auto-Debit',
    'Insurance Premium',
    'Tax / Advance Tax',
    'Bank Transfer Out',
    'FD Creation',
    'TDS Deduction',
    'Bank Charges',
    'Investment Outflow',
    'Credit Card Bill Payment',
]

EXPENSE_LINKABLE_BANK_TYPES = {
    'Withdrawal',
    'UPI / Online Transfer Out',
    'Bill / Utility Payment',
    'Cash Spend',
    'EMI / Loan Repayment',
    'Subscription / Auto-Debit',
    'Insurance Premium',
    'Tax / Advance Tax',
    'Bank Charges',
    'Adjustment',
}

VALID_PASSIVE_BANK_TX_TYPES = {
    'Interest Credit',
    'FD Interest Payout',
    'FD Closure',
    'FD Renewal',
}


def bank_tx_default_side(tx_type: str) -> str:
    return 'Debit' if tx_type in BANK_DEFAULT_DEBIT_TYPES else 'Credit'


def manual_bank_credit_types(is_cash_account: bool) -> list:
    return list(BANK_MANUAL_CREDIT_CASH if is_cash_account else BANK_MANUAL_CREDIT_NON_CASH)


def manual_bank_debit_types(is_cash_account: bool) -> list:
    return list(BANK_MANUAL_DEBIT_CASH if is_cash_account else BANK_MANUAL_DEBIT_NON_CASH)


class BankingValidationError(Exception):
    pass


def _utc_start_of_day(dt: datetime) -> datetime:
    if dt is None:
        dt = datetime.now(timezone.utc)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.replace(hour=0, minute=0, second=0, microsecond=0)


def _add_months(dt: datetime, months: int) -> datetime:
    month_idx = dt.month - 1 + months
    year = dt.year + month_idx // 12
    month = month_idx % 12 + 1
    last_day = calendar.monthrange(year, month)[1]
    day = min(dt.day, last_day)
    return dt.replace(year=year, month=month, day=day)


def _add_tenure(dt: datetime, years: int = 0, months: int = 0, days: int = 0) -> datetime:
    res = _add_months(dt, years * 12 + months)
    return res + timedelta(days=days)


class BankingCalculator:
    @staticmethod
    def indian_financial_year(dt: datetime) -> str:
        if not dt:
            dt = datetime.now(timezone.utc)
        start_yr = dt.year if dt.month >= 4 else dt.year - 1
        end_short = (start_yr + 1) % 100
        return f"FY {start_yr}-{end_short:02d}"

    @staticmethod
    def days_in_year(year: int) -> int:
        return 366 if ((year % 4 == 0 and year % 100 != 0) or (year % 400 == 0)) else 365

    @staticmethod
    def year_fraction_actual_actual(start_dt: datetime, end_dt: datetime) -> float:
        s = _utc_start_of_day(start_dt)
        e = _utc_start_of_day(end_dt)
        if e <= s:
            return 0.0
        total = 0.0
        cur = s
        while cur < e:
            yr_end = datetime(cur.year + 1, 1, 1, tzinfo=timezone.utc)
            seg_end = min(e, yr_end)
            days = (seg_end - cur).days
            total += days / float(BankingCalculator.days_in_year(cur.year))
            cur = seg_end
        return total

    @staticmethod
    def account_balance(account: dict, txs: list, as_of: datetime = None) -> float:
        has_opening_tx = any(t.get('transaction_type') == 'Opening Balance' for t in txs)
        bal = 0.0
        if not has_opening_tx:
            open_dt = account.get('opening_balance_date')
            if as_of is None or open_dt is None or open_dt <= as_of:
                bal += float(account.get('opening_balance') or 0.0)

        for t in txs:
            t_dt = t.get('transaction_date')
            if as_of is not None and t_dt is not None and t_dt > as_of:
                continue
            bal += float(t.get('signed_amount') or 0.0)

        return round(bal, 2)

    @staticmethod
    def balance_history(account: dict, txs: list) -> list:
        has_opening_tx = any(t.get('transaction_type') == 'Opening Balance' for t in txs)
        opening_bal = float(account.get('opening_balance') or 0.0)
        sorted_txs = sorted(
            txs,
            key=lambda t: (t.get('transaction_date') or datetime.min.replace(tzinfo=timezone.utc), t.get('id', 0)),
        )

        daily_net_deltas = {}
        if not has_opening_tx and (abs(opening_bal) > 1e-9 or not sorted_txs):
            open_dt = account.get('opening_balance_date') or (
                sorted_txs[0].get('transaction_date') if sorted_txs else datetime.now(timezone.utc)
            )
            open_day = _utc_start_of_day(open_dt).date()
            daily_net_deltas[open_day] = daily_net_deltas.get(open_day, 0.0) + opening_bal

        for t in sorted_txs:
            dt = t.get('transaction_date') or datetime.now(timezone.utc)
            day = _utc_start_of_day(dt).date()
            daily_net_deltas[day] = daily_net_deltas.get(day, 0.0) + float(t.get('signed_amount') or 0.0)

        ordered_days = sorted(daily_net_deltas.keys())
        running = 0.0
        points = []
        for day in ordered_days:
            running += daily_net_deltas[day]
            day_dt = datetime(day.year, day.month, day.day, tzinfo=timezone.utc)
            points.append({
                'date': day_dt,
                'date_str': day.strftime('%d-%m-%Y'),
                'balance': round(running, 2),
            })
        return points

    @staticmethod
    def calculate_maturity_date(booking_date: datetime, years: int = 0, months: int = 0, days: int = 0) -> datetime:
        return _add_tenure(_utc_start_of_day(booking_date), int(years or 0), int(months or 0), int(days or 0))

    @staticmethod
    def calculate_cumulative_maturity(
        principal: float,
        annual_rate_percent: float,
        booking_date: datetime,
        maturity_date: datetime,
        compounding: str = 'Quarterly',
        convention: str = 'Indian Bank Quarterly Compounding',
    ) -> float:
        p = float(principal or 0.0)
        r = float(annual_rate_percent or 0.0) / 100.0
        s = _utc_start_of_day(booking_date)
        e = _utc_start_of_day(maturity_date)
        if p <= 0 or e <= s:
            return round(p, 2)

        total_days = max(0, (e - s).days)
        n = PERIODS_PER_YEAR.get(compounding, 4)

        if convention == 'Simple Interest (Actual/365)':
            return round(p + p * r * total_days / 365.0, 2)
        if convention == 'Compound Actual/365':
            return round(p * ((1.0 + r / n) ** (n * total_days / 365.0)), 2)
        if convention == 'Compound Actual/Actual':
            yf = BankingCalculator.year_fraction_actual_actual(s, e)
            return round(p * ((1.0 + r / n) ** (n * yf)), 2)

        # Indian Bank Quarterly Compounding (default)
        step_months = MONTHS_PER_PERIOD.get(compounding, 3) or 3
        completed_periods = 0
        cur = s
        while True:
            nxt = _add_months(cur, step_months)
            if nxt <= e:
                completed_periods += 1
                cur = nxt
            else:
                break
        compounded = p * ((1.0 + r / n) ** completed_periods)
        stub_days = max(0, (e - cur).days)
        final_val = compounded + (compounded * r * stub_days / 365.0)
        return round(final_val, 2)

    @staticmethod
    def projected_non_cumulative_total_interest(
        principal: float,
        annual_rate_percent: float,
        booking_date: datetime,
        maturity_date: datetime,
        convention: str = 'Indian Bank Quarterly Compounding',
    ) -> float:
        p = float(principal or 0.0)
        r = float(annual_rate_percent or 0.0) / 100.0
        s = _utc_start_of_day(booking_date)
        e = _utc_start_of_day(maturity_date)
        if p <= 0 or e <= s:
            return 0.0
        if convention == 'Compound Actual/Actual':
            return round(p * r * BankingCalculator.year_fraction_actual_actual(s, e), 2)
        total_days = max(0, (e - s).days)
        return round(p * r * total_days / 365.0, 2)

    @staticmethod
    def calculate_rd_maturity(monthly_installment: float, annual_rate_percent: float, total_months: int, compounding: str = 'Quarterly') -> float:
        m_amt = float(monthly_installment or 0.0)
        r = float(annual_rate_percent or 0.0) / 100.0
        n = PERIODS_PER_YEAR.get(compounding, 4)
        total_m = max(0, int(total_months or 0))
        total = 0.0
        for idx in range(total_m):
            rem_months = total_m - idx
            periods = n * (rem_months / 12.0)
            total += m_amt * ((1.0 + r / n) ** periods)
        return round(total, 2)

    @staticmethod
    def calculate_rd_accrued_interest(fd: dict, as_of: datetime = None) -> float:
        eval_dt = _utc_start_of_day(as_of or datetime.now(timezone.utc))
        b_dt = _utc_start_of_day(fd.get('booking_date'))
        m_dt = _utc_start_of_day(fd.get('maturity_date'))
        if eval_dt > m_dt:
            eval_dt = m_dt
        if eval_dt <= b_dt:
            return 0.0

        m_inst = float(fd.get('monthly_installment') or 0.0)
        paid_cnt = int(fd.get('installments_paid_count') or 0)
        r = float(fd.get('interest_rate') or 0.0) / 100.0
        n = PERIODS_PER_YEAR.get(fd.get('compounding_frequency', 'Quarterly'), 4)
        total_val = 0.0

        for idx in range(paid_cnt):
            inst_dt = _add_months(b_dt, idx)
            if inst_dt > eval_dt:
                continue
            days = max(0, (eval_dt - inst_dt).days)
            periods = n * (days / 365.0)
            total_val += m_inst * ((1.0 + r / n) ** periods)

        accrued = total_val - float(fd.get('principal_amount') or 0.0) - float(fd.get('tds_deducted_total') or 0.0)
        return round(max(0.0, accrued), 2)

    @staticmethod
    def effective_expected_maturity(fd: dict) -> float:
        if fd.get('bank_confirmed_maturity_amount') is not None:
            return float(fd['bank_confirmed_maturity_amount'])
        return float(fd.get('projected_maturity_amount') or 0.0)

    @staticmethod
    def periodic_payout_schedule(fd: dict, interest_txs: list, today: datetime = None) -> list:
        if fd.get('interest_type') != 'Non-Cumulative' or fd.get('payout_frequency') == 'At Maturity':
            return []
        today_d = _utc_start_of_day(today or datetime.now(timezone.utc))
        p = float(fd.get('principal_amount') or 0.0)
        r = float(fd.get('interest_rate') or 0.0) / 100.0
        freq = fd.get('payout_frequency') or 'Quarterly'
        step_months = MONTHS_PER_PERIOD.get(freq, 3) or 3
        periods_yr = PERIODS_PER_YEAR.get(freq, 4)
        cur = _utc_start_of_day(fd.get('booking_date'))
        mat = _utc_start_of_day(fd.get('maturity_date'))
        schedule = []
        idx = 1

        while cur < mat:
            cand = _add_months(cur, step_months)
            if cand <= mat:
                due_dt = cand
                amt = round(p * r / periods_yr, 2)
            else:
                due_dt = mat
                days = max(0, (mat - cur).days)
                amt = round(p * r * days / 365.0, 2)

            period_key = f"{fd['uuid']}-{due_dt.strftime('%Y-%m-%d')}"
            matched_tx = next(
                (
                    t for t in interest_txs
                    if t.get('schedule_period_key') == period_key
                    or (t.get('credited_to_bank_account') and t.get('credit_date') and abs((_utc_start_of_day(t['credit_date']) - due_dt).days) <= 5)
                ),
                None,
            )
            is_paid = matched_tx is not None
            is_due = (not is_paid) and (due_dt <= today_d) and fd.get('status') in ('Active', 'Awaiting Instructions')
            schedule.append({
                'index': idx,
                'period_key': period_key,
                'due_date': due_dt,
                'due_date_str': due_dt.strftime('%d-%m-%Y'),
                'amount': amt,
                'is_paid': is_paid,
                'is_due': is_due,
                'financial_year': BankingCalculator.indian_financial_year(due_dt),
            })
            idx += 1
            cur = due_dt

        return schedule

    @staticmethod
    def accrued_interest(fd: dict, interest_txs: list, as_of: datetime = None) -> float:
        status = fd.get('status', 'Active')
        if status not in ('Active', 'Awaiting Instructions'):
            return float(fd.get('actual_interest_earned') or 0.0)

        if fd.get('deposit_kind') == 'Recurring Deposit (RD)':
            return BankingCalculator.calculate_rd_accrued_interest(fd, as_of=as_of)

        b_dt = _utc_start_of_day(fd.get('booking_date'))
        m_dt = _utc_start_of_day(fd.get('maturity_date'))
        eval_dt = _utc_start_of_day(as_of or datetime.now(timezone.utc))
        if eval_dt <= b_dt:
            return 0.0
        if eval_dt > m_dt:
            eval_dt = m_dt

        p = float(fd.get('principal_amount') or 0.0)
        r = float(fd.get('interest_rate') or 0.0) / 100.0
        tds = float(fd.get('tds_deducted_total') or 0.0)

        if fd.get('interest_type') == 'Cumulative':
            gross_mat = BankingCalculator.calculate_cumulative_maturity(
                p, fd.get('interest_rate', 0.0), b_dt, eval_dt,
                fd.get('compounding_frequency', 'Quarterly'),
                fd.get('calculation_convention', 'Indian Bank Quarterly Compounding'),
            )
            raw_accrued = max(0.0, gross_mat - p)
            if fd.get('bank_confirmed_maturity_amount') is not None:
                proj_full_int = max(0.0, float(fd.get('projected_maturity_amount') or p) - p)
                conf_full_int = max(0.0, float(fd['bank_confirmed_maturity_amount']) - p)
                if proj_full_int > 0:
                    raw_accrued = raw_accrued * (conf_full_int / proj_full_int)
            return round(max(0.0, raw_accrued - tds), 2)

        paid_dates = [
            _utc_start_of_day(t['credit_date'])
            for t in interest_txs
            if t.get('credited_to_bank_account') and t.get('credit_date')
        ]
        last_paid = max(paid_dates) if paid_dates else b_dt
        if eval_dt <= last_paid:
            return 0.0
        stub_days = (eval_dt - last_paid).days
        return round(max(0.0, p * r * stub_days / 365.0), 2)

    @staticmethod
    def current_fd_value(fd: dict, interest_txs: list, as_of: datetime = None) -> float:
        eval_dt = _utc_start_of_day(as_of or datetime.now(timezone.utc))
        b_dt = _utc_start_of_day(fd.get('booking_date'))
        if eval_dt < b_dt:
            return 0.0

        status = fd.get('status', 'Active')
        if status not in ('Active', 'Awaiting Instructions'):
            closed_at = _utc_start_of_day(fd.get('closed_at')) if fd.get('closed_at') else None
            if as_of is not None and closed_at and eval_dt < closed_at:
                # Historical snapshot before closure
                sim_fd = dict(fd)
                sim_fd['status'] = 'Active'
                return round(float(fd.get('principal_amount') or 0.0) + BankingCalculator.accrued_interest(sim_fd, interest_txs, as_of=eval_dt), 2)
            return 0.0

        p = float(fd.get('principal_amount') or 0.0)
        return round(p + BankingCalculator.accrued_interest(fd, interest_txs, as_of=eval_dt), 2)

    @staticmethod
    def maturity_quote(
        fd: dict,
        interest_txs: list,
        execution_date: datetime,
        is_premature: bool = False,
        penalty_rate_percent: float = 0.0,
        tds_amount: float = 0.0,
        manual_maturity_override: float = None,
    ) -> dict:
        b_dt = _utc_start_of_day(fd.get('booking_date'))
        m_dt = _utc_start_of_day(fd.get('maturity_date'))
        exec_dt = _utc_start_of_day(execution_date)
        eff_end = min(exec_dt, m_dt) if is_premature else m_dt
        p = float(fd.get('principal_amount') or 0.0)
        eff_rate = max(0.0, float(fd.get('interest_rate') or 0.0) - (float(penalty_rate_percent or 0.0) if is_premature else 0.0))

        already_paid_gross = sum(float(t.get('gross_interest') or 0.0) for t in interest_txs if t.get('credited_to_bank_account'))
        already_recognized_gross = sum(float(t.get('gross_interest') or 0.0) for t in interest_txs)

        if manual_maturity_override is not None and float(manual_maturity_override) > 0:
            gross_earned = max(0.0, float(manual_maturity_override) - p)
        elif not is_premature and fd.get('bank_confirmed_maturity_amount') is not None:
            gross_earned = max(0.0, float(fd['bank_confirmed_maturity_amount']) - p)
        elif fd.get('deposit_kind') == 'Recurring Deposit (RD)':
            gross_earned = BankingCalculator.calculate_rd_accrued_interest(fd, as_of=eff_end)
        elif fd.get('interest_type') == 'Cumulative':
            gross_mat = BankingCalculator.calculate_cumulative_maturity(
                p, eff_rate, b_dt, eff_end,
                fd.get('compounding_frequency', 'Quarterly'),
                fd.get('calculation_convention', 'Indian Bank Quarterly Compounding'),
            )
            gross_earned = max(0.0, gross_mat - p)
        else:
            elapsed_days = max(0, (eff_end - b_dt).days)
            calc_gross = p * (eff_rate / 100.0) * elapsed_days / 365.0
            gross_earned = max(calc_gross, already_paid_gross)

        unrecognized_gross = round(max(0.0, gross_earned - already_recognized_gross), 2)
        if fd.get('interest_type') == 'Cumulative':
            unpaid_gross = round(max(0.0, gross_earned - float(fd.get('tds_deducted_total') or 0.0)), 2)
        else:
            unpaid_gross = round(max(0.0, gross_earned - already_paid_gross), 2)

        safe_tds = round(max(0.0, min(float(tds_amount or 0.0), unpaid_gross)), 2)
        net_unpaid_int = round(unpaid_gross - safe_tds, 2)
        total_net_payout = round(p + net_unpaid_int, 2)

        return {
            'principal_amount': round(p, 2),
            'gross_interest_earned': round(gross_earned, 2),
            'unrecognized_gross': unrecognized_gross,
            'unpaid_gross': unpaid_gross,
            'tds_amount': safe_tds,
            'net_unpaid_interest': net_unpaid_int,
            'total_net_payout': total_net_payout,
            'effective_rate': eff_rate,
        }

    @staticmethod
    def urgency_status(fd: dict, today: datetime = None) -> dict:
        status = fd.get('status', 'Active')
        if status not in ('Active', 'Awaiting Instructions'):
            return {'key': 'closed', 'label': 'Closed / Renewed', 'days_remaining': None, 'color': 'slate'}

        today_d = _utc_start_of_day(today or datetime.now(timezone.utc))
        mat_d = _utc_start_of_day(fd.get('maturity_date'))
        rem_days = (mat_d - today_d).days

        if status == 'Awaiting Instructions' or rem_days < 0:
            return {'key': 'actionRequired', 'label': 'Action Required', 'days_remaining': rem_days, 'color': 'rose'}
        if rem_days <= 7:
            return {'key': 'nearMaturity', 'label': 'Near Maturity (0–7 Days)', 'days_remaining': rem_days, 'color': 'amber'}
        if rem_days <= 30:
            return {'key': 'upcoming', 'label': 'Upcoming (8–30 Days)', 'days_remaining': rem_days, 'color': 'blue'}
        return {'key': 'normal', 'label': 'Normal (> 30 Days)', 'days_remaining': rem_days, 'color': 'emerald'}

    @staticmethod
    def credit_card_outstanding(card: dict, cc_txs: list, as_of: datetime = None) -> float:
        bal = float(card.get('opening_outstanding') or 0.0)
        for t in cc_txs:
            t_dt = t.get('transaction_date')
            if as_of is not None and t_dt is not None and t_dt > as_of:
                continue
            bal += float(t.get('signed_amount') or 0.0)
        return round(max(0.0, bal), 2)

    @staticmethod
    def credit_card_metrics(card: dict, cc_txs: list) -> dict:
        outstanding = BankingCalculator.credit_card_outstanding(card, cc_txs)
        limit = float(card.get('credit_limit') or 0.0)
        available = max(0.0, limit - outstanding)
        util_pct = min(100.0, max(0.0, (outstanding / limit * 100.0))) if limit > 0 else 0.0
        return {
            'outstanding': round(outstanding, 2),
            'available_credit': round(available, 2),
            'utilization_pct': round(util_pct, 1),
        }


class BankingService:
    @staticmethod
    def create_bank_account(data: dict) -> int:
        acc_id = BankAccountRepository.create(data)
        acc = BankAccountRepository.get_by_id(acc_id)
        opening_bal = float(data.get('opening_balance') or 0.0)
        if opening_bal > 0:
            idem = f"opening-{acc['uuid']}"
            if not BankTransactionRepository.find_by_idempotency_key(idem):
                BankTransactionRepository.create({
                    'account_id': acc_id,
                    'transaction_date': data.get('opening_balance_date') or datetime.now(timezone.utc),
                    'transaction_type': 'Opening Balance',
                    'entry_side': 'Credit',
                    'amount': opening_bal,
                    'description': 'Opening Balance',
                    'idempotency_key': idem,
                })
        return acc_id

    @staticmethod
    def ensure_default_cash_in_hand_account(category_id: int = None) -> dict:
        accounts = BankAccountRepository.get_all()
        existing = next((a for a in accounts if a['is_cash_in_hand'] or a['account_type'] == 'Cash in Hand'), None)
        if existing:
            if category_id and not existing.get('category_id'):
                BankAccountRepository.link_to_category(existing['id'], category_id)
                existing = BankAccountRepository.get_by_id(existing['id'])
            return existing

        inst_id = BankInstitutionRepository.find_or_create('Cash', short_code='CASH')
        acc_id = BankingService.create_bank_account({
            'bank_name': 'Cash',
            'institution_id': inst_id,
            'category_id': category_id,
            'nickname': 'Cash in Hand',
            'account_type': 'Cash in Hand',
            'is_cash_in_hand': True,
            'opening_balance': 0.0,
            'status': 'Active',
        })
        return BankAccountRepository.get_by_id(acc_id)

    @staticmethod
    def transfer_between_accounts(source_id: int, dest_id: int, amount: float, tx_date: datetime, description: str = '', notes: str = '', ref: str = ''):
        group_uuid, _, _ = BankingService.transfer_between_accounts_paired(
            source_id=source_id,
            dest_id=dest_id,
            amount=amount,
            tx_date=tx_date,
            description=description,
            notes=notes,
            ref=ref,
        )
        return group_uuid

    @staticmethod
    def transfer_between_accounts_paired(
        source_id: int,
        dest_id: int,
        amount: float,
        tx_date: datetime,
        description: str = '',
        notes: str = '',
        ref: str = '',
        custom_out_description: str = '',
        custom_in_description: str = '',
    ):
        amt = round(float(amount or 0.0), 2)
        if amt <= 0:
            raise BankingValidationError("Transfer amount must be positive.")
        if source_id == dest_id:
            raise BankingValidationError("Source and destination accounts cannot be the same.")

        src = BankAccountRepository.get_by_id(source_id)
        dst = BankAccountRepository.get_by_id(dest_id)
        if not src or not dst:
            raise BankingValidationError("Invalid source or destination account.")

        group_uuid = str(uuid.uuid4())
        desc_out = (custom_out_description or description or '').strip() or f"Transfer to {dst['display_title']}"
        desc_in = (custom_in_description or description or '').strip() or f"Transfer from {src['display_title']}"

        out_id, _ = BankTransactionRepository.create({
            'account_id': source_id,
            'transaction_date': tx_date,
            'transaction_type': 'Bank Transfer Out',
            'entry_side': 'Debit',
            'amount': amt,
            'counterparty_account_uuid': dst['uuid'],
            'transfer_group_uuid': group_uuid,
            'description': desc_out,
            'notes': notes,
            'reference_number': ref,
        })
        in_id, _ = BankTransactionRepository.create({
            'account_id': dest_id,
            'transaction_date': tx_date,
            'transaction_type': 'Bank Transfer In',
            'entry_side': 'Credit',
            'amount': amt,
            'counterparty_account_uuid': src['uuid'],
            'transfer_group_uuid': group_uuid,
            'description': desc_in,
            'notes': notes,
            'reference_number': ref,
        })
        return group_uuid, out_id, in_id

    @staticmethod
    def link_existing_transfer_pair(imported_tx_id: int, peer_tx_id: int) -> dict:
        tx = BankTransactionRepository.get_by_id(int(imported_tx_id))
        peer = BankTransactionRepository.get_by_id(int(peer_tx_id))
        if not tx or not peer:
            raise BankingValidationError("Selected counterparty transaction could not be found.")
        if tx.get('account_id') == peer.get('account_id'):
            raise BankingValidationError("Paired transfer accounts must be different.")
        if tx.get('transfer_group_uuid') or peer.get('transfer_group_uuid'):
            raise BankingValidationError("One of the selected transactions is already linked to a transfer.")
        if tx.get('entry_side') == peer.get('entry_side'):
            raise BankingValidationError("Counterparty transaction must be on the opposite Credit/Debit side.")

        tx_acc = BankAccountRepository.get_by_id(tx['account_id'])
        peer_acc = BankAccountRepository.get_by_id(peer['account_id'])
        if not tx_acc or not peer_acc:
            raise BankingValidationError("Counterparty bank account not found.")

        previous_peer_type = peer['transaction_type']
        group_uuid = str(uuid.uuid4())
        is_imported_debit = (tx.get('entry_side') == 'Debit')
        imported_type = 'Bank Transfer Out' if is_imported_debit else 'Bank Transfer In'
        peer_type = 'Bank Transfer In' if is_imported_debit else 'Bank Transfer Out'

        BankTransactionRepository.set_transfer_link(tx['id'], group_uuid, peer_acc['uuid'], imported_type)
        BankTransactionRepository.set_transfer_link(peer['id'], group_uuid, tx_acc['uuid'], peer_type)

        stamp = datetime.now(timezone.utc).strftime('%d-%m-%Y %H:%M UTC')
        old_p_log = (peer.get('audit_log') or '').strip()
        p_log = f"{old_p_log}\nPaired with {tx_acc['display_title']} on {stamp}".strip() if old_p_log else f"Paired with {tx_acc['display_title']} on {stamp}"
        p_ref = (peer.get('reference_number') or '').strip() or (tx.get('reference_number') or '').strip()
        BankTransactionRepository.update(peer['id'], {
            'amount': peer['amount'],
            'transaction_date': peer.get('transaction_date'),
            'transaction_type': peer_type,
            'entry_side': peer['entry_side'],
            'description': peer.get('description') or peer_type,
            'notes': peer.get('notes') or '',
            'reference_number': p_ref,
            'audit_log': p_log,
            'linked_expense_uuid': peer.get('linked_expense_uuid'),
        })
        return {
            'imported_tx_id': tx['id'],
            'existing_peer_tx_id': peer['id'],
            'previous_peer_type': previous_peer_type,
        }

    @staticmethod
    def unlink_existing_transfer_links(links: list):
        for link in links or []:
            try:
                imp_id = link.get('imported_tx_id')
                peer_id = link.get('existing_peer_tx_id')
                prev_type = link.get('previous_peer_type')
                if imp_id is not None:
                    BankTransactionRepository.clear_transfer_link(int(imp_id))
                if peer_id is not None:
                    BankTransactionRepository.clear_transfer_link(int(peer_id), prev_type)
            except Exception:
                pass

    @staticmethod
    def matching_unlinked_peers(for_date: datetime, amount: float, is_transfer_out: bool, counterparty_acc_id: int) -> list:
        amt = round(float(amount or 0.0), 2)
        if amt <= 0 or not for_date or not counterparty_acc_id:
            return []
        expected_side = 'Credit' if is_transfer_out else 'Debit'
        txs = BankTransactionRepository.get_by_account(int(counterparty_acc_id))
        candidates = []
        target_date = for_date.date() if hasattr(for_date, 'date') else for_date
        for t in txs:
            if t.get('transfer_group_uuid'):
                continue
            if t.get('entry_side') != expected_side:
                continue
            if abs(float(t.get('amount') or 0.0) - amt) > 0.50:
                continue
            tx_dt = t.get('transaction_date')
            if not tx_dt:
                continue
            day_diff = abs((tx_dt.date() - target_date).days)
            if day_diff > 3:
                continue
            created_ts = t['created_at'].timestamp() if t.get('created_at') else 0.0
            candidates.append((day_diff, -created_ts, t))
        candidates.sort(key=lambda item: (item[0], item[1]))
        results = []
        for day_diff, _, t in candidates:
            tx_dt = t['transaction_date']
            results.append({
                'id': t['id'],
                'date_display': tx_dt.strftime('%d %b %Y'),
                'date_iso': tx_dt.strftime('%Y-%m-%d'),
                'description': t.get('description') or t.get('transaction_type') or '',
                'amount': round(float(t.get('amount') or 0.0), 2),
                'entry_side': t.get('entry_side') or '',
                'transaction_type': t.get('transaction_type') or '',
                'reference_number': t.get('reference_number') or '',
                'day_diff': day_diff,
            })
        return results

    @staticmethod
    def apply_transfer_linkage(
        tx_id: int,
        counterparty_acc_id: int,
        is_transfer_out: bool,
        existing_unlinked_peer_id: int = None,
    ):
        tx = BankTransactionRepository.get_by_id(int(tx_id))
        if not tx or not tx.get('account_id'):
            raise BankingValidationError("Missing bank account for transaction.")
        current_acc = BankAccountRepository.get_by_id(tx['account_id'])
        counterparty = BankAccountRepository.get_by_id(int(counterparty_acc_id))
        if not current_acc or not counterparty:
            raise BankingValidationError("Counterparty bank account not found.")
        if current_acc['id'] == counterparty['id']:
            raise BankingValidationError("Source and destination accounts cannot be the same.")

        new_tx_type = 'Bank Transfer Out' if is_transfer_out else 'Bank Transfer In'
        new_side = 'Debit' if is_transfer_out else 'Credit'
        peer_type = 'Bank Transfer In' if is_transfer_out else 'Bank Transfer Out'
        peer_side = 'Credit' if is_transfer_out else 'Debit'

        desc_val = (tx.get('description') or '').strip()
        all_known_types_lower = {tt.lower() for tt in (BANK_ALL_CREDIT_TYPES + BANK_ALL_DEBIT_TYPES + ['Opening Balance', 'FD Renewal', 'FD Creation', 'FD Closure', 'FD Interest Payout', 'TDS Deduction', 'Credit Card Bill Payment', 'Adjustment'])}
        is_generic = (
            not desc_val
            or desc_val.startswith('Transfer to ')
            or desc_val.startswith('Transfer from ')
            or desc_val.lower() in all_known_types_lower
        )
        new_desc = (
            f"Transfer to {counterparty['display_title']}"
            if is_transfer_out
            else f"Transfer from {counterparty['display_title']}"
        ) if is_generic else desc_val

        stamp = datetime.now(timezone.utc).strftime('%d-%m-%Y %H:%M UTC')
        tx_dt = tx.get('transaction_date') or datetime.now(timezone.utc)
        amt = round(float(tx.get('amount') or 0.0), 2)
        notes = tx.get('notes') or ''
        ref = tx.get('reference_number') or ''
        existing_group = tx.get('transfer_group_uuid')

        if existing_group:
            BankTransactionRepository.update(tx['id'], {
                'amount': amt,
                'transaction_date': tx_dt,
                'transaction_type': new_tx_type,
                'entry_side': new_side,
                'description': new_desc,
                'notes': notes,
                'reference_number': ref,
                'audit_log': tx.get('audit_log') or '',
                'linked_expense_uuid': None,
            })
            BankTransactionRepository.set_transfer_link(tx['id'], existing_group, counterparty['uuid'], new_tx_type)

            peers = [p for p in BankTransactionRepository.get_by_transfer_group(existing_group) if p['id'] != tx['id']]
            if peers:
                primary_peer = peers[0]
                for extra in peers[1:]:
                    BankTransactionRepository.delete(extra['id'])
                p_desc = (primary_peer.get('description') or '').strip()
                p_generic = (not p_desc) or p_desc.startswith('Transfer to ') or p_desc.startswith('Transfer from ')
                new_p_desc = (
                    f"Transfer from {current_acc['display_title']}"
                    if is_transfer_out
                    else f"Transfer to {current_acc['display_title']}"
                ) if p_generic else p_desc
                old_p_log = (primary_peer.get('audit_log') or '').strip()
                p_log = f"{old_p_log}\nSynced transfer update on {stamp}".strip() if old_p_log else f"Synced transfer update on {stamp}"
                BankTransactionRepository.update_transfer_peer(
                    tx_id=primary_peer['id'],
                    account_id=counterparty['id'],
                    amount=amt,
                    tx_date=tx_dt,
                    tx_type=peer_type,
                    entry_side=peer_side,
                    counterparty_acc_uuid=current_acc['uuid'],
                    description=new_p_desc,
                    notes=notes,
                    reference_number=ref,
                    audit_log=p_log,
                )
            else:
                BankTransactionRepository.create({
                    'account_id': counterparty['id'],
                    'transaction_date': tx_dt,
                    'transaction_type': peer_type,
                    'entry_side': peer_side,
                    'amount': amt,
                    'counterparty_account_uuid': current_acc['uuid'],
                    'transfer_group_uuid': existing_group,
                    'description': f"Transfer from {current_acc['display_title']}" if is_transfer_out else f"Transfer to {current_acc['display_title']}",
                    'notes': notes,
                    'reference_number': ref,
                })
        else:
            group_uuid = str(uuid.uuid4())
            BankTransactionRepository.update(tx['id'], {
                'amount': amt,
                'transaction_date': tx_dt,
                'transaction_type': new_tx_type,
                'entry_side': new_side,
                'description': new_desc,
                'notes': notes,
                'reference_number': ref,
                'audit_log': tx.get('audit_log') or '',
                'linked_expense_uuid': None,
            })
            BankTransactionRepository.set_transfer_link(tx['id'], group_uuid, counterparty['uuid'], new_tx_type)

            linked_existing = False
            if existing_unlinked_peer_id:
                match_peer = BankTransactionRepository.get_by_id(int(existing_unlinked_peer_id))
                if (
                    match_peer
                    and not match_peer.get('transfer_group_uuid')
                    and match_peer.get('account_id') == counterparty['id']
                    and match_peer['id'] != tx['id']
                ):
                    old_m_log = (match_peer.get('audit_log') or '').strip()
                    m_log = f"{old_m_log}\nPaired as transfer on {stamp}".strip() if old_m_log else f"Paired as transfer on {stamp}"
                    m_ref = (match_peer.get('reference_number') or '').strip() or ref
                    BankTransactionRepository.update_transfer_peer(
                        tx_id=match_peer['id'],
                        account_id=counterparty['id'],
                        amount=amt,
                        tx_date=tx_dt,
                        tx_type=peer_type,
                        entry_side=peer_side,
                        counterparty_acc_uuid=current_acc['uuid'],
                        description=match_peer.get('description') or peer_type,
                        notes=match_peer.get('notes') or notes,
                        reference_number=m_ref,
                        audit_log=m_log,
                    )
                    BankTransactionRepository.set_transfer_link(match_peer['id'], group_uuid, current_acc['uuid'], peer_type)
                    linked_existing = True

            if not linked_existing:
                BankTransactionRepository.create({
                    'account_id': counterparty['id'],
                    'transaction_date': tx_dt,
                    'transaction_type': peer_type,
                    'entry_side': peer_side,
                    'amount': amt,
                    'counterparty_account_uuid': current_acc['uuid'],
                    'transfer_group_uuid': group_uuid,
                    'description': f"Transfer from {current_acc['display_title']}" if is_transfer_out else f"Transfer to {current_acc['display_title']}",
                    'notes': notes,
                    'reference_number': ref,
                })

    @staticmethod
    def unlink_transfer_relationship(tx_id: int, delete_counterparty_entry: bool = True):
        tx = BankTransactionRepository.get_by_id(int(tx_id))
        if not tx or not tx.get('transfer_group_uuid'):
            return
        group_uuid = tx['transfer_group_uuid']
        stamp = datetime.now(timezone.utc).strftime('%d-%m-%Y %H:%M UTC')
        peers = [p for p in BankTransactionRepository.get_by_transfer_group(group_uuid) if p['id'] != tx['id']]
        for peer in peers:
            if delete_counterparty_entry:
                BankTransactionRepository.delete(peer['id'])
            else:
                new_peer_type = peer['transaction_type']
                if new_peer_type in ('Bank Transfer Out', 'Bank Transfer In'):
                    new_peer_type = 'Deposit' if peer.get('entry_side') == 'Credit' else 'Withdrawal'
                old_p_log = (peer.get('audit_log') or '').strip()
                p_log = f"{old_p_log}\nUnlinked from transfer on {stamp}".strip() if old_p_log else f"Unlinked from transfer on {stamp}"
                BankTransactionRepository.clear_transfer_link(peer['id'], new_peer_type)
                BankTransactionRepository.update(peer['id'], {
                    'amount': peer['amount'],
                    'transaction_date': peer.get('transaction_date'),
                    'transaction_type': new_peer_type,
                    'entry_side': peer['entry_side'],
                    'description': peer.get('description') or new_peer_type,
                    'notes': peer.get('notes') or '',
                    'reference_number': peer.get('reference_number') or '',
                    'audit_log': p_log,
                    'linked_expense_uuid': peer.get('linked_expense_uuid'),
                })
        BankTransactionRepository.clear_transfer_link(tx['id'], None)

    @staticmethod
    def withdraw_cash_to_hand(source_id: int, amount: float, tx_date: datetime, description: str = '', notes: str = ''):
        src = BankAccountRepository.get_by_id(source_id)
        if not src:
            raise BankingValidationError("Source account not found.")
        cash_acc = BankingService.ensure_default_cash_in_hand_account(src.get('category_id'))
        group_uuid = BankingService.transfer_between_accounts(
            source_id, cash_acc['id'], amount, tx_date,
            description=description or "Cash Withdrawal → Cash in Hand",
            notes=notes,
        )
        return group_uuid

    @staticmethod
    def record_bank_transaction(
        account_id: int,
        tx_type: str,
        amount: float,
        tx_date: datetime,
        description: str = '',
        entry_side: str = None,
        notes: str = '',
        reference_number: str = '',
        link_as_expense: bool = False,
        expense_category_id: int = None,
        merchant: str = '',
    ) -> int:
        amt = round(float(amount or 0.0), 2)
        if amt <= 0:
            raise BankingValidationError("Amount must be greater than zero.")
        acc = BankAccountRepository.get_by_id(account_id)
        if not acc:
            raise BankingValidationError("Bank account not found.")

        side = entry_side or bank_tx_default_side(tx_type)

        can_expense = (
            tx_type in EXPENSE_LINKABLE_BANK_TYPES and not (tx_type == 'Adjustment' and side != 'Debit')
        )
        if link_as_expense and not can_expense:
            raise BankingValidationError(f"Transaction type '{tx_type}' cannot be linked as an expense.")

        tx_uuid = str(uuid.uuid4())
        exp_uuid = None
        if link_as_expense:
            source_type = 'Cash in Hand' if acc['is_cash_in_hand'] else 'Bank Account'
            _, exp_uuid = ExpenseEntryRepository.create({
                'expense_category_id': expense_category_id,
                'title': description.strip() or tx_type,
                'amount': amt,
                'expense_date': tx_date,
                'payment_source': source_type,
                'source_label': acc['display_title'],
                'linked_bank_account_uuid': acc['uuid'],
                'linked_bank_tx_uuid': tx_uuid,
                'merchant': merchant,
                'notes': notes,
            })

        tx_id, _ = BankTransactionRepository.create({
            'uuid': tx_uuid,
            'account_id': account_id,
            'transaction_date': tx_date,
            'transaction_type': tx_type,
            'entry_side': side,
            'amount': amt,
            'description': description.strip() or tx_type,
            'notes': notes,
            'reference_number': reference_number,
            'linked_expense_uuid': exp_uuid,
        })
        return tx_id

    @staticmethod
    def record_savings_interest(account_id: int, gross_interest: float, tds_amount: float, credit_date: datetime, notes: str = '', ref: str = '') -> int:
        gross = round(float(gross_interest or 0.0), 2)
        if gross <= 0:
            raise BankingValidationError("Gross interest must be positive.")
        acc = BankAccountRepository.get_by_id(account_id)
        if not acc:
            raise BankingValidationError("Account not found.")
        if acc.get('is_cash_in_hand') or acc.get('account_type') == 'Cash in Hand':
            raise BankingValidationError("Cash in Hand wallets cannot record bank passive interest.")
        safe_tds = round(max(0.0, min(float(tds_amount or 0.0), gross)), 2)
        net_credit = round(gross - safe_tds, 2)
        fy = BankingCalculator.indian_financial_year(credit_date)

        tx_id, tx_uuid = BankTransactionRepository.create({
            'account_id': account_id,
            'transaction_date': credit_date,
            'transaction_type': 'Interest Credit',
            'entry_side': 'Credit',
            'amount': net_credit,
            'description': f"Savings Interest ({fy})" + (f" [Gross ₹{gross:.2f}, TDS ₹{safe_tds:.2f}]" if safe_tds > 0 else ""),
            'notes': notes,
            'reference_number': ref,
        })
        PassiveIncomeEntryRepository.create({
            'bank_account_id': account_id,
            'income_source': 'Bank Interest Income',
            'income_type': 'Savings Interest',
            'bank_name': acc['bank_name'],
            'linked_bank_tx_uuid': tx_uuid,
            'gross_amount': gross,
            'tds_amount': safe_tds,
            'net_amount': net_credit,
            'credit_date': credit_date,
            'financial_year': fy,
            'idempotency_key': f"savings-int-{tx_uuid}",
            'notes': notes,
        })
        return tx_id

    @staticmethod
    def update_bank_transaction(
        tx_id: int,
        amount: float,
        tx_date: datetime,
        description: str,
        notes: str = '',
        reference_number: str = '',
        transaction_type: str = None,
        entry_side: str = None,
        tds_amount: float = None,
        link_as_expense: bool = False,
        expense_category_id: int = None,
        merchant: str = '',
    ):
        tx = BankTransactionRepository.get_by_id(tx_id)
        if not tx:
            raise BankingValidationError("Transaction not found.")

        old_type = tx['transaction_type']
        effective_type = transaction_type or old_type
        amt = round(float(amount or 0.0), 2)
        if effective_type == 'FD Renewal':
            if amt < 0:
                raise BankingValidationError("Amount cannot be negative.")
        elif amt <= 0:
            raise BankingValidationError("Amount must be positive.")

        if transaction_type and transaction_type != old_type:
            if entry_side is None and transaction_type != 'Adjustment':
                new_side = bank_tx_default_side(transaction_type)
            else:
                new_side = entry_side or tx['entry_side']
        else:
            new_side = entry_side or tx['entry_side']

        clean_desc = (description or '').strip()
        if not clean_desc or (transaction_type and transaction_type != old_type and clean_desc == old_type):
            clean_desc = effective_type

        fy = BankingCalculator.indian_financial_year(tx_date)

        # Sync interest & TDS if Interest Credit or FD Interest Payout (or handle type toggle)
        pi = PassiveIncomeEntryRepository.find_by_bank_tx(tx['uuid'])
        fd_linked = bool(pi and pi.get('linked_fd_interest_uuid'))
        tx_ledger_amt = amt

        if fd_linked and pi:
            new_tds = round(float(tds_amount), 2) if tds_amount is not None else float(pi['tds_amount'] or 0.0)
            new_gross = round(amt, 2)
            new_tds = round(max(0.0, min(new_tds, new_gross)), 2)
            tx_ledger_amt = round(max(0.0, new_gross - new_tds), 2)
            PassiveIncomeEntryRepository.update_amounts(pi['id'], new_gross, new_tds, tx_ledger_amt, credit_date=tx_date, fy=fy)
            fd_int = FDInterestRepository.get_by_uuid(pi['linked_fd_interest_uuid'])
            if fd_int:
                old_tds = float(fd_int['tds_amount'] or 0.0)
                FDInterestRepository.update_amounts(fd_int['id'], new_gross, new_tds, tx_ledger_amt, credit_date=tx_date, fy=fy)
                fd = FixedDepositRepository.get_by_id(fd_int['fd_id'])
                if fd:
                    new_total_tds = max(0.0, float(fd['tds_deducted_total'] or 0.0) - old_tds + new_tds)
                    FixedDepositRepository.update_fields(fd['id'], {'ZTDSDEDUCTEDTOTAL': round(new_total_tds, 2)})
        else:
            acc_for_pi = BankAccountRepository.get_by_id(tx['account_id'])
            is_cash_acc = bool(acc_for_pi and (acc_for_pi.get('is_cash_in_hand') or acc_for_pi.get('account_type') == 'Cash in Hand'))
            if effective_type == 'Interest Credit' and not is_cash_acc:
                if pi is not None:
                    new_tds = round(float(tds_amount), 2) if tds_amount is not None else float(pi['tds_amount'] or 0.0)
                    new_gross = round(amt, 2)
                    safe_tds = round(max(0.0, min(new_tds, new_gross)), 2)
                    tx_ledger_amt = round(max(0.0, new_gross - safe_tds), 2)
                    PassiveIncomeEntryRepository.update_amounts(pi['id'], new_gross, safe_tds, tx_ledger_amt, credit_date=tx_date, fy=fy)
                elif acc_for_pi is not None:
                    safe_tds = round(max(0.0, min(float(tds_amount or 0.0), amt)), 2)
                    tx_ledger_amt = round(max(0.0, amt - safe_tds), 2)
                    PassiveIncomeEntryRepository.create({
                        'bank_account_id': tx['account_id'],
                        'income_source': 'Bank Interest Income',
                        'income_type': 'Savings Interest',
                        'bank_name': acc_for_pi['bank_name'],
                        'linked_bank_tx_uuid': tx['uuid'],
                        'gross_amount': amt,
                        'tds_amount': safe_tds,
                        'net_amount': tx_ledger_amt,
                        'credit_date': tx_date,
                        'financial_year': fy,
                        'idempotency_key': f"bank-int-{tx['uuid']}",
                        'notes': notes,
                    })
            elif effective_type != 'Interest Credit' and pi is not None:
                PassiveIncomeEntryRepository.delete(pi['id'])

        # Sync Opening Balance
        if effective_type == 'Opening Balance':
            BankAccountRepository.set_opening_balance(tx['account_id'], tx_ledger_amt)

        # Sync transfer peer
        if tx.get('transfer_group_uuid'):
            peers = BankTransactionRepository.get_by_transfer_group(tx['transfer_group_uuid'])
            for p in peers:
                if p['id'] != tx_id:
                    BankTransactionRepository.update(p['id'], {
                        'amount': tx_ledger_amt,
                        'transaction_date': tx_date,
                        'transaction_type': p['transaction_type'],
                        'entry_side': p['entry_side'],
                        'description': p['description'],
                        'notes': notes,
                        'reference_number': reference_number,
                        'audit_log': p.get('audit_log') or '',
                        'linked_expense_uuid': p.get('linked_expense_uuid'),
                    })

        # Sync credit card bill payment peer
        if tx.get('linked_credit_card_tx_uuid'):
            cc_tx = CreditCardTransactionRepository.get_by_uuid(tx['linked_credit_card_tx_uuid'])
            if cc_tx:
                CreditCardTransactionRepository.update(cc_tx['id'], {
                    'amount': tx_ledger_amt,
                    'transaction_date': tx_date,
                    'description': cc_tx['description'],
                    'merchant': cc_tx['merchant'],
                    'notes': notes,
                    'reference_number': reference_number,
                })

        # Sync Expense linking
        exp_uuid = tx.get('linked_expense_uuid')
        can_expense = effective_type in EXPENSE_LINKABLE_BANK_TYPES and new_side == 'Debit'
        if link_as_expense and can_expense:
            if exp_uuid:
                exp = ExpenseEntryRepository.get_by_uuid(exp_uuid)
                if exp:
                    ExpenseEntryRepository.update(exp['id'], {
                        'expense_category_id': expense_category_id,
                        'amount': tx_ledger_amt,
                        'expense_date': tx_date,
                        'title': clean_desc,
                        'merchant': merchant,
                        'notes': notes,
                    })
            else:
                acc = BankAccountRepository.get_by_id(tx['account_id'])
                _, exp_uuid = ExpenseEntryRepository.create({
                    'expense_category_id': expense_category_id,
                    'title': clean_desc,
                    'amount': tx_ledger_amt,
                    'expense_date': tx_date,
                    'payment_source': 'Cash in Hand' if (acc and acc['is_cash_in_hand']) else 'Bank Account',
                    'source_label': acc['display_title'] if acc else '',
                    'linked_bank_account_uuid': acc['uuid'] if acc else None,
                    'linked_bank_tx_uuid': tx['uuid'],
                    'merchant': merchant,
                    'notes': notes,
                })
        elif exp_uuid:
            exp = ExpenseEntryRepository.get_by_uuid(exp_uuid)
            if exp:
                ExpenseEntryRepository.delete(exp['id'])
            exp_uuid = None

        stamp = datetime.now(timezone.utc).strftime('%d-%m-%Y %H:%M UTC')
        old_log = (tx.get('audit_log') or '').strip()
        type_note = f", {old_type} -> {effective_type}" if old_type != effective_type else ""
        audit_entry = f"[{stamp}] Edited: amt {tx['amount']:.2f} -> {tx_ledger_amt:.2f}{type_note}"
        new_log = f"{old_log}\n{audit_entry}".strip() if old_log else audit_entry

        BankTransactionRepository.update(tx_id, {
            'amount': tx_ledger_amt,
            'transaction_date': tx_date,
            'transaction_type': effective_type,
            'entry_side': new_side,
            'description': clean_desc,
            'notes': notes,
            'reference_number': reference_number,
            'audit_log': new_log,
            'linked_expense_uuid': exp_uuid,
        })

    @staticmethod
    def delete_bank_transaction(tx_id: int):
        tx = BankTransactionRepository.get_by_id(tx_id)
        if not tx:
            return

        # 1. Transfer peer
        if tx.get('transfer_group_uuid'):
            for p in BankTransactionRepository.get_by_transfer_group(tx['transfer_group_uuid']):
                if p['id'] != tx_id:
                    BankTransactionRepository.delete(p['id'])

        # 2. Passive income & FD interest link
        pi = PassiveIncomeEntryRepository.find_by_bank_tx(tx['uuid'])
        if pi:
            if pi.get('linked_fd_interest_uuid'):
                fd_int = FDInterestRepository.get_by_uuid(pi['linked_fd_interest_uuid'])
                if fd_int:
                    fd = FixedDepositRepository.get_by_id(fd_int['fd_id'])
                    if fd:
                        new_tds = max(0.0, float(fd['tds_deducted_total'] or 0.0) - float(fd_int['tds_amount'] or 0.0))
                        FixedDepositRepository.update_fields(fd['id'], {'ZTDSDEDUCTEDTOTAL': round(new_tds, 2)})
                    FDInterestRepository.delete(fd_int['id'])
            PassiveIncomeEntryRepository.delete(pi['id'])

        # 3. Linked expense
        if tx.get('linked_expense_uuid'):
            exp = ExpenseEntryRepository.get_by_uuid(tx['linked_expense_uuid'])
            if exp:
                ExpenseEntryRepository.delete(exp['id'])

        # 4. Linked credit card tx (bill payment)
        if tx.get('linked_credit_card_tx_uuid'):
            cc_tx = CreditCardTransactionRepository.get_by_uuid(tx['linked_credit_card_tx_uuid'])
            if cc_tx:
                CreditCardTransactionRepository.delete(cc_tx['id'])

        # 5. Opening balance reset
        if tx['transaction_type'] == 'Opening Balance':
            BankAccountRepository.set_opening_balance(tx['account_id'], 0.0)

        BankTransactionRepository.delete(tx_id)

    @staticmethod
    def is_salary_credit(tx: dict) -> bool:
        return bool(tx and tx.get('transaction_type') == 'Salary / Income Credit')

    @staticmethod
    def can_toggle_salary_status(tx: dict) -> bool:
        if not tx or tx.get('entry_side') != 'Credit':
            return False
        if (
            tx.get('transfer_group_uuid')
            or tx.get('linked_fd_uuid')
            or tx.get('linked_credit_card_tx_uuid')
        ):
            return False
        if tx.get('transaction_type') in ('Opening Balance', 'FD Closure', 'FD Interest Payout', 'FD Renewal', 'Interest Credit'):
            return False
        return True

    @staticmethod
    def toggle_salary_status(tx_id: int, force_salary: bool = None) -> dict:
        tx = BankTransactionRepository.get_by_id(tx_id)
        if not tx:
            raise BankingValidationError("Bank transaction not found.")
        if not BankingService.can_toggle_salary_status(tx):
            raise BankingValidationError("This credit entry cannot be marked as Salary.")
        currently_salary = BankingService.is_salary_credit(tx)
        next_salary = (not currently_salary) if force_salary is None else bool(force_salary)
        new_type = 'Salary / Income Credit' if next_salary else 'Deposit'
        prev_type = tx.get('transaction_type') or 'Deposit'
        stamp = datetime.now().strftime('%d %b %Y, %I:%M %p')
        entry_note = f"Marked {new_type} (was {prev_type}) on {stamp}"
        existing_log = (tx.get('audit_log') or '').strip()
        new_log = f"{existing_log}\n{entry_note}".strip() if existing_log else entry_note
        BankTransactionRepository.update(tx_id, {
            'transaction_type': new_type,
            'audit_log': new_log,
        })
        return {
            'id': tx_id,
            'is_salary': next_salary,
            'transaction_type': new_type,
        }

    @staticmethod
    def create_fixed_deposit(data: dict) -> int:
        deposit_kind = data.get('deposit_kind') or 'Fixed Deposit (FD)'
        booking_date = data.get('booking_date') or datetime.now(timezone.utc)
        t_y = int(data.get('tenure_years') or 0)
        t_m = int(data.get('tenure_months') or 0)
        t_d = int(data.get('tenure_days') or 0)
        mat_date = data.get('maturity_date') or BankingCalculator.calculate_maturity_date(booking_date, t_y, t_m, t_d)
        rate = float(data.get('interest_rate') or 0.0)
        compounding = data.get('compounding_frequency') or 'Quarterly'
        convention = data.get('calculation_convention') or 'Indian Bank Quarterly Compounding'
        interest_type = data.get('interest_type') or 'Cumulative'
        payout_freq = data.get('payout_frequency') or ('At Maturity' if interest_type == 'Cumulative' else 'Quarterly')

        if deposit_kind == 'Recurring Deposit (RD)':
            m_inst = float(data.get('monthly_installment') or data.get('principal_amount') or 0.0)
            total_inst = int(data.get('total_installments_count') or max(1, t_y * 12 + t_m))
            paid_inst = int(data.get('installments_paid_count') if data.get('installments_paid_count') is not None else 1)
            principal = float(data.get('principal_amount') or (m_inst * paid_inst))
            proj_mat = BankingCalculator.calculate_rd_maturity(m_inst, rate, total_inst, compounding)
            data['monthly_installment'] = m_inst
            data['total_installments_count'] = total_inst
            data['installments_paid_count'] = paid_inst
            data['principal_amount'] = principal
            debit_amt = m_inst
        else:
            principal = float(data.get('principal_amount') or 0.0)
            if interest_type == 'Cumulative':
                proj_mat = BankingCalculator.calculate_cumulative_maturity(principal, rate, booking_date, mat_date, compounding, convention)
            else:
                proj_mat = round(principal + BankingCalculator.projected_non_cumulative_total_interest(principal, rate, booking_date, mat_date, convention), 2)
            debit_amt = principal

        data['booking_date'] = booking_date
        data['maturity_date'] = mat_date
        data['projected_maturity_amount'] = proj_mat
        data['payout_frequency'] = payout_freq

        fd_id, fd_uuid = FixedDepositRepository.create(data)

        if data.get('deduct_from_bank_balance', True) and data.get('bank_account_id') and debit_amt > 0:
            BankTransactionRepository.create({
                'account_id': data['bank_account_id'],
                'transaction_date': booking_date,
                'transaction_type': 'FD Creation',
                'entry_side': 'Debit',
                'amount': debit_amt,
                'linked_fd_uuid': fd_uuid,
                'linked_fd_name_snapshot': data.get('fd_name') or 'Fixed Deposit',
                'description': f"Created {deposit_kind}: {data.get('fd_name') or ''}".strip(),
                'idempotency_key': f"fd-create-{fd_uuid}",
            })
        return fd_id

    @staticmethod
    def record_rd_installment(fd_id: int, pay_date: datetime = None, deduct_from_bank: bool = True):
        fd = FixedDepositRepository.get_by_id(fd_id)
        if not fd or fd['deposit_kind'] != 'Recurring Deposit (RD)':
            raise BankingValidationError("Recurring Deposit not found.")
        m_inst = float(fd.get('monthly_installment') or 0.0)
        if m_inst <= 0:
            raise BankingValidationError("RD monthly installment amount must be positive.")

        next_num = int(fd.get('installments_paid_count') or 0) + 1
        idem = f"rd-inst-{fd['uuid']}-{next_num}"
        new_prin = round(float(fd.get('principal_amount') or 0.0) + m_inst, 2)
        FixedDepositRepository.update_fields(fd_id, {
            'ZINSTALLMENTSPAIDCOUNT': next_num,
            'ZPRINCIPALAMOUNT': new_prin,
        })

        if deduct_from_bank and fd.get('bank_account_id') and not BankTransactionRepository.find_by_idempotency_key(idem):
            BankTransactionRepository.create({
                'account_id': fd['bank_account_id'],
                'transaction_date': pay_date or datetime.now(timezone.utc),
                'transaction_type': 'FD Creation',
                'entry_side': 'Debit',
                'amount': m_inst,
                'linked_fd_uuid': fd['uuid'],
                'linked_fd_name_snapshot': fd['fd_name'],
                'description': f"RD Installment #{next_num}: {fd['fd_name']}",
                'idempotency_key': idem,
            })

    @staticmethod
    def matching_unlinked_fd_creation_debits(
        account_id: int,
        amount: float,
        around_date: datetime,
        tolerance_days: int = 5,
    ) -> list:
        target = round(float(amount or 0.0), 2)
        if target <= 0 or not account_id or not around_date:
            return []
        target_day = _utc_start_of_day(around_date).date()
        fd_keywords = (
            'fixed deposit', 'term deposit', 'td initial', 'td payin',
            'fd creation', 'open fd', 'recurring deposit',
        )
        txs = BankTransactionRepository.get_by_account(int(account_id))
        matches = []
        for t in txs:
            if t.get('entry_side') != 'Debit':
                continue
            if t.get('linked_fd_uuid'):
                continue
            if t.get('transaction_type') in ('Opening Balance', 'FD Closure'):
                continue
            if abs(float(t.get('amount') or 0.0) - target) > 0.50:
                continue
            tx_dt = t.get('transaction_date')
            if not tx_dt:
                continue
            day_diff = abs((_utc_start_of_day(tx_dt).date() - target_day).days)
            if day_diff > tolerance_days:
                continue
            text = f"{t.get('description') or ''} {t.get('notes') or ''}".lower()
            has_keyword = (t.get('transaction_type') == 'FD Creation') or any(k in text for k in fd_keywords)
            if not (has_keyword or t.get('transaction_type') == 'Investment Outflow'):
                continue
            matches.append((0 if has_keyword else 1, day_diff, t))

        matches.sort(key=lambda item: (item[0], item[1]))
        return [
            {
                'id': t['id'],
                'date_display': t['transaction_date'].strftime('%d %b %Y') if t.get('transaction_date') else '',
                'date_iso': t['transaction_date'].strftime('%Y-%m-%d') if t.get('transaction_date') else '',
                'description': t.get('description') or t.get('transaction_type') or '',
                'amount': round(float(t.get('amount') or 0.0), 2),
                'transaction_type': t.get('transaction_type') or '',
            }
            for _, _, t in matches
        ]

    @staticmethod
    def linked_fd_creation_transactions(fd: dict) -> list:
        if not fd or not fd.get('bank_account_id'):
            return []
        target_uuid = fd.get('uuid')
        expected_key = f"fd-create-{target_uuid}"
        txs = BankTransactionRepository.get_by_account(int(fd['bank_account_id']))
        return [
            t for t in txs
            if t.get('transaction_type') == 'FD Creation'
            and (t.get('linked_fd_uuid') == target_uuid or t.get('idempotency_key') == expected_key)
        ]

    @staticmethod
    def remove_fd_creation_bank_debit(fd_id: int) -> int:
        fd = FixedDepositRepository.get_by_id(int(fd_id))
        if not fd:
            raise BankingValidationError("Fixed Deposit not found.")
        matching = BankingService.linked_fd_creation_transactions(fd)
        for t in matching:
            BankTransactionRepository.delete(t['id'])
        FixedDepositRepository.update_fields(int(fd_id), {'ZDEDUCTFROMBANKBALANCE': 0})
        return len(matching)

    @staticmethod
    def record_fd_interest(
        fd_id: int,
        gross_interest: float,
        tds_amount: float,
        credit_date: datetime,
        interest_kind: str = 'Periodic Payout',
        credited_to_bank: bool = True,
        schedule_period_key: str = None,
        notes: str = '',
    ) -> int:
        fd = FixedDepositRepository.get_by_id(fd_id)
        if not fd:
            raise BankingValidationError("Fixed Deposit not found.")
        if schedule_period_key and FDInterestRepository.find_by_schedule_key(fd_id, schedule_period_key):
            raise BankingValidationError("Interest payout for this schedule period has already been recorded.")

        gross = round(float(gross_interest or 0.0), 2)
        if gross <= 0:
            raise BankingValidationError("Interest amount must be positive.")
        safe_tds = round(max(0.0, min(float(tds_amount or 0.0), gross)), 2)
        net = round(gross - safe_tds, 2)
        fy = BankingCalculator.indian_financial_year(credit_date)

        bank_tx_uuid = None
        if credited_to_bank and fd.get('bank_account_id') and net > 0:
            _, bank_tx_uuid = BankTransactionRepository.create({
                'account_id': fd['bank_account_id'],
                'transaction_date': credit_date,
                'transaction_type': 'FD Interest Payout',
                'entry_side': 'Credit',
                'amount': net,
                'linked_fd_uuid': fd['uuid'],
                'linked_fd_name_snapshot': fd['fd_name'],
                'description': f"FD Interest Payout: {fd['fd_name']} ({fy})",
                'notes': notes,
            })

        fd_int_id, fd_int_uuid = FDInterestRepository.create({
            'fd_id': fd_id,
            'credit_date': credit_date,
            'gross_interest': gross,
            'tds_amount': safe_tds,
            'net_interest': net,
            'interest_kind': interest_kind,
            'financial_year': fy,
            'credited_to_bank_account': credited_to_bank,
            'linked_bank_tx_uuid': bank_tx_uuid,
            'schedule_period_key': schedule_period_key,
            'notes': notes,
        })

        if safe_tds > 0:
            FixedDepositRepository.update_fields(fd_id, {
                'ZTDSDEDUCTEDTOTAL': round(float(fd.get('tds_deducted_total') or 0.0) + safe_tds, 2),
            })

        freq = (fd.get('payout_frequency') or '').strip()
        if interest_kind in ('Maturity Interest', 'Premature Closure Interest'):
            income_type = 'Maturity Interest'
        elif freq == 'Monthly':
            income_type = 'Monthly FD Interest'
        elif freq == 'Quarterly':
            income_type = 'Quarterly FD Interest'
        elif freq in ('Half-yearly', 'Half-Yearly'):
            income_type = 'Half-Yearly FD Interest'
        else:
            income_type = 'FD Interest'

        PassiveIncomeEntryRepository.create({
            'bank_account_id': fd.get('bank_account_id'),
            'income_source': 'Bank Interest Income',
            'income_type': income_type,
            'bank_name': fd.get('bank_name') or 'Bank',
            'linked_fd_uuid': fd['uuid'],
            'linked_fd_name_snapshot': fd['fd_name'],
            'linked_bank_tx_uuid': bank_tx_uuid,
            'linked_fd_interest_uuid': fd_int_uuid,
            'gross_amount': gross,
            'tds_amount': safe_tds,
            'net_amount': net,
            'credit_date': credit_date,
            'financial_year': fy,
            'idempotency_key': f"fd-int-{fd_int_uuid}",
            'notes': notes,
        })
        return fd_int_id

    @staticmethod
    def _find_root_fd_uuid(fd: dict) -> str:
        all_fds = {x['uuid']: x for x in FixedDepositRepository.get_all()}
        cur = fd
        seen = set()
        while cur and cur.get('parent_fd_uuid') and cur['parent_fd_uuid'] in all_fds and cur['uuid'] not in seen:
            seen.add(cur['uuid'])
            cur = all_fds[cur['parent_fd_uuid']]
        return cur['uuid'] if cur else fd['uuid']

    @staticmethod
    def execute_fd_maturity_instruction(
        fd_id: int,
        instruction_type: str,
        execution_date: datetime,
        is_premature: bool = False,
        penalty_rate: float = 0.0,
        tds_amount: float = 0.0,
        manual_maturity_override: float = None,
        new_fd_config: dict = None,
        notes: str = '',
    ) -> dict:
        fd = FixedDepositRepository.get_by_id(fd_id)
        if not fd:
            raise BankingValidationError("Fixed Deposit not found.")
        if fd.get('status') not in ('Active', 'Awaiting Instructions'):
            raise BankingValidationError(f"FD '{fd['fd_name']}' is already {fd['status']}.")

        idem_key = f"maturity-exec-{fd['uuid']}"
        if instruction_type != 'Manual Decision' and FDMaturityInstructionRepository.find_by_idempotency_key(idem_key):
            raise BankingValidationError("Maturity instruction has already been executed for this FD.")

        interest_txs = FDInterestRepository.get_by_fd(fd_id)
        quote = BankingCalculator.maturity_quote(
            fd, interest_txs, execution_date,
            is_premature=is_premature,
            penalty_rate_percent=penalty_rate,
            tds_amount=tds_amount,
            manual_maturity_override=manual_maturity_override,
        )
        fy = BankingCalculator.indian_financial_year(execution_date)

        if instruction_type == 'Manual Decision':
            FixedDepositRepository.update_fields(fd_id, {'ZSTATUSRAW': 'Awaiting Instructions'})
            FDMaturityInstructionRepository.create({
                'fd_id': fd_id,
                'instruction_type': instruction_type,
                'execution_status': 'Deferred',
                'execution_date': execution_date,
                'principal_amount': quote['principal_amount'],
                'interest_amount': quote['net_unpaid_interest'],
                'tds_amount': quote['tds_amount'],
                'total_maturity_amount': quote['total_net_payout'],
                'is_premature': is_premature,
                'penalty_applied': penalty_rate,
                'idempotency_key': f"defer-{fd['uuid']}-{uuid.uuid4()}",
                'notes': notes,
            })
            return {'status': 'Awaiting Instructions', 'quote': quote}

        new_fd_uuid = None
        new_fd_pk = None
        credited_to_bank = 0.0
        reinvested_amt = 0.0

        def _log_maturity_interest_once(credit_bank: bool):
            nonlocal credited_to_bank
            if quote['unrecognized_gross'] <= 0 and quote['net_unpaid_interest'] <= 0:
                return
            bank_tx_uuid = None
            if credit_bank and fd.get('bank_account_id') and quote['net_unpaid_interest'] > 0:
                _, bank_tx_uuid = BankTransactionRepository.create({
                    'account_id': fd['bank_account_id'],
                    'transaction_date': execution_date,
                    'transaction_type': 'FD Interest Payout',
                    'entry_side': 'Credit',
                    'amount': quote['net_unpaid_interest'],
                    'linked_fd_uuid': fd['uuid'],
                    'linked_fd_name_snapshot': fd['fd_name'],
                    'description': f"FD Maturity Interest: {fd['fd_name']}",
                    'idempotency_key': f"fd-mat-int-tx-{fd['uuid']}",
                })
                credited_to_bank += quote['net_unpaid_interest']

            int_kind = 'Premature Closure Interest' if is_premature else 'Maturity Interest'
            _, fd_int_uuid = FDInterestRepository.create({
                'fd_id': fd_id,
                'credit_date': execution_date,
                'gross_interest': quote['unrecognized_gross'],
                'tds_amount': quote['tds_amount'],
                'net_interest': max(0.0, quote['unrecognized_gross'] - quote['tds_amount']),
                'interest_kind': int_kind,
                'financial_year': fy,
                'credited_to_bank_account': credit_bank,
                'linked_bank_tx_uuid': bank_tx_uuid,
                'is_auto_generated': True,
                'notes': notes,
            })
            pi_idem = f"fd-mat-pi-{fd['uuid']}"
            if not PassiveIncomeEntryRepository.find_by_idempotency_key(pi_idem) and quote['unrecognized_gross'] > 0:
                PassiveIncomeEntryRepository.create({
                    'bank_account_id': fd.get('bank_account_id'),
                    'income_source': 'Bank Interest Income',
                    'income_type': 'Maturity Interest',
                    'bank_name': fd.get('bank_name') or 'Bank',
                    'linked_fd_uuid': fd['uuid'],
                    'linked_fd_name_snapshot': fd['fd_name'],
                    'linked_bank_tx_uuid': bank_tx_uuid,
                    'linked_fd_interest_uuid': fd_int_uuid,
                    'gross_amount': quote['unrecognized_gross'],
                    'tds_amount': quote['tds_amount'],
                    'net_amount': max(0.0, quote['unrecognized_gross'] - quote['tds_amount']),
                    'credit_date': execution_date,
                    'financial_year': fy,
                    'idempotency_key': pi_idem,
                    'notes': notes,
                })

        if instruction_type == 'Close FD':
            if fd.get('bank_account_id'):
                BankTransactionRepository.create({
                    'account_id': fd['bank_account_id'],
                    'transaction_date': execution_date,
                    'transaction_type': 'FD Closure',
                    'entry_side': 'Credit',
                    'amount': quote['principal_amount'],
                    'linked_fd_uuid': fd['uuid'],
                    'linked_fd_name_snapshot': fd['fd_name'],
                    'description': f"FD Principal Returned: {fd['fd_name']}",
                    'idempotency_key': f"fd-close-prin-{fd['uuid']}",
                })
                credited_to_bank += quote['principal_amount']
            _log_maturity_interest_once(credit_bank=True)
            final_status = 'Prematurely Closed' if is_premature else 'Closed'
            FixedDepositRepository.update_fields(fd_id, {
                'ZSTATUSRAW': final_status,
                'ZCLOSEDAT': datetime_to_core_data_timestamp(execution_date),
                'ZACTUALMATURITYAMOUNT': quote['total_net_payout'],
                'ZACTUALINTERESTEARNED': quote['gross_interest_earned'],
                'ZTDSDEDUCTEDTOTAL': round(float(fd.get('tds_deducted_total') or 0.0) + quote['tds_amount'], 2),
                'ZPREMATUREPENALTYRATE': penalty_rate if is_premature else None,
            })

        elif instruction_type in ('Renew Principal Only', 'Renew Principal + Interest'):
            renew_p_only = (instruction_type == 'Renew Principal Only')
            _log_maturity_interest_once(credit_bank=renew_p_only)
            new_principal = quote['principal_amount'] if renew_p_only else quote['total_net_payout']
            reinvested_amt = new_principal

            cfg = new_fd_config or {}
            new_rate = float(cfg.get('interest_rate') or fd.get('interest_rate') or 0.0)
            new_ty = int(cfg.get('tenure_years') if cfg.get('tenure_years') is not None else fd.get('tenure_years', 1))
            new_tm = int(cfg.get('tenure_months') if cfg.get('tenure_months') is not None else fd.get('tenure_months', 0))
            new_td = int(cfg.get('tenure_days') if cfg.get('tenure_days') is not None else fd.get('tenure_days', 0))
            new_name = (cfg.get('fd_name') or f"{fd['fd_name']} (Renewed)").strip()

            new_fd_pk = BankingService.create_fixed_deposit({
                'bank_account_id': fd.get('bank_account_id'),
                'fd_name': new_name,
                'fd_number': cfg.get('fd_number') or fd.get('fd_number', ''),
                'deposit_kind': 'Fixed Deposit (FD)',
                'principal_amount': new_principal,
                'booking_date': execution_date,
                'tenure_years': new_ty,
                'tenure_months': new_tm,
                'tenure_days': new_td,
                'interest_rate': new_rate,
                'interest_type': cfg.get('interest_type') or fd.get('interest_type', 'Cumulative'),
                'compounding_frequency': cfg.get('compounding_frequency') or fd.get('compounding_frequency', 'Quarterly'),
                'payout_frequency': cfg.get('payout_frequency') or fd.get('payout_frequency', 'At Maturity'),
                'calculation_convention': cfg.get('calculation_convention') or fd.get('calculation_convention', 'Indian Bank Quarterly Compounding'),
                'parent_fd_uuid': fd['uuid'],
                'deduct_from_bank_balance': False,
                'status': 'Active',
                'notes': f"Renewed from {fd['fd_name']}",
            })
            new_fd = FixedDepositRepository.get_by_id(new_fd_pk)
            new_fd_uuid = new_fd['uuid']

            if fd.get('bank_account_id'):
                BankTransactionRepository.create({
                    'account_id': fd['bank_account_id'],
                    'transaction_date': execution_date,
                    'transaction_type': 'FD Renewal',
                    'entry_side': 'Credit',
                    'amount': 0.0,
                    'linked_fd_uuid': new_fd_uuid,
                    'linked_fd_name_snapshot': new_name,
                    'description': f"FD Renewed ({instruction_type}): {fd['fd_name']} → {new_name}",
                    'idempotency_key': f"fd-renew-audit-{fd['uuid']}",
                })

            FixedDepositRepository.update_fields(fd_id, {
                'ZSTATUSRAW': 'Renewed',
                'ZCLOSEDAT': datetime_to_core_data_timestamp(execution_date),
                'ZRENEWEDTOFDID': uuid_to_bytes(new_fd_uuid),
                'ZACTUALMATURITYAMOUNT': quote['total_net_payout'],
                'ZACTUALINTERESTEARNED': quote['gross_interest_earned'],
                'ZTDSDEDUCTEDTOTAL': round(float(fd.get('tds_deducted_total') or 0.0) + quote['tds_amount'], 2),
            })

            root_uuid = BankingService._find_root_fd_uuid(fd)
            FDRenewalHistoryRepository.create({
                'source_fd_pk': fd_id,
                'source_fd_uuid': fd['uuid'],
                'renewed_fd_uuid': new_fd_uuid,
                'root_fd_uuid': root_uuid,
                'renewal_date': execution_date,
                'renewal_type': instruction_type,
                'previous_principal': quote['principal_amount'],
                'interest_earned': quote['gross_interest_earned'],
                'interest_paid_out': quote['net_unpaid_interest'] if renew_p_only else 0.0,
                'tds_deducted': quote['tds_amount'],
                'new_principal': new_principal,
                'new_interest_rate': new_rate,
                'new_tenure_summary': f"{new_ty}Y {new_tm}M {new_td}D",
                'notes': notes,
            })

        FDMaturityInstructionRepository.create({
            'fd_id': fd_id,
            'instruction_type': instruction_type,
            'execution_status': 'Executed',
            'execution_date': execution_date,
            'principal_amount': quote['principal_amount'],
            'interest_amount': quote['net_unpaid_interest'],
            'tds_amount': quote['tds_amount'],
            'total_maturity_amount': quote['total_net_payout'],
            'amount_credited_to_bank': credited_to_bank,
            'amount_reinvested': reinvested_amt,
            'target_new_fd_uuid': new_fd_uuid,
            'is_premature': is_premature,
            'penalty_applied': penalty_rate,
            'idempotency_key': idem_key,
            'notes': notes,
        })
        return {'status': 'Executed', 'quote': quote, 'new_fd_id': new_fd_pk}

    @staticmethod
    def record_credit_card_transaction(
        card_id: int,
        tx_type: str,
        amount: float,
        tx_date: datetime,
        description: str = '',
        merchant: str = '',
        mark_as_expense: bool = False,
        expense_category_id: int = None,
        notes: str = '',
        reference_number: str = '',
    ) -> int:
        card = CreditCardRepository.get_by_id(card_id)
        if not card:
            raise BankingValidationError("Credit card not found.")
        amt = round(float(amount or 0.0), 2)
        if amt <= 0:
            raise BankingValidationError("Amount must be positive.")

        cc_txs = CreditCardTransactionRepository.get_by_card(card_id)
        curr_out = BankingCalculator.credit_card_outstanding(card, cc_txs)

        if tx_type in ('Purchase', 'Fee / Interest') and card['credit_limit'] > 0:
            if round(curr_out + amt, 2) > round(card['credit_limit'], 2):
                raise BankingValidationError(
                    f"Transaction of ₹{amt:,.2f} exceeds available credit limit (Available: ₹{max(0.0, card['credit_limit'] - curr_out):,.2f})."
                )

        can_exp = tx_type in ('Purchase', 'Fee / Interest')
        cc_tx_uuid = str(uuid.uuid4())
        exp_uuid = None

        if mark_as_expense and can_exp:
            _, exp_uuid = ExpenseEntryRepository.create({
                'expense_category_id': expense_category_id,
                'title': description.strip() or merchant.strip() or tx_type,
                'amount': amt,
                'expense_date': tx_date,
                'payment_source': 'Credit Card',
                'source_label': card['display_name'],
                'linked_credit_card_uuid': card['uuid'],
                'linked_credit_card_tx_uuid': cc_tx_uuid,
                'merchant': merchant,
                'notes': notes,
            })

        tx_id, _ = CreditCardTransactionRepository.create({
            'uuid': cc_tx_uuid,
            'credit_card_id': card_id,
            'transaction_date': tx_date,
            'transaction_type': tx_type,
            'amount': amt,
            'merchant': merchant,
            'description': description.strip() or tx_type,
            'is_marked_as_expense': bool(mark_as_expense and can_exp),
            'linked_expense_uuid': exp_uuid,
            'reference_number': reference_number,
            'notes': notes,
        })
        return tx_id

    @staticmethod
    def pay_credit_card_bill(card_id: int, bank_account_id: int, amount: float, pay_date: datetime, notes: str = '', ref: str = ''):
        card = CreditCardRepository.get_by_id(card_id)
        acc = BankAccountRepository.get_by_id(bank_account_id)
        if not card or not acc:
            raise BankingValidationError("Credit card or bank account not found.")
        if acc['is_cash_in_hand'] or acc['account_type'] == 'Cash in Hand':
            raise BankingValidationError("Credit card bill payment cannot use Cash in Hand; select a Bank Account.")
        amt = round(float(amount or 0.0), 2)
        if amt <= 0:
            raise BankingValidationError("Payment amount must be positive.")

        bank_tx_uuid = str(uuid.uuid4())
        cc_tx_uuid = str(uuid.uuid4())

        BankTransactionRepository.create({
            'uuid': bank_tx_uuid,
            'account_id': bank_account_id,
            'transaction_date': pay_date,
            'transaction_type': 'Credit Card Bill Payment',
            'entry_side': 'Debit',
            'amount': amt,
            'linked_credit_card_uuid': card['uuid'],
            'linked_credit_card_tx_uuid': cc_tx_uuid,
            'description': f"Bill Payment: {card['display_name']}",
            'reference_number': ref,
            'notes': notes,
        })
        CreditCardTransactionRepository.create({
            'uuid': cc_tx_uuid,
            'credit_card_id': card_id,
            'transaction_date': pay_date,
            'transaction_type': 'Bill Payment',
            'amount': amt,
            'description': f"Bill Paid from {acc['display_title']}",
            'is_marked_as_expense': False,
            'linked_bank_account_uuid': acc['uuid'],
            'linked_bank_tx_uuid': bank_tx_uuid,
            'reference_number': ref,
            'notes': notes,
        })

    @staticmethod
    def record_expense(
        title: str,
        amount: float,
        expense_date: datetime,
        expense_category_id: int,
        payment_source: str,
        bank_account_id: int = None,
        credit_card_id: int = None,
        merchant: str = '',
        notes: str = '',
    ):
        amt = round(float(amount or 0.0), 2)
        if amt <= 0:
            raise BankingValidationError("Expense amount must be positive.")

        if payment_source == 'Cash in Hand':
            cash_acc = BankAccountRepository.get_by_id(bank_account_id) if bank_account_id else BankingService.ensure_default_cash_in_hand_account()
            return BankingService.record_bank_transaction(
                account_id=cash_acc['id'],
                tx_type='Cash Spend',
                amount=amt,
                tx_date=expense_date,
                description=title or 'Cash Spend',
                entry_side='Debit',
                notes=notes,
                link_as_expense=True,
                expense_category_id=expense_category_id,
                merchant=merchant,
            )
        elif payment_source == 'Bank Account':
            if not bank_account_id:
                raise BankingValidationError("Select a Bank Account for Bank expense.")
            return BankingService.record_bank_transaction(
                account_id=bank_account_id,
                tx_type='Withdrawal',
                amount=amt,
                tx_date=expense_date,
                description=title or 'Bank Expense',
                entry_side='Debit',
                notes=notes,
                link_as_expense=True,
                expense_category_id=expense_category_id,
                merchant=merchant,
            )
        elif payment_source == 'Credit Card':
            if not credit_card_id:
                raise BankingValidationError("Select a Credit Card for Card expense.")
            return BankingService.record_credit_card_transaction(
                card_id=credit_card_id,
                tx_type='Purchase',
                amount=amt,
                tx_date=expense_date,
                description=title or merchant or 'Card Purchase',
                merchant=merchant,
                mark_as_expense=True,
                expense_category_id=expense_category_id,
                notes=notes,
            )
        else:
            raise BankingValidationError(f"Unsupported payment source: {payment_source}")

    @staticmethod
    def record_manual_interest_income(
        bank_account_id: int,
        income_type: str,
        gross_interest: float,
        tds_amount: float = 0.0,
        credit_date: datetime = None,
        fd_id: int = None,
        notes: str = '',
    ) -> int:
        if gross_interest <= 0:
            raise ValueError("Gross interest must be greater than zero.")
        acc = BankAccountRepository.get_by_id(bank_account_id)
        if not acc:
            raise ValueError("Selected bank account not found.")
        valid_types = {
            'Savings Interest',
            'FD Interest',
            'Monthly FD Interest',
            'Quarterly FD Interest',
            'Half-Yearly FD Interest',
            'Maturity Interest',
            'Other Bank Interest',
        }
        chosen_type = income_type if income_type in valid_types else 'Savings Interest'
        dt = credit_date or datetime.now(timezone.utc)
        net = round(max(0.0, gross_interest - max(0.0, tds_amount)), 2)
        fy = BankingCalculator.indian_financial_year(dt)
        fd_uuid = None
        fd_name_snap = None
        if fd_id and chosen_type != 'Savings Interest' and chosen_type != 'Other Bank Interest':
            fd = FixedDepositRepository.get_by_id(fd_id)
            if fd:
                fd_uuid = fd['uuid']
                fd_name_snap = fd.get('fd_name') or fd.get('display_name') or fd.get('fd_number')
        return PassiveIncomeEntryRepository.create({
            'income_type': chosen_type,
            'income_source': 'FD Interest Income' if fd_uuid else 'Bank Interest Income',
            'bank_name': acc.get('bank_name') or '',
            'gross_amount': round(gross_interest, 2),
            'tds_amount': round(max(0.0, tds_amount), 2),
            'net_amount': net,
            'credit_date': dt,
            'financial_year': fy,
            'bank_account_id': bank_account_id,
            'linked_fd_uuid': fd_uuid,
            'linked_fd_name_snapshot': fd_name_snap,
            'notes': (notes or '').strip(),
        })

    @staticmethod
    def update_credit_card(card_id: int, data: dict):
        card = CreditCardRepository.get_by_id(card_id)
        if not card:
            raise ValueError("Credit card not found.")
        valid_statuses = {'Active', 'Blocked', 'Closed'}
        status = data.get('status') or card.get('status') or 'Active'
        if status not in valid_statuses:
            status = 'Active'
        payload = {
            'card_name': (data.get('card_name') or card.get('card_name') or '').strip(),
            'last_four_digits': (data.get('last_four_digits') if 'last_four_digits' in data else card.get('last_four_digits') or '').strip()[:4],
            'credit_limit': float(data.get('credit_limit', card.get('credit_limit', 0.0)) or 0.0),
            'opening_outstanding': float(data.get('opening_outstanding', card.get('opening_outstanding', 0.0)) or 0.0),
            'billing_cycle_day': int(data.get('billing_cycle_day', card.get('billing_cycle_day', 15)) or 15),
            'payment_due_day': int(data.get('payment_due_day', card.get('payment_due_day', 5)) or 5),
            'bank_account_id': data.get('bank_account_id', card.get('bank_account_id')),
            'status': status,
            'notes': (data.get('notes') if 'notes' in data else card.get('notes', '')).strip(),
        }
        CreditCardRepository.update(card_id, payload)

    @staticmethod
    def update_credit_card_transaction(
        tx_id: int,
        amount: float,
        tx_date: datetime,
        description: str,
        merchant: str = '',
        mark_as_expense: bool = False,
        expense_category_id: int = None,
        reference_number: str = '',
        notes: str = '',
    ):
        cc_tx = CreditCardTransactionRepository.get_by_id(tx_id)
        if not cc_tx:
            raise ValueError("Credit card transaction not found.")
        if amount <= 0:
            raise ValueError("Transaction amount must be greater than zero.")
        tx_type = cc_tx.get('transaction_type', 'Purchase')
        can_expense = tx_type in ('Purchase', 'Fee / Interest')
        if mark_as_expense and not can_expense:
            raise ValueError(f"{tx_type} cannot be marked as an expense.")

        card = CreditCardRepository.get_by_id(cc_tx['credit_card_id'])
        if card and can_expense:
            all_txs = CreditCardTransactionRepository.get_by_card(card['id'])
            current_out = BankingCalculator.credit_card_outstanding(card, all_txs)
            projected = (current_out - cc_tx['amount']) + amount
            if card.get('credit_limit', 0) > 0 and projected > card['credit_limit']:
                raise ValueError(f"Edited amount exceeds credit limit (₹{card['credit_limit']:,.2f}).")

        clean_desc = (description or '').strip()
        clean_merch = (merchant or '').strip()
        clean_ref = (reference_number or '').strip()
        clean_notes = (notes or '').strip()
        rounded_amt = round(amount, 2)

        CreditCardTransactionRepository.update(tx_id, {
            'amount': rounded_amt,
            'transaction_date': tx_date,
            'description': clean_desc,
            'merchant': clean_merch,
            'is_marked_as_expense': bool(mark_as_expense),
            'reference_number': clean_ref,
            'notes': clean_notes,
        })

        # Sync paired BankTransaction if Bill Payment
        linked_btx_uuid = cc_tx.get('linked_bank_tx_uuid')
        if linked_btx_uuid:
            btx = BankTransactionRepository.get_by_uuid(linked_btx_uuid)
            if btx:
                BankTransactionRepository.update(btx['id'], {
                    'amount': rounded_amt,
                    'transaction_date': tx_date,
                    'description': btx.get('description') or clean_desc,
                    'reference_number': clean_ref,
                    'notes': clean_notes,
                    'is_marked_as_expense': btx.get('is_marked_as_expense', False),
                })

        # Sync linked ExpenseEntry
        existing_exp = (
            ExpenseEntryRepository.get_by_uuid(cc_tx.get('linked_expense_uuid'))
            or ExpenseEntryRepository.find_by_credit_card_tx(cc_tx.get('uuid'))
        )
        if mark_as_expense:
            if existing_exp:
                ExpenseEntryRepository.update(existing_exp['id'], {
                    'title': clean_desc,
                    'amount': rounded_amt,
                    'expense_date': tx_date,
                    'expense_category_id': expense_category_id,
                    'payment_source': 'Credit Card',
                    'source_label': (card.get('display_name') or card.get('card_name') or 'Credit Card') if card else existing_exp.get('source_label', 'Credit Card'),
                    'merchant': clean_merch,
                    'notes': clean_notes,
                })
            else:
                _, exp_uuid = ExpenseEntryRepository.create({
                    'title': clean_desc,
                    'amount': rounded_amt,
                    'expense_date': tx_date,
                    'expense_category_id': expense_category_id,
                    'payment_source': 'Credit Card',
                    'source_label': (card.get('display_name') or card.get('card_name') or 'Credit Card') if card else 'Credit Card',
                    'linked_credit_card_uuid': card['uuid'] if card else None,
                    'linked_credit_card_tx_uuid': cc_tx['uuid'],
                    'merchant': clean_merch,
                    'notes': clean_notes,
                })
                from app.db import get_db
                from app.repositories.banking_repository import uuid_to_bytes
                db = get_db()
                db.execute("UPDATE ZCREDITCARDTRANSACTION SET ZLINKEDEXPENSEID = ? WHERE Z_PK = ?;",
                           (uuid_to_bytes(exp_uuid), tx_id))
                db.commit()
        elif existing_exp:
            ExpenseEntryRepository.delete(existing_exp['id'])
            from app.db import get_db
            db = get_db()
            db.execute("UPDATE ZCREDITCARDTRANSACTION SET ZLINKEDEXPENSEID = NULL WHERE Z_PK = ?;", (tx_id,))
            db.commit()

    @staticmethod
    def delete_credit_card_transaction(tx_id: int):
        cc_tx = CreditCardTransactionRepository.get_by_id(tx_id)
        if not cc_tx:
            return
        existing_exp = (
            ExpenseEntryRepository.get_by_uuid(cc_tx.get('linked_expense_uuid'))
            or ExpenseEntryRepository.find_by_credit_card_tx(cc_tx.get('uuid'))
        )
        if existing_exp:
            ExpenseEntryRepository.delete(existing_exp['id'])
        linked_btx_uuid = cc_tx.get('linked_bank_tx_uuid')
        if linked_btx_uuid:
            btx = BankTransactionRepository.get_by_uuid(linked_btx_uuid)
            if btx:
                BankTransactionRepository.delete(btx['id'])
        CreditCardTransactionRepository.delete(tx_id)


class BankingPortfolioIntegration:
    EXPENSE_START_YEAR = 2026
    EXPENSE_START_MONTH = 12

    @staticmethod
    def build_passive_income_context():
        accounts = BankAccountRepository.get_all(include_archived=True)
        account_map = {a['id']: a for a in accounts}
        all_txs = BankTransactionRepository.get_all()
        tx_by_uuid = {t['uuid']: t for t in all_txs if t.get('uuid')}
        return account_map, tx_by_uuid

    @staticmethod
    def is_valid_bank_passive_income(entry: dict, account_map: dict = None, tx_by_uuid: dict = None) -> bool:
        acc_id = entry.get('bank_account_id')
        acc = account_map.get(acc_id) if (account_map is not None and acc_id) else (BankAccountRepository.get_by_id(acc_id) if acc_id else None)
        if acc:
            if acc.get('is_cash_in_hand') or acc.get('account_type') == 'Cash in Hand':
                return False
            linked_tx_uuid = entry.get('linked_bank_tx_uuid')
            if linked_tx_uuid:
                linked_tx = tx_by_uuid.get(linked_tx_uuid) if tx_by_uuid is not None else BankTransactionRepository.get_by_uuid(linked_tx_uuid)
                if linked_tx and linked_tx.get('transaction_type') not in VALID_PASSIVE_BANK_TX_TYPES:
                    return False
        return True

    @staticmethod
    def filter_valid_passive_income(entries: list) -> list:
        account_map, tx_by_uuid = BankingPortfolioIntegration.build_passive_income_context()
        return [e for e in entries if BankingPortfolioIntegration.is_valid_bank_passive_income(e, account_map, tx_by_uuid)]

    @staticmethod
    def total_banking_assets_inr(as_of: datetime = None) -> dict:
        accounts = BankAccountRepository.get_all(include_archived=False)
        all_fds = FixedDepositRepository.get_all()
        all_cards = CreditCardRepository.get_all()

        bank_bal = 0.0
        for acc in accounts:
            txs = BankTransactionRepository.get_by_account(acc['id'])
            bank_bal += BankingCalculator.account_balance(acc, txs, as_of=as_of)

        fd_val = 0.0
        for fd in all_fds:
            fd_ints = FDInterestRepository.get_by_fd(fd['id'])
            fd_val += BankingCalculator.current_fd_value(fd, fd_ints, as_of=as_of)

        cc_out = 0.0
        for c in all_cards:
            if c.get('status') == 'Closed':
                continue
            c_txs = CreditCardTransactionRepository.get_by_card(c['id'])
            cc_out += BankingCalculator.credit_card_outstanding(c, c_txs, as_of=as_of)

        net = round(bank_bal + fd_val - cc_out, 2)
        return {
            'total_bank_balance': round(bank_bal, 2),
            'total_fd_value': round(fd_val, 2),
            'total_cc_outstanding': round(cc_out, 2),
            'net_banking_inr': net,
        }

    @staticmethod
    def account_rollup_map() -> dict:
        """Returns per-account balance, active FDs value/principal, and active CC dues."""
        accounts = BankAccountRepository.get_all()
        all_fds = FixedDepositRepository.get_all()
        all_cards = CreditCardRepository.get_all()
        all_pi = BankingPortfolioIntegration.filter_valid_passive_income(PassiveIncomeEntryRepository.get_all())

        result = {}
        for acc in accounts:
            aid = acc['id']
            txs = BankTransactionRepository.get_by_account(aid)
            bal = BankingCalculator.account_balance(acc, txs)
            acc_fds = [f for f in all_fds if f['bank_account_id'] == aid]
            active_fds = [f for f in acc_fds if f['status'] in ('Active', 'Awaiting Instructions')]
            fd_val = 0.0
            fd_prin = 0.0
            for f in active_fds:
                fd_ints = FDInterestRepository.get_by_fd(f['id'])
                fd_val += BankingCalculator.current_fd_value(f, fd_ints)
                fd_prin += float(f.get('principal_amount') or 0.0)

            acc_cards = [c for c in all_cards if c['bank_account_id'] == aid and c['status'] != 'Closed']
            cc_out = 0.0
            for c in acc_cards:
                cc_txs = CreditCardTransactionRepository.get_by_card(c['id'])
                cc_out += BankingCalculator.credit_card_outstanding(c, cc_txs)

            acc_pi = sum(float(e['gross_amount'] or 0.0) for e in all_pi if e['bank_account_id'] == aid)
            result[aid] = {
                'balance': round(bal, 2),
                'active_fd_count': len(active_fds),
                'fd_principal': round(fd_prin, 2),
                'fd_value': round(fd_val, 2),
                'cc_count': len(acc_cards),
                'cc_outstanding': round(cc_out, 2),
                'total_value': round(bal + fd_val - cc_out, 2),
                'total_interest_gross': round(acc_pi, 2),
            }
        return result

    @staticmethod
    def monthly_savings_metric(year: int, month: int, bank_txs: list, expenses: list) -> dict:
        sal_sum = 0.0
        sal_cnt = 0
        for tx in bank_txs:
            if not BankingService.is_salary_credit(tx):
                continue
            dt = tx.get('transaction_date')
            if dt and dt.year == year and dt.month == month:
                sal_sum += float(tx.get('amount') or 0.0)
                sal_cnt += 1

        exp_sum = 0.0
        exp_cnt = 0
        for exp in expenses:
            dt = exp.get('expense_date')
            if dt and dt.year == year and dt.month == month:
                exp_sum += float(exp.get('amount') or 0.0)
                exp_cnt += 1

        has_valid = sal_sum > 0 and exp_cnt > 0
        net_savings = (sal_sum - exp_sum) if has_valid else None
        pct = (((sal_sum - exp_sum) / sal_sum) * 100.0) if (has_valid and sal_sum > 0) else None
        return {
            'year': year,
            'month': month,
            'salary_income': round(sal_sum, 2),
            'expenses_total': round(exp_sum, 2),
            'salary_count': sal_cnt,
            'expense_count': exp_cnt,
            'has_valid_comparison': has_valid,
            'net_savings': round(net_savings, 2) if net_savings is not None else None,
            'savings_percentage': round(pct, 2) if pct is not None else None,
        }

    @staticmethod
    def yearly_savings_metric(year: int, bank_txs: list, expenses: list) -> dict:
        sal_by_m = {}
        exp_by_m = {}
        for tx in bank_txs:
            if not BankingService.is_salary_credit(tx):
                continue
            dt = tx.get('transaction_date')
            if dt and dt.year == year:
                s, c = sal_by_m.get(dt.month, (0.0, 0))
                sal_by_m[dt.month] = (s + float(tx.get('amount') or 0.0), c + 1)
        for exp in expenses:
            dt = exp.get('expense_date')
            if dt and dt.year == year:
                s, c = exp_by_m.get(dt.month, (0.0, 0))
                exp_by_m[dt.month] = (s + float(exp.get('amount') or 0.0), c + 1)

        months = []
        tot_sal = tot_exp = cov_sal = cov_exp = 0.0
        cov_cnt = 0
        for m in range(1, 13):
            s_amt, s_cnt = sal_by_m.get(m, (0.0, 0))
            e_amt, e_cnt = exp_by_m.get(m, (0.0, 0))
            has_valid = s_amt > 0 and e_cnt > 0
            net_s = (s_amt - e_amt) if has_valid else None
            pct = (((s_amt - e_amt) / s_amt) * 100.0) if (has_valid and s_amt > 0) else None
            months.append({
                'year': year, 'month': m,
                'salary_income': round(s_amt, 2), 'expenses_total': round(e_amt, 2),
                'salary_count': s_cnt, 'expense_count': e_cnt,
                'has_valid_comparison': has_valid,
                'net_savings': round(net_s, 2) if net_s is not None else None,
                'savings_percentage': round(pct, 2) if pct is not None else None,
            })
            tot_sal += s_amt
            tot_exp += e_amt
            if has_valid:
                cov_cnt += 1
                cov_sal += s_amt
                cov_exp += e_amt

        has_valid_yr = cov_cnt > 0 and cov_sal > 0
        return {
            'year': year,
            'total_salary_in_year': round(tot_sal, 2),
            'total_expenses_in_year': round(tot_exp, 2),
            'covered_month_count': cov_cnt,
            'covered_salary': round(cov_sal, 2),
            'covered_expenses': round(cov_exp, 2),
            'has_valid_comparison': has_valid_yr,
            'net_savings': round(cov_sal - cov_exp, 2) if has_valid_yr else None,
            'savings_percentage': round(((cov_sal - cov_exp) / cov_sal) * 100.0, 2) if has_valid_yr else None,
            'monthly_metrics': months,
        }

    @staticmethod
    def lifetime_savings_summary(years_range: list, bank_txs: list, expenses: list) -> dict:
        all_years = set(years_range)
        for tx in bank_txs:
            if BankingService.is_salary_credit(tx) and tx.get('transaction_date'):
                all_years.add(tx['transaction_date'].year)
        for exp in expenses:
            if exp.get('expense_date'):
                all_years.add(exp['expense_date'].year)

        yearly = []
        tot_cov_months = 0
        tot_cov_sal = tot_cov_exp = 0.0
        for yr in sorted(all_years):
            ym = BankingPortfolioIntegration.yearly_savings_metric(yr, bank_txs, expenses)
            yearly.append(ym)
            tot_cov_months += ym['covered_month_count']
            tot_cov_sal += ym['covered_salary']
            tot_cov_exp += ym['covered_expenses']

        pct = (((tot_cov_sal - tot_cov_exp) / tot_cov_sal) * 100.0) if (tot_cov_months > 0 and tot_cov_sal > 0) else None
        return {
            'yearly': yearly,
            'covered_months': tot_cov_months,
            'covered_salary': round(tot_cov_sal, 2),
            'covered_expenses': round(tot_cov_exp, 2),
            'overall_percentage': round(pct, 2) if pct is not None else None,
        }

    @staticmethod
    def custom_range_savings_metric(start_str: str, end_str: str, bank_txs: list, expenses: list) -> dict:
        sal_buckets = {}
        exp_buckets = {}
        raw_sal = raw_exp = 0.0
        exp_cnt = 0
        for tx in bank_txs:
            if not BankingService.is_salary_credit(tx) or not tx.get('transaction_date'):
                continue
            ds = tx['transaction_date'].strftime('%Y-%m-%d')
            if start_str and ds < start_str:
                continue
            if end_str and ds > end_str:
                continue
            amt = float(tx.get('amount') or 0.0)
            raw_sal += amt
            k = (tx['transaction_date'].year, tx['transaction_date'].month)
            sal_buckets[k] = sal_buckets.get(k, 0.0) + amt

        for exp in expenses:
            dt = exp.get('expense_date')
            if not dt:
                continue
            ds = dt.strftime('%Y-%m-%d')
            if start_str and ds < start_str:
                continue
            if end_str and ds > end_str:
                continue
            amt = float(exp.get('amount') or 0.0)
            raw_exp += amt
            exp_cnt += 1
            k = (dt.year, dt.month)
            s, c = exp_buckets.get(k, (0.0, 0))
            exp_buckets[k] = (s + amt, c + 1)

        cov_m = 0
        cov_sal = cov_exp = 0.0
        for k, sal in sal_buckets.items():
            if sal > 0 and k in exp_buckets and exp_buckets[k][1] > 0:
                cov_m += 1
                cov_sal += sal
                cov_exp += exp_buckets[k][0]
        pct = (((cov_sal - cov_exp) / cov_sal) * 100.0) if (cov_m > 0 and cov_sal > 0) else None
        return {
            'covered_months': cov_m,
            'covered_salary': round(cov_sal, 2),
            'covered_expenses': round(cov_exp, 2),
            'raw_salary': round(raw_sal, 2),
            'raw_expenses': round(raw_exp, 2),
            'expense_count': exp_cnt,
            'savings_percentage': round(pct, 2) if pct is not None else None,
        }


def run_banking_diagnostics() -> list:
    """Self-contained unit diagnostics matching BankingModuleTests.swift concepts."""
    checks = []

    def _run(name, fn):
        try:
            fn()
            checks.append({'name': name, 'passed': True, 'detail': 'Passed'})
        except Exception as e:
            checks.append({'name': name, 'passed': False, 'detail': str(e)})

    def t_indian_fy():
        d1 = datetime(2026, 3, 31, tzinfo=timezone.utc)
        d2 = datetime(2026, 4, 1, tzinfo=timezone.utc)
        assert BankingCalculator.indian_financial_year(d1) == 'FY 2025-26'
        assert BankingCalculator.indian_financial_year(d2) == 'FY 2026-27'

    def t_leap_year():
        assert BankingCalculator.days_in_year(2024) == 366
        assert BankingCalculator.days_in_year(2026) == 365
        yf = BankingCalculator.year_fraction_actual_actual(
            datetime(2024, 1, 1, tzinfo=timezone.utc),
            datetime(2025, 1, 1, tzinfo=timezone.utc),
        )
        assert abs(yf - 1.0) < 1e-9

    def t_fd_compounding():
        b = datetime(2026, 1, 1, tzinfo=timezone.utc)
        m = BankingCalculator.calculate_maturity_date(b, years=1)
        amt = BankingCalculator.calculate_cumulative_maturity(100000.0, 8.0, b, m, 'Quarterly', 'Indian Bank Quarterly Compounding')
        expected = round(100000.0 * ((1.0 + 0.08 / 4) ** 4), 2)
        assert abs(amt - expected) < 0.05

    def t_balance_as_of():
        acc = {'opening_balance': 5000.0, 'opening_balance_date': datetime(2026, 1, 1, tzinfo=timezone.utc)}
        txs = [
            {'transaction_type': 'Deposit', 'signed_amount': 2000.0, 'transaction_date': datetime(2026, 2, 1, tzinfo=timezone.utc)},
            {'transaction_type': 'Withdrawal', 'signed_amount': -1000.0, 'transaction_date': datetime(2026, 3, 1, tzinfo=timezone.utc)},
        ]
        assert BankingCalculator.account_balance(acc, txs, as_of=datetime(2026, 2, 15, tzinfo=timezone.utc)) == 7000.0
        assert BankingCalculator.account_balance(acc, txs) == 6000.0

    def t_cc_utilization():
        card = {'opening_outstanding': 10000.0, 'credit_limit': 100000.0}
        txs = [{'signed_amount': 15000.0, 'transaction_date': datetime(2026, 5, 1, tzinfo=timezone.utc)}]
        m = BankingCalculator.credit_card_metrics(card, txs)
        assert m['outstanding'] == 25000.0 and m['available_credit'] == 75000.0 and m['utilization_pct'] == 25.0

    _run('Indian Financial Year Boundaries (Mar 31 / Apr 1)', t_indian_fy)
    _run('Leap Year Actual/Actual Day Count (2024 = 366d)', t_leap_year)
    _run('Indian Bank Quarterly FD Compounding', t_fd_compounding)
    _run('Historical As-Of Bank Balance Reconstruction', t_balance_as_of)
    _run('Credit Card Utilization & Available Credit Math', t_cc_utilization)

    return checks
