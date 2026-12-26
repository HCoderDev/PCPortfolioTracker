import calendar
import io
import re
from datetime import datetime, timezone, timedelta
from app.repositories.banking_repository import BankTransactionRepository
from app.services.banking_service import (
    BankingCalculator,
    BANK_ALL_CREDIT_TYPES,
    BANK_ALL_DEBIT_TYPES,
    BANK_DEFAULT_DEBIT_TYPES,
)


def _ensure_utc_start_of_day(dt: datetime) -> datetime:
    if dt is None:
        dt = datetime.now(timezone.utc)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc).replace(hour=0, minute=0, second=0, microsecond=0)


def compute_export_period(mode: str, year: int = None, month: int = None, yearly_basis: str = 'fy', start_str: str = '', end_str: str = '') -> dict:
    now = datetime.now(timezone.utc)
    y = int(year or now.year)
    m = int(month or now.month)

    if mode == 'monthly':
        last_day = calendar.monthrange(y, m)[1]
        start_dt = datetime(y, m, 1, tzinfo=timezone.utc)
        end_dt = datetime(y, m, last_day, tzinfo=timezone.utc)
        return {
            'mode': 'monthly',
            'mode_label': 'Monthly',
            'start_date': start_dt,
            'end_date': end_dt,
            'period_label': start_dt.strftime('%B %Y'),
            'period_slug': start_dt.strftime('%b_%Y'),
        }

    if mode == 'yearly':
        if yearly_basis == 'cy':
            start_dt = datetime(y, 1, 1, tzinfo=timezone.utc)
            end_dt = datetime(y, 12, 31, tzinfo=timezone.utc)
            return {
                'mode': 'yearly',
                'mode_label': 'Calendar Year',
                'start_date': start_dt,
                'end_date': end_dt,
                'period_label': f'Calendar Year {y}',
                'period_slug': f'CY_{y}',
            }
        start_dt = datetime(y, 4, 1, tzinfo=timezone.utc)
        end_dt = datetime(y + 1, 3, 31, tzinfo=timezone.utc)
        end_short = (y + 1) % 100
        return {
            'mode': 'yearly',
            'mode_label': 'Financial Year',
            'start_date': start_dt,
            'end_date': end_dt,
            'period_label': f'FY {y}-{end_short:02d} (Apr {y} – Mar {y + 1})',
            'period_slug': f'FY_{y}-{end_short:02d}',
        }

    from app.utils.date_utils import parse_iso_date
    d1 = _ensure_utc_start_of_day(parse_iso_date(start_str) if start_str else now - timedelta(days=30))
    d2 = _ensure_utc_start_of_day(parse_iso_date(end_str) if end_str else now)
    start_dt, end_dt = (d1, d2) if d1 <= d2 else (d2, d1)
    return {
        'mode': 'custom',
        'mode_label': 'Custom Period',
        'start_date': start_dt,
        'end_date': end_dt,
        'period_label': f"{start_dt.strftime('%Y-%m-%d')} to {end_dt.strftime('%Y-%m-%d')}",
        'period_slug': f"{start_dt.strftime('%Y-%m-%d')}_to_{end_dt.strftime('%Y-%m-%d')}",
    }


def build_export_snapshot(account: dict, all_txs: list, period_info: dict) -> dict:
    period_start = _ensure_utc_start_of_day(period_info['start_date'])
    period_end = _ensure_utc_start_of_day(period_info['end_date'])
    day_after_end = period_end + timedelta(days=1)

    sorted_all = sorted(
        all_txs,
        key=lambda t: (
            t.get('transaction_date') or datetime.min.replace(tzinfo=timezone.utc),
            t.get('created_at') or datetime.min.replace(tzinfo=timezone.utc),
            t.get('id', 0),
        ),
    )

    has_opening_tx = any(t.get('transaction_type') == 'Opening Balance' for t in sorted_all)
    opening_balance = 0.0
    implicit_opening_in_period = 0.0
    open_bal_val = float(account.get('opening_balance') or 0.0)
    open_dt = account.get('opening_balance_date')
    if open_dt:
        open_dt = _ensure_utc_start_of_day(open_dt)

    if not has_opening_tx and open_dt is not None:
        if open_dt < period_start:
            opening_balance += open_bal_val
        elif open_dt < day_after_end:
            implicit_opening_in_period = open_bal_val

    for t in sorted_all:
        tdt = t.get('transaction_date')
        if tdt is None:
            continue
        if tdt.tzinfo is None:
            tdt = tdt.replace(tzinfo=timezone.utc)
        if tdt < period_start:
            opening_balance += float(t.get('signed_amount') or 0.0)
    opening_balance = round(opening_balance, 2)

    period_txs = []
    for t in sorted_all:
        tdt = t.get('transaction_date')
        if tdt is None:
            continue
        if tdt.tzinfo is None:
            tdt = tdt.replace(tzinfo=timezone.utc)
        if period_start <= tdt < day_after_end:
            period_txs.append(t)

    running = round(opening_balance + implicit_opening_in_period, 2)
    rows = []
    total_credits = 0.0
    total_debits = 0.0
    credit_count = 0
    debit_count = 0
    type_map = {}

    for t in period_txs:
        signed = float(t.get('signed_amount') or 0.0)
        amt = float(t.get('amount') or 0.0)
        side = t.get('entry_side') or 'Credit'
        ttype = t.get('transaction_type') or 'Deposit'
        running = round(running + signed, 2)

        if side == 'Credit':
            total_credits = round(total_credits + amt, 2)
            credit_count += 1
        else:
            total_debits = round(total_debits + amt, 2)
            debit_count += 1

        bk_key = (ttype, side)
        if bk_key not in type_map:
            type_map[bk_key] = {'transaction_type': ttype, 'entry_side': side, 'count': 0, 'total': 0.0}
        type_map[bk_key]['count'] += 1
        type_map[bk_key]['total'] = round(type_map[bk_key]['total'] + amt, 2)

        tdt = t.get('transaction_date')
        rows.append({
            'id': t.get('id'),
            'uuid': t.get('uuid') or str(t.get('id')),
            'date_iso': tdt.strftime('%Y-%m-%d') if tdt else '',
            'date_display': tdt.strftime('%d-%m-%Y') if tdt else '',
            'transaction_type': ttype,
            'entry_side': side,
            'amount': round(amt, 2),
            'credit': round(amt, 2) if side == 'Credit' else None,
            'debit': round(amt, 2) if side == 'Debit' else None,
            'running_balance': running,
            'description': t.get('description') or ttype,
            'reference_number': t.get('reference_number') or '',
            'notes': t.get('notes') or '',
        })

    type_breakdown = sorted(
        type_map.values(),
        key=lambda x: (0 if x['entry_side'] == 'Credit' else 1, -x['total']),
    )

    current_acc_balance = BankingCalculator.account_balance(account, sorted_all)
    return {
        'mode': period_info['mode'],
        'mode_label': period_info['mode_label'],
        'period_label': period_info['period_label'],
        'period_slug': period_info['period_slug'],
        'start_date_iso': period_start.strftime('%Y-%m-%d'),
        'end_date_iso': period_end.strftime('%Y-%m-%d'),
        'opening_balance': opening_balance,
        'implicit_opening_in_period': round(implicit_opening_in_period, 2),
        'total_credits': total_credits,
        'total_debits': total_debits,
        'net_change': round(total_credits - total_debits, 2),
        'closing_balance': round(running, 2),
        'transaction_count': len(rows),
        'credit_count': credit_count,
        'debit_count': debit_count,
        'current_total_balance': current_acc_balance,
        'rows': rows,
        'type_breakdown': type_breakdown,
    }


def default_export_filename(account: dict, snapshot: dict) -> str:
    raw_name = f"{account.get('bank_name', '')}_{account.get('nickname', '')}_{snapshot['period_slug']}"
    safe = re.sub(r'[^A-Za-z0-9_\-]+', '_', raw_name).strip('_')
    return f"{safe or 'Bank_Statement'}.xlsx"


def generate_xlsx_bytes(account: dict, snapshot: dict) -> bytes:
    import openpyxl
    from openpyxl.styles import Font, PatternFill

    wb = openpyxl.Workbook()
    header_font = Font(name='Calibri', size=11, bold=True, color='1F2937')
    header_fill = PatternFill(start_color='E8EEF7', end_color='E8EEF7', fill_type='solid')
    curr_fmt = '#,##0.00'

    # Sheet 1: Transactions
    ws1 = wb.active
    ws1.title = 'Transactions'
    headers1 = ['Date', 'Type', 'Direction', 'Amount', 'Credit', 'Debit', 'Running Balance', 'Description', 'Reference', 'Notes', 'Transaction ID']
    ws1.append(headers1)
    for c_idx in range(1, len(headers1) + 1):
        cell = ws1.cell(row=1, column=c_idx)
        cell.font = header_font
        cell.fill = header_fill

    for row in snapshot['rows']:
        ws1.append([
            row['date_iso'],
            row['transaction_type'],
            row['entry_side'],
            row['amount'],
            row['credit'],
            row['debit'],
            row['running_balance'],
            row['description'],
            row['reference_number'],
            row['notes'],
            row['uuid'],
        ])
        r_idx = ws1.max_row
        for col_i in (4, 5, 6, 7):
            c = ws1.cell(row=r_idx, column=col_i)
            if c.value is not None:
                c.number_format = curr_fmt

    widths1 = {'A': 13, 'B': 24, 'C': 11, 'D': 15, 'E': 15, 'F': 15, 'G': 17, 'H': 40, 'I': 22, 'J': 28, 'K': 38}
    for col_letter, w in widths1.items():
        ws1.column_dimensions[col_letter].width = w

    # Sheet 2: Summary & Totals
    ws2 = wb.create_sheet(title='Summary & Totals')
    ws2.append(['Field', 'Value'])
    for c_idx in (1, 2):
        cell = ws2.cell(row=1, column=c_idx)
        cell.font = header_font
        cell.fill = header_fill

    summary_rows = [
        ('Bank Name', account.get('bank_name') or '', False),
        ('Account Nickname', account.get('nickname') or '', False),
        ('Account Number (Masked)', account.get('masked_account_number') or 'Not Set', False),
        ('Account Type', account.get('account_type') or 'Savings', False),
        ('Export Period Mode', snapshot['mode_label'], False),
        ('Period Label', snapshot['period_label'], False),
        ('Period Start Date', snapshot['start_date_iso'], False),
        ('Period End Date', snapshot['end_date_iso'], False),
        ('Period Opening Balance (INR)', snapshot['opening_balance'], True),
    ]
    if abs(snapshot.get('implicit_opening_in_period') or 0.0) > 1e-6:
        summary_rows.append(('Account Opening Balance Entered Within Period (INR)', snapshot['implicit_opening_in_period'], True))
    summary_rows.extend([
        ('Total Credits (INR)', snapshot['total_credits'], True),
        ('Total Debits (INR)', snapshot['total_debits'], True),
        ('Net Period Change (INR)', snapshot['net_change'], True),
        ('Period Closing Balance (INR)', snapshot['closing_balance'], True),
        ('Transaction Count', snapshot['transaction_count'], False),
        ('Credit Entry Count', snapshot['credit_count'], False),
        ('Debit Entry Count', snapshot['debit_count'], False),
        ('Current Total Account Balance (INR)', snapshot['current_total_balance'], True),
        ('Generated At', datetime.now().strftime('%Y-%m-%d %H:%M'), False),
    ])

    for k, v, is_curr in summary_rows:
        ws2.append([k, v])
        if is_curr:
            ws2.cell(row=ws2.max_row, column=2).number_format = curr_fmt

    if snapshot.get('type_breakdown'):
        ws2.append([])
        ws2.append(['Transaction Type', 'Direction', 'Entry Count', 'Total Amount (INR)'])
        sub_hdr_row = ws2.max_row
        for c_idx in range(1, 5):
            cell = ws2.cell(row=sub_hdr_row, column=c_idx)
            cell.font = header_font
            cell.fill = header_fill
        for item in snapshot['type_breakdown']:
            ws2.append([item['transaction_type'], item['entry_side'], item['count'], item['total']])
            ws2.cell(row=ws2.max_row, column=4).number_format = curr_fmt

    widths2 = {'A': 34, 'B': 34, 'C': 15, 'D': 20}
    for col_letter, w in widths2.items():
        ws2.column_dimensions[col_letter].width = w

    out = io.BytesIO()
    wb.save(out)
    out.seek(0)
    return out.getvalue()


def generate_llm_reconciliation_prompt(account: dict, snapshot: dict) -> str:
    allowed_credits = ', '.join(
        t for t in BANK_ALL_CREDIT_TYPES if t not in ('Opening Balance', 'FD Renewal')
    ) + ', Adjustment'
    allowed_debits = ', '.join(BANK_ALL_DEBIT_TYPES) + ', Adjustment'
    masked = account.get('masked_account_number') or 'Not Set'

    return f"""Compare my exported app statement (.xlsx, Sheets: "Transactions" and "Summary & Totals") against my official bank statement for reconciliation.

ACCOUNT & EXPORT SUMMARY (FROM APP):
- Bank: {account.get('bank_name', '')}
- Account Nickname: {account.get('nickname', '')} ({masked})
- Period: {snapshot['period_label']} ({snapshot['start_date_iso']} to {snapshot['end_date_iso']})
- App Period Opening Balance: INR {snapshot['opening_balance']:,.2f}
- App Total Credits: INR {snapshot['total_credits']:,.2f} ({snapshot['credit_count']} entries)
- App Total Debits: INR {snapshot['total_debits']:,.2f} ({snapshot['debit_count']} entries)
- App Period Closing Balance: INR {snapshot['closing_balance']:,.2f}

PROVIDE THESE 5 SECTIONS IN YOUR RESPONSE:
1. **Balance Check**: Compare Opening Balance, Total Credits, Total Debits, Closing Balance, and state the net discrepancy (if any).
2. **Missing in App**: Table of transactions present in the official bank statement but missing in the app export (Date, Credit/Debit, Amount, Bank Narration, Reference/UTR).
3. **Extra / Missing in Bank**: Table of entries in the app export that do not appear in the official statement (Date, Type, Credit/Debit, Amount, Description, Transaction ID).
4. **Amount, Date, or Side Mismatches**: Entries that appear in both but differ in amount, Credit/Debit direction, or posting date shifted by > 1 day.
5. **Ready-to-Import CSV for Missing Entries**: Output a valid RFC-4180 CSV code block for entries missing in the app using this EXACT header:
Date,Type,Direction,Amount,TDS,Description,Reference,Notes
- Allowed Credit Types: {allowed_credits}
- Allowed Debit Types: {allowed_debits}
- Direction: Credit or Debit; Amount: positive decimal without commas; TDS: 0 unless Interest Credit/FD Interest Payout (where Amount = Gross)."""
