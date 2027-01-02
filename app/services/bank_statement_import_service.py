import csv
import io
import re
from datetime import datetime, timezone, timedelta
from app.repositories.banking_repository import BankAccountRepository, BankTransactionRepository
from app.services.banking_service import (
    BankingService,
    BANK_ALL_CREDIT_TYPES,
    BANK_ALL_DEBIT_TYPES,
    BANK_DEFAULT_DEBIT_TYPES,
    manual_bank_credit_types,
    manual_bank_debit_types,
)


BANK_IMPORT_FIELDS = [
    ('ignore', 'Ignore Column'),
    ('date', 'Transaction Date'),
    ('transaction_type', 'Transaction Type'),
    ('direction', 'Direction (Credit / Debit)'),
    ('amount', 'Amount'),
    ('credit_amount', 'Credit / Deposit Amount'),
    ('debit_amount', 'Debit / Withdrawal Amount'),
    ('tds', 'TDS Amount'),
    ('description', 'Description / Narration'),
    ('reference', 'Reference / UTR #'),
    ('notes', 'Notes'),
]

ALL_BANK_TX_TYPES = BANK_ALL_CREDIT_TYPES + BANK_ALL_DEBIT_TYPES + ['FD Renewal', 'Adjustment']

_DATE_FORMATS = [
    '%Y-%m-%d %H:%M:%S',
    '%Y-%m-%dT%H:%M:%S',
    '%Y-%m-%d',
    '%d/%m/%Y %H:%M:%S',
    '%d/%m/%Y',
    '%d-%m-%Y %H:%M:%S',
    '%d-%m-%Y',
    '%m/%d/%Y %H:%M:%S',
    '%m/%d/%Y',
    '%m-%d-%Y',
    '%Y/%m/%d',
    '%d-%b-%Y',
    '%d %b %Y',
    '%d-%B-%Y',
    '%d %B %Y',
    '%d-%b-%y',
    '%d/%m/%y',
    '%d-%m-%y',
    '%m/%d/%y',
    '%Y%m%d',
    '%b %d, %Y',
    '%B %d, %Y',
]


def _is_cash_account(account: dict) -> bool:
    return bool(account and (account.get('is_cash_in_hand') or account.get('account_type') == 'Cash in Hand'))


def parse_decimal(raw: str):
    if raw is None:
        return None
    s = str(raw).strip()
    if not s:
        return None
    s = re.sub(r'(?i)INR', '', s).replace('₹', '').replace('$', '').replace(',', '').replace('"', '').strip()
    if not s:
        return None
    try:
        return float(s)
    except ValueError:
        return None


def parse_import_date(raw: str):
    if raw is None:
        return None
    s = str(raw).strip().strip('"').strip("'")
    if not s:
        return None
    try:
        serial = float(s)
        if 30000 < serial < 80000:
            epoch = datetime(1899, 12, 30, tzinfo=timezone.utc)
            return epoch + timedelta(days=serial)
    except ValueError:
        pass
    try:
        iso_clean = s[:-1] + '+00:00' if s.endswith('Z') else s
        dt = datetime.fromisoformat(iso_clean)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        return dt.astimezone(timezone.utc)
    except ValueError:
        pass
    for fmt in _DATE_FORMATS:
        try:
            dt = datetime.strptime(s, fmt)
            return dt.replace(tzinfo=timezone.utc)
        except ValueError:
            continue
    return None


def _parse_csv_grid(text: str) -> list:
    lines = text.splitlines()
    sample = '\n'.join(lines[:5])
    candidates = ['\t', ';', ',']
    delim = max(candidates, key=lambda d: sample.count(d))
    if sample.count(delim) == 0:
        delim = ','
    reader = csv.reader(io.StringIO(text), delimiter=delim)
    grid = []
    for row in reader:
        cleaned = [str(c).strip() for c in row]
        if any(cleaned):
            grid.append(cleaned)
    return grid


def parse_uploaded_statement_file(filename: str, raw_bytes: bytes, sheet_name: str = None) -> dict:
    lower = (filename or '').lower()
    if lower.endswith('.xlsx') or lower.endswith('.xls'):
        import openpyxl
        wb = openpyxl.load_workbook(io.BytesIO(raw_bytes), data_only=True, read_only=True)
        sheet_names = list(wb.sheetnames)
        chosen = sheet_name if (sheet_name and sheet_name in sheet_names) else (sheet_names[0] if sheet_names else None)
        grid = []
        if chosen:
            ws = wb[chosen]
            for row in ws.iter_rows(values_only=True):
                cells = []
                for v in row:
                    if v is None:
                        cells.append('')
                    elif isinstance(v, datetime):
                        cells.append(v.strftime('%Y-%m-%d'))
                    else:
                        cells.append(str(v).strip())
                if any(cells):
                    grid.append(cells)
        wb.close()
        return {'sheet_names': sheet_names, 'selected_sheet': chosen or '', 'grid': grid}

    text = None
    for enc in ('utf-8-sig', 'utf-8', 'ascii', 'cp1252'):
        try:
            text = raw_bytes.decode(enc)
            break
        except UnicodeDecodeError:
            continue
    if text is None:
        text = raw_bytes.decode('utf-8', errors='replace')
    grid = _parse_csv_grid(text)
    return {'sheet_names': [], 'selected_sheet': '', 'grid': grid}


def detect_initial_header_offset(grid: list) -> int:
    for idx, row in enumerate(grid[:30]):
        low = [str(c).strip().lower() for c in row]
        if any(c == 'date' or 'txn date' in c or 'value date' in c or 'transaction date' in c for c in low):
            return idx
        has_desc = any('description' in c for c in low)
        has_amt = any(('amount' in c or 'debit' in c or 'credit' in c) for c in low)
        if has_desc and has_amt:
            return idx
    for idx, row in enumerate(grid):
        if any(str(c).strip() for c in row):
            return idx
    return 0


def auto_detect_columns(headers: list) -> dict:
    mapping = {}
    used_fields = set()
    for i, header in enumerate(headers):
        h = str(header or '').strip().lower()
        field = 'ignore'
        if 'date' in h and 'date' not in used_fields:
            field = 'date'
        elif h == 'type' or 'tx type' in h or 'transaction type' in h or 'category' in h:
            field = 'transaction_type'
        elif 'direction' in h or h in ('side', 'dr/cr', 'cr/dr', 'drcr'):
            field = 'direction'
        elif 'tds' in h:
            field = 'tds'
        elif ('credit' in h or 'deposit' in h) and ('debit' not in h and 'withdrawal' not in h):
            field = 'credit_amount'
        elif ('debit' in h or 'withdrawal' in h) and ('credit' not in h and 'deposit' not in h):
            field = 'debit_amount'
        elif ('amount' in h or h in ('value', 'amt')) and 'amount' not in used_fields:
            field = 'amount'
        elif any(k in h for k in ('description', 'narration', 'particular', 'remark', 'detail')):
            field = 'description'
        elif any(k in h for k in ('ref', 'utr', 'chq', 'cheque')):
            field = 'reference'
        elif any(k in h for k in ('note', 'memo')):
            field = 'notes'

        mapping[str(i)] = field
        if field in ('date', 'amount'):
            used_fields.add(field)
    return mapping


def infer_transaction_type(raw_type: str, description: str = '', side: str = None) -> str:
    trimmed = (raw_type or '').strip()
    if trimmed:
        for known in ALL_BANK_TX_TYPES:
            if trimmed.lower() == known.lower():
                return known

    combined = f"{trimmed} {description or ''}".lower()
    is_debit = (side == 'Debit')
    is_credit = (side == 'Credit')

    if 'opening balance' in combined:
        return 'Opening Balance'
    if 'fd interest' in combined or 'td int' in combined:
        return 'FD Interest Payout'
    if 'fd closure' in combined or 'fd maturity' in combined:
        return 'FD Closure'
    if 'fd creation' in combined or 'open fd' in combined:
        return 'FD Creation'
    if 'salary' in combined or 'payroll' in combined or 'stipend' in combined:
        return 'Salary / Income Credit'
    if 'dividend' in combined or 'ach cr' in combined or 'ach-cr' in combined:
        return 'Withdrawal' if is_debit else 'Dividend / Payout Credit'
    if 'refund' in combined or 'cashback' in combined or 'reversal' in combined or ' rev ' in combined:
        return 'Withdrawal' if is_debit else 'Refund / Cashback'
    if 'reimburse' in combined or 'reimb' in combined:
        return 'Reimbursement'
    if 'rent' in combined and not is_debit:
        return 'Rental / Side Income'
    if 'loan' in combined and is_credit:
        return 'Loan / Borrowed Credit'
    if 'emi' in combined or 'loan repay' in combined:
        return 'EMI / Loan Repayment'
    if 'tds' in combined:
        return 'TDS Deduction'
    if 'sbint' in combined or 'interest credit' in combined or 'int pd' in combined or ('interest' in combined and not is_debit):
        return 'Interest Credit'
    if 'redemption' in combined or ('invest' in combined and is_credit):
        return 'Investment Redemption'
    if any(k in combined for k in ('investment', 'zerodha', 'groww', 'ibkr', 'indmoney', 'sip')):
        return 'Investment Redemption' if is_credit else 'Investment Outflow'
    if 'credit card' in combined or 'cc bill' in combined or 'card bill' in combined:
        return 'Credit Card Bill Payment'
    if 'bank transfer in' in combined or ('transfer' in combined and is_credit and 'self' in combined):
        return 'Bank Transfer In'
    if 'bank transfer out' in combined or ('transfer' in combined and is_debit and 'self' in combined):
        return 'Bank Transfer Out'
    if 'insurance' in combined or 'lic' in combined or 'premium' in combined:
        return 'Insurance Premium'
    if any(k in combined for k in ('advance tax', 'income tax', 'gst', 'tax payment')):
        return 'Tax / Advance Tax'
    if any(k in combined for k in ('subscription', 'auto-debit', 'autopay', 'netflix', 'spotify')):
        return 'Subscription / Auto-Debit'
    if any(k in combined for k in ('bill', 'utility', 'electric', 'broadband', 'recharge', 'bbps')):
        return 'Bill / Utility Payment'
    if any(k in combined for k in ('atm', 'cash wdl', 'cash withdrawal')):
        return 'ATM / Branch Cash Withdrawal'
    if any(k in combined for k in ('charge', 'sms fee', 'annual fee', 'penalty')):
        return 'Bank Charges'
    if 'cash spend' in combined:
        return 'Cash Spend'
    if 'upi' in combined and not is_credit:
        return 'UPI / Online Transfer Out'
    if 'adjustment' in combined:
        return 'Adjustment'
    return 'Withdrawal' if is_debit else 'Deposit'


def infer_direction(raw_direction: str, raw_type: str, credit_amt, debit_amt, description: str = ''):
    d = (raw_direction or '').strip().lower()
    if d:
        if 'credit' in d or d in ('cr', 'c', '+', 'in', 'deposit'):
            return 'Credit'
        if 'debit' in d or d in ('dr', 'd', '-', 'out', 'withdrawal'):
            return 'Debit'
    if (credit_amt or 0) > 0 and (debit_amt or 0) <= 0:
        return 'Credit'
    if (debit_amt or 0) > 0 and (credit_amt or 0) <= 0:
        return 'Debit'
    if (raw_type or '').strip():
        t = infer_transaction_type(raw_type, description, None)
        return 'Debit' if t in BANK_DEFAULT_DEBIT_TYPES else 'Credit'
    return None


def _norm_text(s: str) -> str:
    return re.sub(r'[^a-z0-9]', '', (s or '').lower())


def _norm_ref(s: str) -> str:
    return (s or '').strip().lower()


def _effective_net(row: dict) -> float:
    gross = float(row.get('amount') or 0.0)
    tds = float(row.get('tds_amount') or 0.0)
    if row.get('transaction_type') in ('Interest Credit', 'FD Interest Payout'):
        return max(0.0, gross - tds)
    return gross


def _contains_word(token: str, text: str) -> bool:
    if not token:
        return False
    return re.search(rf'\b{re.escape(token)}\b', text) is not None


def _extract_bank_tokens(text: str) -> set:
    lower = (text or '').lower()
    known = [
        ('sbi', ['sbi', 'state bank']),
        ('axis', ['axis']),
        ('hdfc', ['hdfc']),
        ('canara', ['canara']),
        ('tmb', ['tmb', 'tamilnad mercantile']),
        ('icici', ['icici']),
        ('kotak', ['kotak']),
        ('pnb', ['pnb', 'punjab national']),
        ('ippb', ['india post', 'ippb']),
    ]
    found = set()
    for canonical, terms in known:
        if any(_contains_word(term, lower) for term in terms):
            found.add(canonical)
    return found


def infer_counterparty_account(
    description: str,
    notes: str = '',
    current_account_id: int = None,
    other_accounts: list = None,
) -> dict:
    candidates = [
        a for a in (other_accounts or [])
        if a.get('id') != current_account_id and a.get('status') != 'Archived'
    ]
    if not candidates:
        return None
    haystack = f"{description or ''} {notes or ''}".lower()
    if not haystack.strip():
        return None

    # 1. Account last-4 digits match (highest confidence)
    digit_matches = []
    for acc in candidates:
        num = (acc.get('account_number') or '').strip()
        if len(num) >= 4 and num[-4:].lower() in haystack:
            digit_matches.append(acc)
    if len(digit_matches) == 1:
        return digit_matches[0]

    # 2. Nickname word/substring match
    nickname_matches = []
    for acc in candidates:
        nick = (acc.get('nickname') or '').strip().lower()
        if len(nick) >= 3 and nick in haystack:
            nickname_matches.append(acc)
    if len(nickname_matches) == 1:
        return nickname_matches[0]

    # 3. Bank name / common alias match
    aliases = {
        'sbi': ['sbi', 'state bank'],
        'tmb': ['tmb', 'tamilnad mercantile'],
        'axis': ['axis', 'axis bank'],
        'hdfc': ['hdfc', 'hdfc bank'],
        'canara': ['canara', 'canara bank'],
        'icici': ['icici', 'icici bank'],
        'kotak': ['kotak'],
        'pnb': ['pnb', 'punjab national'],
    }
    bank_matches = []
    for acc in candidates:
        bank_lower = (acc.get('bank_name') or '').strip().lower()
        if not bank_lower:
            continue
        if _contains_word(bank_lower, haystack):
            bank_matches.append(acc)
            continue
        matched_alias = False
        for canonical, keys in aliases.items():
            if canonical in bank_lower and any(_contains_word(k, haystack) for k in keys):
                matched_alias = True
                break
        if matched_alias:
            bank_matches.append(acc)
    if len(bank_matches) == 1:
        return bank_matches[0]

    return None


def _amount_matches(row: dict, db_tx: dict) -> bool:
    gross = float(row.get('amount') or 0.0)
    net = _effective_net(row)
    db_amt = float(db_tx.get('amount') or 0.0)
    return abs(db_amt - gross) <= 0.50 or abs(db_amt - net) <= 0.50


def detect_duplicates(rows: list, existing_txs: list) -> list:
    used_db_ids = set()

    def _day_diff(d1: datetime, d2: datetime) -> int:
        if not d1 or not d2:
            return 9999
        return abs((d1.date() - d2.date()).days)

    # Pass 1: Reference match (±7d, same side, ref >= 4 chars, amount ±0.50)
    for row in rows:
        row['duplicate_status'] = 'none'
        row['duplicate_label'] = ''
        if not row.get('is_valid'):
            row['is_selected'] = False
            continue
        r_ref = _norm_ref(row.get('reference_number'))
        if len(r_ref) < 4:
            continue
        r_dt = parse_import_date(row.get('date_iso'))
        match = next(
            (
                t for t in existing_txs
                if t['id'] not in used_db_ids
                and t['entry_side'] == row['entry_side']
                and _norm_ref(t.get('reference_number')) == r_ref
                and _day_diff(r_dt, t.get('transaction_date')) <= 7
                and _amount_matches(row, t)
            ),
            None,
        )
        if match:
            used_db_ids.add(match['id'])
            row['duplicate_status'] = 'ref_match'
            row['duplicate_label'] = 'DUP (REF MATCH)'
            row['is_selected'] = False

    # Pass 2: Exact day + side + amount ±0.50
    for row in rows:
        if row['duplicate_status'] != 'none' or not row.get('is_valid'):
            continue
        r_dt = parse_import_date(row.get('date_iso'))
        match = next(
            (
                t for t in existing_txs
                if t['id'] not in used_db_ids
                and t['entry_side'] == row['entry_side']
                and _day_diff(r_dt, t.get('transaction_date')) == 0
                and _amount_matches(row, t)
            ),
            None,
        )
        if match:
            used_db_ids.add(match['id'])
            row['duplicate_status'] = 'exact'
            row['duplicate_label'] = 'EXACT DUP'
            row['is_selected'] = False

    # Pass 3: Shifted 1-2 days + amount + ref or description overlap
    for row in rows:
        if row['duplicate_status'] != 'none' or not row.get('is_valid'):
            continue
        r_dt = parse_import_date(row.get('date_iso'))
        r_ref = _norm_ref(row.get('reference_number'))
        r_desc = _norm_text(row.get('description'))
        match = None
        for t in existing_txs:
            if t['id'] in used_db_ids or t['entry_side'] != row['entry_side']:
                continue
            dd = _day_diff(r_dt, t.get('transaction_date'))
            if dd < 1 or dd > 2 or not _amount_matches(row, t):
                continue
            db_ref = _norm_ref(t.get('reference_number'))
            db_desc = _norm_text(t.get('description'))
            ref_ok = bool(r_ref and db_ref and r_ref == db_ref)
            desc_ok = bool(r_desc and db_desc and (r_desc == db_desc or r_desc in db_desc or db_desc in r_desc))

            row_text_lower = f"{row.get('raw_type') or ''} {row.get('description') or ''} {row.get('notes') or ''}".lower()
            fd_ok = (
                t.get('transaction_type') == 'FD Creation'
                and (
                    row.get('transaction_type') == 'FD Creation'
                    or 'fixed deposit' in row_text_lower
                    or 'term deposit' in row_text_lower
                    or 'td initial' in row_text_lower
                    or 'td payin' in row_text_lower
                )
            )

            transfer_types = {'Bank Transfer Out', 'Bank Transfer In'}
            transfer_ok = False
            if row.get('transaction_type') in transfer_types and t.get('transaction_type') in transfer_types:
                row_tokens = _extract_bank_tokens(f"{row.get('description') or ''} {row.get('notes') or ''}")
                db_tokens = _extract_bank_tokens(f"{t.get('description') or ''} {t.get('notes') or ''}")
                transfer_ok = bool(row_tokens & db_tokens)

            if ref_ok or desc_ok or fd_ok or transfer_ok:
                match = t
                break
        if match:
            used_db_ids.add(match['id'])
            dt_str = match['transaction_date'].strftime('%d-%m-%Y') if match.get('transaction_date') else ''
            row['duplicate_status'] = 'fuzzy_shift'
            row['duplicate_label'] = f'SHIFTED DUP ({dt_str})'
            row['is_selected'] = False

    # Pass 4: In-file duplicates
    for i, row_i in enumerate(rows):
        if row_i['duplicate_status'] != 'none' or not row_i.get('is_valid'):
            continue
        dt_i = parse_import_date(row_i.get('date_iso'))
        ref_i = _norm_ref(row_i.get('reference_number'))
        desc_i = _norm_text(row_i.get('description'))
        net_i = _effective_net(row_i)
        for j in range(i):
            row_j = rows[j]
            if not row_j.get('is_valid') or row_j['entry_side'] != row_i['entry_side']:
                continue
            dt_j = parse_import_date(row_j.get('date_iso'))
            if _day_diff(dt_i, dt_j) != 0:
                continue
            if abs(net_i - _effective_net(row_j)) > 0.50:
                continue
            ref_j = _norm_ref(row_j.get('reference_number'))
            desc_j = _norm_text(row_j.get('description'))
            same_ref = bool(ref_i and ref_j and ref_i == ref_j)
            same_desc = bool(desc_i and desc_i == desc_j)
            if same_ref or same_desc:
                row_i['duplicate_status'] = 'in_file'
                row_i['duplicate_label'] = f"FILE DUP (ROW {row_j['row_index']})"
                row_i['is_selected'] = False
                break

    for row in rows:
        if row.get('is_valid') and row['duplicate_status'] == 'none' and 'is_selected' not in row:
            row['is_selected'] = True
    return rows


def build_parsed_rows(grid: list, header_offset: int, col_map: dict, type_overrides: dict, account: dict) -> dict:
    if not grid or header_offset < 0 or header_offset >= len(grid):
        return {'headers': [], 'rows': [], 'unique_raw_types': []}

    headers = grid[header_offset]
    data_rows = grid[header_offset + 1:]

    col_index_by_field = {}
    for k, field in (col_map or {}).items():
        if field and field != 'ignore':
            col_index_by_field.setdefault(field, []).append(int(k))

    def _cell(r, field):
        idxs = col_index_by_field.get(field) or []
        for idx in idxs:
            if 0 <= idx < len(r) and str(r[idx]).strip():
                return str(r[idx]).strip()
        return ''

    parsed_rows = []
    unique_raw_types = []
    seen_raw = set()

    for idx, r in enumerate(data_rows):
        if not any(str(c).strip() for c in r):
            continue
        raw_date = _cell(r, 'date')
        raw_type = _cell(r, 'transaction_type')
        raw_dir = _cell(r, 'direction')
        raw_amt = _cell(r, 'amount')
        raw_cred = _cell(r, 'credit_amount')
        raw_deb = _cell(r, 'debit_amount')
        raw_tds = _cell(r, 'tds')
        raw_desc = _cell(r, 'description')
        raw_ref = _cell(r, 'reference')
        raw_notes = _cell(r, 'notes')

        if raw_type and raw_type not in seen_raw:
            seen_raw.add(raw_type)
            unique_raw_types.append(raw_type)

        dt = parse_import_date(raw_date)
        s_amt = parse_decimal(raw_amt)
        c_amt = parse_decimal(raw_cred)
        d_amt = parse_decimal(raw_deb)
        tds_val = max(0.0, parse_decimal(raw_tds) or 0.0)

        inferred_side = infer_direction(raw_dir, raw_type, c_amt, d_amt, raw_desc)
        if raw_type and raw_type in (type_overrides or {}):
            resolved_type = type_overrides[raw_type]
        else:
            resolved_type = infer_transaction_type(raw_type, raw_desc, inferred_side)

        if resolved_type == 'Adjustment':
            entry_side = inferred_side or 'Credit'
        elif not raw_type:
            entry_side = inferred_side or ('Debit' if resolved_type in BANK_DEFAULT_DEBIT_TYPES else 'Credit')
        else:
            entry_side = 'Debit' if resolved_type in BANK_DEFAULT_DEBIT_TYPES else 'Credit'

        amount = None
        for v in (s_amt, c_amt, d_amt):
            if v is not None and v > 0:
                amount = round(v, 2)
                break

        errors = []
        if dt is None:
            errors.append('Invalid/missing Date')
        if amount is None or amount <= 0:
            errors.append('Invalid/missing Amount')

        is_valid = len(errors) == 0
        parsed_rows.append({
            'row_index': idx + header_offset + 2,
            'date_iso': dt.strftime('%Y-%m-%d') if dt else '',
            'date_display': dt.strftime('%d-%m-%Y') if dt else (raw_date or 'Invalid'),
            'raw_type': raw_type,
            'transaction_type': resolved_type,
            'entry_side': entry_side,
            'amount': amount or 0.0,
            'tds_amount': round(tds_val, 2),
            'description': raw_desc or resolved_type,
            'reference_number': raw_ref,
            'notes': raw_notes,
            'is_valid': is_valid,
            'error_message': '; '.join(errors),
            'duplicate_status': 'none',
            'duplicate_label': '',
            'is_selected': is_valid,
            'counterparty_account_id': None,
            'linked_counterparty_tx_id': None,
        })

    existing_txs = BankTransactionRepository.get_by_account(account['id'])
    detect_duplicates(parsed_rows, existing_txs)

    other_accounts = [
        a for a in BankAccountRepository.get_all(include_archived=False)
        if a.get('id') != account.get('id')
    ]
    for row in parsed_rows:
        if row.get('is_valid') and row.get('transaction_type') in ('Bank Transfer Out', 'Bank Transfer In'):
            inferred_cp = infer_counterparty_account(
                description=row.get('description') or '',
                notes=row.get('notes') or '',
                current_account_id=account.get('id'),
                other_accounts=other_accounts,
            )
            if inferred_cp:
                matches = find_matching_unlinked_counterparty_txs(row, inferred_cp['id'])
                if matches:
                    row['counterparty_account_id'] = inferred_cp['id']
                    row['linked_counterparty_tx_id'] = matches[0]['id']

    return {
        'headers': headers,
        'rows': parsed_rows,
        'unique_raw_types': unique_raw_types,
    }


def generate_llm_prompt(account: dict, txs: list, from_date: datetime, to_date: datetime) -> str:
    is_cash = _is_cash_account(account)
    credit_list = ', '.join(manual_bank_credit_types(is_cash))
    debit_list = ', '.join(manual_bank_debit_types(is_cash))
    dated = [t['transaction_date'] for t in txs if t.get('transaction_date')]
    latest_str = max(dated).strftime('%Y-%m-%d') if dated else 'None yet'
    from_str = from_date.strftime('%Y-%m-%d')
    to_str = to_date.strftime('%Y-%m-%d')
    masked = account.get('masked_account_number') or 'Not Set'

    return f"""Convert the attached/pasted bank statement into a clean CSV table ready for import into my portfolio tracker.

ACCOUNT CONTEXT:
- Bank: {account.get('bank_name', '')}
- Account Nickname: {account.get('nickname', '')} ({account.get('account_type', 'Savings')})
- Masked Account #: {masked}
- Currency: INR
- Requested Date Range: {from_str} to {to_str}
- Latest Entry Already in App: {latest_str}

REQUIRED OUTPUT FORMAT:
Output ONLY a valid RFC-4180 CSV code block (no extra prose) with Row 1 having this EXACT header:
Date,Type,Direction,Amount,TDS,Description,Reference,Notes

COLUMN RULES:
1. Date: YYYY-MM-DD format, sorted chronologically ascending (settled transactions only, skip pending holds).
2. Direction: Must be either Credit or Debit.
3. Amount: Positive decimal without currency symbols or commas (e.g. 12500.50).
   - For Interest Credit / FD Interest Payout, set Amount = GROSS interest and TDS = TDS deducted (Net = Amount - TDS).
   - For all other transaction types, set TDS = 0.
4. Type: Pick the CLOSEST exact match from the allowed lists below (or Adjustment for manual reconciliation):
   - Allowed Credit Types: {credit_list}
   - Allowed Debit Types: {debit_list}
   - IMPORTANT: Use "Interest Credit" ONLY for bank savings interest (NOT stock dividends, refunds, rent, or broker payouts; use "Dividend / Payout Credit", "Refund / Cashback", "Rental / Side Income", etc. instead).
5. Description: Clean, human-readable merchant/counterparty description for BOTH Credits and Debits (never leave blank).
6. Reference: Extract UTR / UPI / IMPS / NEFT / Cheque # if present, otherwise leave blank.
7. Notes: Optional trimmed bank narration or context (wrap in quotes if it contains commas)."""


def sample_csv() -> str:
    return """Date,Type,Direction,Amount,TDS,Description,Reference,Notes
2026-12-01,Salary / Income Credit,Credit,85000.00,0,December Salary Credit,NEFT-89102341,Monthly payroll
2026-12-03,UPI / Online Transfer Out,Debit,1450.00,0,BigBasket Grocery Order,UPI-433910291823,Household groceries
2026-12-05,Bill / Utility Payment,Debit,2100.00,0,BESCOM Electricity Bill,BBPS-771209,Monthly power bill
2026-12-10,Refund / Cashback,Credit,320.00,0,Amazon Cashback Credit,REV-552190,Card offer cashback
2026-12-15,Investment Outflow,Debit,25000.00,0,Zerodha Kite Fund Transfer,IMPS-66128391,Brokerage funding
2026-12-31,Interest Credit,Credit,1250.00,125.00,Q3 Savings Account Interest,SBINT-2026Q3,"Gross 1250, TDS 125"
"""


def find_matching_unlinked_counterparty_txs(row: dict, counterparty_acc_id: int) -> list:
    amt = round(float(row.get('amount') or 0.0), 2)
    row_dt = parse_import_date(row.get('date_iso'))
    if amt <= 0 or not row_dt or not counterparty_acc_id:
        return []

    tx_type = (row.get('transaction_type') or '').strip()
    side = (row.get('entry_side') or '').strip()
    is_out = (tx_type == 'Bank Transfer Out') or (tx_type != 'Bank Transfer In' and side == 'Debit')
    return BankingService.matching_unlinked_peers(row_dt, amt, is_out, int(counterparty_acc_id))


def execute_statement_import(account_id: int, selected_rows: list) -> dict:
    acc = BankAccountRepository.get_by_id(account_id)
    if not acc:
        raise ValueError("Bank account not found.")
    is_cash = _is_cash_account(acc)

    created_ids = []
    linked_existing_transfers = []
    imported_credits = 0.0
    imported_debits = 0.0
    credit_count = 0
    debit_count = 0
    paired_transfer_count = 0

    try:
        for row in selected_rows:
            tx_dt = parse_import_date(row.get('date_iso'))
            amt = round(float(row.get('amount') or 0.0), 2)
            tds = round(max(0.0, float(row.get('tds_amount') or 0.0)), 2)
            tx_type = (row.get('transaction_type') or 'Deposit').strip()
            side = row.get('entry_side') or ('Debit' if tx_type in BANK_DEFAULT_DEBIT_TYPES else 'Credit')
            desc = (row.get('description') or tx_type).strip()
            ref = (row.get('reference_number') or '').strip()
            notes = (row.get('notes') or '').strip()
            raw_cp_id = row.get('counterparty_account_id')
            cp_id = int(raw_cp_id) if raw_cp_id not in (None, '', False) else None
            raw_peer_id = row.get('linked_counterparty_tx_id')
            peer_tx_id = int(raw_peer_id) if raw_peer_id not in (None, '', False) else None
            if not tx_dt or amt <= 0:
                continue

            is_paired_transfer = tx_type in ('Bank Transfer Out', 'Bank Transfer In') and cp_id is not None

            if is_paired_transfer:
                if cp_id == account_id:
                    raise ValueError("Counterparty bank account must be different from the statement account.")
                cp_acc = BankAccountRepository.get_by_id(cp_id)
                if not cp_acc:
                    raise ValueError("Selected counterparty bank account could not be found.")
                is_out = (tx_type == 'Bank Transfer Out')
                expected_side = 'Debit' if is_out else 'Credit'
                custom_desc = desc if (desc and desc not in ('Bank Transfer Out', 'Bank Transfer In')) else ''

                if peer_tx_id is not None:
                    # Case A: Record current account's side & link to pre-existing counterparty entry
                    tx_id = BankingService.record_bank_transaction(
                        account_id=account_id,
                        tx_type=tx_type,
                        amount=amt,
                        tx_date=tx_dt,
                        description=custom_desc or (f"Transfer to {cp_acc['display_title']}" if is_out else f"Transfer from {cp_acc['display_title']}"),
                        entry_side=expected_side,
                        notes=notes,
                        reference_number=ref,
                    )
                    created_ids.append(tx_id)
                    link_rec = BankingService.link_existing_transfer_pair(tx_id, peer_tx_id)
                    linked_existing_transfers.append(link_rec)
                else:
                    # Case B: Create a paired inter-bank transfer affecting both accounts
                    src_id = account_id if is_out else cp_id
                    dst_id = cp_id if is_out else account_id
                    _, out_id, in_id = BankingService.transfer_between_accounts_paired(
                        source_id=src_id,
                        dest_id=dst_id,
                        amount=amt,
                        tx_date=tx_dt,
                        description='',
                        notes=notes,
                        ref=ref,
                        custom_out_description=custom_desc if is_out else '',
                        custom_in_description=custom_desc if not is_out else '',
                    )
                    created_ids.append(out_id if is_out else in_id)

                if is_out:
                    imported_debits += amt
                    debit_count += 1
                else:
                    imported_credits += amt
                    credit_count += 1
                paired_transfer_count += 1
            elif tx_type == 'Interest Credit' and not is_cash:
                tx_id = BankingService.record_savings_interest(
                    account_id=account_id,
                    gross_interest=amt,
                    tds_amount=tds,
                    credit_date=tx_dt,
                    notes=notes or desc,
                    ref=ref,
                )
                if desc:
                    from app.db import get_db
                    get_db().execute("UPDATE ZBANKTRANSACTION SET ZTXDESCRIPTION = ? WHERE Z_PK = ?;", (desc, tx_id))
                    get_db().commit()
                net = round(max(0.0, amt - min(tds, amt)), 2)
                imported_credits += net
                credit_count += 1
                created_ids.append(tx_id)
            else:
                tx_id = BankingService.record_bank_transaction(
                    account_id=account_id,
                    tx_type=tx_type,
                    amount=amt,
                    tx_date=tx_dt,
                    description=desc,
                    entry_side=side if tx_type == 'Adjustment' else None,
                    notes=notes,
                    reference_number=ref,
                )
                if side == 'Credit':
                    imported_credits += amt
                    credit_count += 1
                else:
                    imported_debits += amt
                    debit_count += 1
                created_ids.append(tx_id)
    except Exception:
        BankingService.unlink_existing_transfer_links(linked_existing_transfers)
        for cid in created_ids:
            try:
                BankingService.delete_bank_transaction(cid)
            except Exception:
                pass
        raise

    return {
        'inserted_ids': created_ids,
        'imported_count': len(created_ids),
        'credit_count': credit_count,
        'debit_count': debit_count,
        'imported_credits': round(imported_credits, 2),
        'imported_debits': round(imported_debits, 2),
        'paired_transfer_count': paired_transfer_count,
        'linked_existing_transfers': linked_existing_transfers,
    }


def undo_statement_import(tx_ids: list, linked_existing_transfers: list = None) -> int:
    BankingService.unlink_existing_transfer_links(linked_existing_transfers or [])
    deleted = 0
    for tid in tx_ids or []:
        try:
            BankingService.delete_bank_transaction(int(tid))
            deleted += 1
        except Exception:
            pass
    return deleted
