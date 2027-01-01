import uuid
from datetime import datetime, timezone
from app.db import get_db, get_entity_and_next_pk, uuid_to_bytes, bytes_to_uuid
from app.utils.date_utils import core_data_timestamp_to_datetime, datetime_to_core_data_timestamp


DEFAULT_EXPENSE_CATEGORIES = [
    ("Groceries", "cart.fill", "#30D158"),
    ("Dining & Food", "fork.knife", "#FF9F0A"),
    ("Transport & Fuel", "car.fill", "#0A84FF"),
    ("Bills & Utilities", "bolt.fill", "#5E5CE6"),
    ("Shopping", "bag.fill", "#BF5AF2"),
    ("Healthcare", "cross.case.fill", "#FF453A"),
    ("Travel", "airplane", "#64D2FF"),
    ("Entertainment", "film.fill", "#FF375F"),
    ("Rent & Housing", "house.fill", "#AC8E68"),
    ("Other Expenses", "tag.fill", "#8E8E93"),
]

EXPENSE_ICON_MAP = {
    "cart.fill": "fa-solid fa-cart-shopping",
    "fork.knife": "fa-solid fa-utensils",
    "car.fill": "fa-solid fa-car",
    "bolt.fill": "fa-solid fa-bolt",
    "bag.fill": "fa-solid fa-bag-shopping",
    "cross.case.fill": "fa-solid fa-kit-medical",
    "airplane": "fa-solid fa-plane",
    "film.fill": "fa-solid fa-film",
    "house.fill": "fa-solid fa-house",
    "book.fill": "fa-solid fa-book",
    "tag.fill": "fa-solid fa-tag",
}


def _norm_hex(val: str, default: str = "#8E8E93") -> str:
    s = (val or "").strip()
    if not s:
        return default
    return s if s.startswith("#") else f"#{s}"


def _ts(dt):
    return datetime_to_core_data_timestamp(dt) if dt else None


def _dt(ts):
    return core_data_timestamp_to_datetime(ts) if ts is not None else None


class BankInstitutionRepository:
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("SELECT * FROM ZBANKINSTITUTION ORDER BY ZNAME ASC;").fetchall()
        return [BankInstitutionRepository._map(r) for r in rows]

    @staticmethod
    def get_by_id(inst_id: int):
        db = get_db()
        row = db.execute("SELECT * FROM ZBANKINSTITUTION WHERE Z_PK = ?;", (inst_id,)).fetchone()
        return BankInstitutionRepository._map(row) if row else None

    @staticmethod
    def find_or_create(name: str, short_code: str = None, compounding: str = "Quarterly", convention: str = "Indian Bank Quarterly Compounding") -> int:
        db = get_db()
        clean = (name or '').strip()
        row = db.execute("SELECT Z_PK FROM ZBANKINSTITUTION WHERE LOWER(ZNAME) = LOWER(?) LIMIT 1;", (clean,)).fetchone()
        if row:
            return row['Z_PK']
        ent_id, new_pk = get_entity_and_next_pk("BankInstitution")
        now_ts = _ts(datetime.now(timezone.utc))
        sc = (short_code or ''.join([w[0] for w in clean.split()[:3]]).upper() or clean[:4].upper())
        db.execute("""
            INSERT INTO ZBANKINSTITUTION (
                Z_PK, Z_ENT, Z_OPT, ZCREATEDAT, ZDEFAULTCOMPOUNDINGFREQUENCYRAW,
                ZDEFAULTDAYCOUNTCONVENTIONRAW, ZNAME, ZNOTES, ZSHORTCODE, ZID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?);
        """, (new_pk, ent_id, now_ts, compounding, convention, clean, '', sc, uuid_to_bytes(uuid.uuid4())))
        db.commit()
        return new_pk

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'name': d.get('ZNAME') or '',
            'short_code': d.get('ZSHORTCODE') or '',
            'default_compounding': d.get('ZDEFAULTCOMPOUNDINGFREQUENCYRAW') or 'Quarterly',
            'default_convention': d.get('ZDEFAULTDAYCOUNTCONVENTIONRAW') or 'Indian Bank Quarterly Compounding',
            'notes': d.get('ZNOTES') or '',
            'created_at': _dt(d.get('ZCREATEDAT')),
        }


class BankAccountRepository:
    @staticmethod
    def get_all(include_archived: bool = True):
        db = get_db()
        rows = db.execute("""
            SELECT a.*, i.ZNAME as inst_name, i.ZSHORTCODE as inst_short, c.ZNAME as cat_name
            FROM ZBANKACCOUNT a
            LEFT JOIN ZBANKINSTITUTION i ON a.ZINSTITUTION = i.Z_PK
            LEFT JOIN ZCATEGORY c ON a.ZCATEGORY = c.Z_PK
            ORDER BY a.ZISCASHINHAND ASC, a.ZBANKNAMESNAPSHOT ASC, a.ZNICKNAME ASC;
        """).fetchall()
        items = [BankAccountRepository._map(r) for r in rows]
        if not include_archived:
            items = [x for x in items if x['status'] != 'Archived']
        return items

    @staticmethod
    def get_by_id(acc_id: int):
        db = get_db()
        row = db.execute("""
            SELECT a.*, i.ZNAME as inst_name, i.ZSHORTCODE as inst_short, c.ZNAME as cat_name
            FROM ZBANKACCOUNT a
            LEFT JOIN ZBANKINSTITUTION i ON a.ZINSTITUTION = i.Z_PK
            LEFT JOIN ZCATEGORY c ON a.ZCATEGORY = c.Z_PK
            WHERE a.Z_PK = ?;
        """, (acc_id,)).fetchone()
        return BankAccountRepository._map(row) if row else None

    @staticmethod
    def get_by_uuid(uid_str: str):
        if not uid_str:
            return None
        db = get_db()
        row = db.execute("""
            SELECT a.*, i.ZNAME as inst_name, i.ZSHORTCODE as inst_short, c.ZNAME as cat_name
            FROM ZBANKACCOUNT a
            LEFT JOIN ZBANKINSTITUTION i ON a.ZINSTITUTION = i.Z_PK
            LEFT JOIN ZCATEGORY c ON a.ZCATEGORY = c.Z_PK
            WHERE a.ZID = ? LIMIT 1;
        """, (uuid_to_bytes(uid_str),)).fetchone()
        return BankAccountRepository._map(row) if row else None

    @staticmethod
    def get_by_category(cat_id: int):
        return [a for a in BankAccountRepository.get_all() if a['category_id'] == cat_id]

    @staticmethod
    def create(data: dict) -> int:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("BankAccount")
        now_ts = _ts(datetime.now(timezone.utc))
        uid = uuid_to_bytes(data.get('uuid') or uuid.uuid4())
        open_dt = data.get('opening_balance_date') or datetime.now(timezone.utc)
        bank_name = (data.get('bank_name') or 'Bank').strip()
        inst_id = data.get('institution_id') or BankInstitutionRepository.find_or_create(bank_name)

        db.execute("""
            INSERT INTO ZBANKACCOUNT (
                Z_PK, Z_ENT, Z_OPT, ZCATEGORY, ZINSTITUTION, ZISCASHINHAND, ZCREATEDAT,
                ZINTERESTRATE, ZOPENINGBALANCE, ZOPENINGBALANCEDATE, ZUPDATEDAT,
                ZACCOUNTHOLDER, ZACCOUNTNUMBER, ZACCOUNTTYPERAW, ZBANKNAMESNAPSHOT,
                ZBRANCH, ZIFSC, ZINTERESTCALCULATIONFREQUENCYRAW, ZINTERESTCREDITFREQUENCYRAW,
                ZNICKNAME, ZNOTES, ZSTATUSRAW, ZID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            data.get('category_id'),
            inst_id,
            1 if data.get('is_cash_in_hand') else 0,
            now_ts,
            float(data.get('interest_rate') or 0.0),
            float(data.get('opening_balance') or 0.0),
            _ts(open_dt),
            now_ts,
            data.get('account_holder') or '',
            data.get('account_number') or '',
            data.get('account_type') or 'Savings',
            bank_name,
            data.get('branch') or '',
            data.get('ifsc') or '',
            data.get('interest_calculation_frequency') or 'Quarterly',
            data.get('interest_credit_frequency') or 'Quarterly',
            data.get('nickname') or 'Primary',
            data.get('notes') or '',
            data.get('status') or 'Active',
            uid,
        ))
        db.commit()
        return new_pk

    @staticmethod
    def update(acc_id: int, data: dict):
        db = get_db()
        now_ts = _ts(datetime.now(timezone.utc))
        bank_name = (data.get('bank_name') or 'Bank').strip()
        inst_id = data.get('institution_id') or BankInstitutionRepository.find_or_create(bank_name)
        open_dt = data.get('opening_balance_date')
        db.execute("""
            UPDATE ZBANKACCOUNT SET
                ZCATEGORY = ?, ZINSTITUTION = ?, ZISCASHINHAND = ?,
                ZINTERESTRATE = ?, ZOPENINGBALANCE = ?, ZOPENINGBALANCEDATE = COALESCE(?, ZOPENINGBALANCEDATE),
                ZUPDATEDAT = ?, ZACCOUNTHOLDER = ?, ZACCOUNTNUMBER = ?, ZACCOUNTTYPERAW = ?,
                ZBANKNAMESNAPSHOT = ?, ZBRANCH = ?, ZIFSC = ?,
                ZINTERESTCALCULATIONFREQUENCYRAW = ?, ZINTERESTCREDITFREQUENCYRAW = ?,
                ZNICKNAME = ?, ZNOTES = ?, ZSTATUSRAW = ?
            WHERE Z_PK = ?;
        """, (
            data.get('category_id'),
            inst_id,
            1 if data.get('is_cash_in_hand') else 0,
            float(data.get('interest_rate') or 0.0),
            float(data.get('opening_balance') or 0.0),
            _ts(open_dt) if open_dt else None,
            now_ts,
            data.get('account_holder') or '',
            data.get('account_number') or '',
            data.get('account_type') or 'Savings',
            bank_name,
            data.get('branch') or '',
            data.get('ifsc') or '',
            data.get('interest_calculation_frequency') or 'Quarterly',
            data.get('interest_credit_frequency') or 'Quarterly',
            data.get('nickname') or 'Primary',
            data.get('notes') or '',
            data.get('status') or 'Active',
            acc_id,
        ))
        db.commit()

    @staticmethod
    def link_to_category(acc_id: int, cat_id: int):
        db = get_db()
        db.execute("UPDATE ZBANKACCOUNT SET ZCATEGORY = ?, ZUPDATEDAT = ? WHERE Z_PK = ?;", (cat_id, _ts(datetime.now(timezone.utc)), acc_id))
        db.commit()

    @staticmethod
    def set_status(acc_id: int, status: str):
        db = get_db()
        db.execute("UPDATE ZBANKACCOUNT SET ZSTATUSRAW = ?, ZUPDATEDAT = ? WHERE Z_PK = ?;", (status, _ts(datetime.now(timezone.utc)), acc_id))
        db.commit()

    @staticmethod
    def set_opening_balance(acc_id: int, amount: float):
        db = get_db()
        db.execute("UPDATE ZBANKACCOUNT SET ZOPENINGBALANCE = ?, ZUPDATEDAT = ? WHERE Z_PK = ?;", (float(amount), _ts(datetime.now(timezone.utc)), acc_id))
        db.commit()

    @staticmethod
    def delete(acc_id: int):
        db = get_db()
        db.execute("DELETE FROM ZBANKTRANSACTION WHERE ZACCOUNT = ?;", (acc_id,))
        db.execute("DELETE FROM ZPASSIVEINCOMEENTRY WHERE ZBANKACCOUNT = ?;", (acc_id,))
        fd_rows = db.execute("SELECT Z_PK FROM ZFIXEDDEPOSIT WHERE ZBANKACCOUNT = ?;", (acc_id,)).fetchall()
        for r in fd_rows:
            FixedDepositRepository.delete(r['Z_PK'])
        cc_rows = db.execute("SELECT Z_PK FROM ZCREDITCARD WHERE ZBANKACCOUNT = ?;", (acc_id,)).fetchall()
        for r in cc_rows:
            CreditCardRepository.delete(r['Z_PK'])
        db.execute("DELETE FROM ZBANKACCOUNT WHERE Z_PK = ?;", (acc_id,))
        db.commit()

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        bank_name = d.get('inst_name') or d.get('ZBANKNAMESNAPSHOT') or 'Bank'
        nickname = d.get('ZNICKNAME') or 'Primary'
        acc_num = (d.get('ZACCOUNTNUMBER') or '').strip()
        masked = f"•••• {acc_num[-4:]}" if len(acc_num) >= 4 else (acc_num if acc_num else 'Not Set')
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'category_id': d.get('ZCATEGORY'),
            'category_name': d.get('cat_name') or '',
            'institution_id': d.get('ZINSTITUTION'),
            'bank_name': bank_name,
            'bank_name_snapshot': d.get('ZBANKNAMESNAPSHOT') or bank_name,
            'nickname': nickname,
            'display_title': 'Cash in Hand' if bool(d.get('ZISCASHINHAND')) else f"{bank_name} – {nickname}",
            'account_number': acc_num,
            'masked_account_number': masked,
            'account_type': d.get('ZACCOUNTTYPERAW') or 'Savings',
            'ifsc': d.get('ZIFSC') or '',
            'branch': d.get('ZBRANCH') or '',
            'account_holder': d.get('ZACCOUNTHOLDER') or '',
            'opening_balance': float(d.get('ZOPENINGBALANCE') or 0.0),
            'opening_balance_date': _dt(d.get('ZOPENINGBALANCEDATE')),
            'interest_rate': float(d.get('ZINTERESTRATE') or 0.0),
            'interest_calculation_frequency': d.get('ZINTERESTCALCULATIONFREQUENCYRAW') or 'Quarterly',
            'interest_credit_frequency': d.get('ZINTERESTCREDITFREQUENCYRAW') or 'Quarterly',
            'status': d.get('ZSTATUSRAW') or 'Active',
            'is_cash_in_hand': bool(d.get('ZISCASHINHAND')),
            'notes': d.get('ZNOTES') or '',
            'created_at': _dt(d.get('ZCREATEDAT')),
            'updated_at': _dt(d.get('ZUPDATEDAT')),
        }


class BankTransactionRepository:
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("""
            SELECT t.*, a.ZBANKNAMESNAPSHOT as bank_name, a.ZNICKNAME as nickname, a.ZISCASHINHAND as is_cash
            FROM ZBANKTRANSACTION t
            LEFT JOIN ZBANKACCOUNT a ON t.ZACCOUNT = a.Z_PK
            ORDER BY t.ZTRANSACTIONDATE DESC, t.ZCREATEDAT DESC, t.Z_PK DESC;
        """).fetchall()
        return [BankTransactionRepository._map(r) for r in rows]

    @staticmethod
    def get_by_account(acc_id: int):
        db = get_db()
        rows = db.execute("""
            SELECT t.*, a.ZBANKNAMESNAPSHOT as bank_name, a.ZNICKNAME as nickname, a.ZISCASHINHAND as is_cash
            FROM ZBANKTRANSACTION t
            LEFT JOIN ZBANKACCOUNT a ON t.ZACCOUNT = a.Z_PK
            WHERE t.ZACCOUNT = ?
            ORDER BY t.ZTRANSACTIONDATE DESC, t.ZCREATEDAT DESC, t.Z_PK DESC;
        """, (acc_id,)).fetchall()
        return [BankTransactionRepository._map(r) for r in rows]

    @staticmethod
    def get_by_id(tx_id: int):
        db = get_db()
        row = db.execute("""
            SELECT t.*, a.ZBANKNAMESNAPSHOT as bank_name, a.ZNICKNAME as nickname, a.ZISCASHINHAND as is_cash
            FROM ZBANKTRANSACTION t
            LEFT JOIN ZBANKACCOUNT a ON t.ZACCOUNT = a.Z_PK
            WHERE t.Z_PK = ?;
        """, (tx_id,)).fetchone()
        return BankTransactionRepository._map(row) if row else None

    @staticmethod
    def get_by_uuid(uid_str: str):
        if not uid_str:
            return None
        db = get_db()
        row = db.execute("""
            SELECT t.*, a.ZBANKNAMESNAPSHOT as bank_name, a.ZNICKNAME as nickname, a.ZISCASHINHAND as is_cash
            FROM ZBANKTRANSACTION t
            LEFT JOIN ZBANKACCOUNT a ON t.ZACCOUNT = a.Z_PK
            WHERE t.ZID = ? LIMIT 1;
        """, (uuid_to_bytes(uid_str),)).fetchone()
        return BankTransactionRepository._map(row) if row else None

    @staticmethod
    def find_by_idempotency_key(key: str):
        if not key:
            return None
        db = get_db()
        row = db.execute("SELECT * FROM ZBANKTRANSACTION WHERE ZIDEMPOTENCYKEY = ? LIMIT 1;", (key,)).fetchone()
        return BankTransactionRepository._map(row) if row else None

    @staticmethod
    def get_by_transfer_group(group_uuid: str):
        if not group_uuid:
            return []
        db = get_db()
        rows = db.execute("SELECT * FROM ZBANKTRANSACTION WHERE ZTRANSFERGROUPID = ?;", (uuid_to_bytes(group_uuid),)).fetchall()
        return [BankTransactionRepository._map(r) for r in rows]

    @staticmethod
    def create(data: dict) -> tuple:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("BankTransaction")
        now_ts = _ts(datetime.now(timezone.utc))
        uid_str = str(data.get('uuid') or uuid.uuid4())
        tx_date = data.get('transaction_date') or datetime.now(timezone.utc)

        db.execute("""
            INSERT INTO ZBANKTRANSACTION (
                Z_PK, Z_ENT, Z_OPT, ZACCOUNT, ZAMOUNT, ZCREATEDAT, ZTRANSACTIONDATE,
                ZAUDITLOG, ZENTRYSIDERAW, ZIDEMPOTENCYKEY, ZLINKEDFDNAMESNAPSHOT,
                ZNOTES, ZREFERENCENUMBER, ZTRANSACTIONTYPERAW, ZTXDESCRIPTION,
                ZCOUNTERPARTYACCOUNTID, ZID, ZLINKEDCREDITCARDID, ZLINKEDCREDITCARDTRANSACTIONID,
                ZLINKEDEXPENSEID, ZLINKEDFDID, ZTRANSFERGROUPID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            data.get('account_id'),
            round(float(data.get('amount') or 0.0), 2),
            now_ts,
            _ts(tx_date),
            data.get('audit_log') or '',
            data.get('entry_side') or 'Credit',
            data.get('idempotency_key'),
            data.get('linked_fd_name_snapshot'),
            data.get('notes') or '',
            data.get('reference_number') or '',
            data.get('transaction_type') or 'Deposit',
            data.get('description') or '',
            uuid_to_bytes(data.get('counterparty_account_uuid')),
            uuid_to_bytes(uid_str),
            uuid_to_bytes(data.get('linked_credit_card_uuid')),
            uuid_to_bytes(data.get('linked_credit_card_tx_uuid')),
            uuid_to_bytes(data.get('linked_expense_uuid')),
            uuid_to_bytes(data.get('linked_fd_uuid')),
            uuid_to_bytes(data.get('transfer_group_uuid')),
        ))
        db.commit()
        return new_pk, uid_str

    @staticmethod
    def update(tx_id: int, data: dict):
        db = get_db()
        db.execute("""
            UPDATE ZBANKTRANSACTION SET
                ZAMOUNT = ?, ZTRANSACTIONDATE = ?, ZENTRYSIDERAW = ?,
                ZTRANSACTIONTYPERAW = COALESCE(?, ZTRANSACTIONTYPERAW),
                ZTXDESCRIPTION = ?, ZNOTES = ?, ZREFERENCENUMBER = ?,
                ZAUDITLOG = ?, ZLINKEDEXPENSEID = ?
            WHERE Z_PK = ?;
        """, (
            round(float(data.get('amount') or 0.0), 2),
            _ts(data.get('transaction_date')),
            data.get('entry_side'),
            data.get('transaction_type'),
            data.get('description') or '',
            data.get('notes') or '',
            data.get('reference_number') or '',
            data.get('audit_log') or '',
            uuid_to_bytes(data.get('linked_expense_uuid')),
            tx_id,
        ))
        db.commit()

    @staticmethod
    def set_transfer_link(tx_id: int, group_uuid: str, counterparty_acc_uuid: str, tx_type: str = None):
        db = get_db()
        db.execute("""
            UPDATE ZBANKTRANSACTION SET
                ZTRANSFERGROUPID = ?,
                ZCOUNTERPARTYACCOUNTID = ?,
                ZTRANSACTIONTYPERAW = COALESCE(?, ZTRANSACTIONTYPERAW)
            WHERE Z_PK = ?;
        """, (
            uuid_to_bytes(group_uuid) if group_uuid else None,
            uuid_to_bytes(counterparty_acc_uuid) if counterparty_acc_uuid else None,
            tx_type,
            tx_id,
        ))
        db.commit()

    @staticmethod
    def clear_transfer_link(tx_id: int, tx_type: str = None):
        db = get_db()
        db.execute("""
            UPDATE ZBANKTRANSACTION SET
                ZTRANSFERGROUPID = NULL,
                ZCOUNTERPARTYACCOUNTID = NULL,
                ZTRANSACTIONTYPERAW = COALESCE(?, ZTRANSACTIONTYPERAW)
            WHERE Z_PK = ?;
        """, (tx_type, tx_id))
        db.commit()

    @staticmethod
    def update_transfer_peer(
        tx_id: int,
        account_id: int,
        amount: float,
        tx_date,
        tx_type: str,
        entry_side: str,
        counterparty_acc_uuid: str,
        description: str,
        notes: str,
        reference_number: str,
        audit_log: str,
    ):
        db = get_db()
        db.execute("""
            UPDATE ZBANKTRANSACTION SET
                ZACCOUNT = ?, ZAMOUNT = ?, ZTRANSACTIONDATE = ?,
                ZTRANSACTIONTYPERAW = ?, ZENTRYSIDERAW = ?,
                ZCOUNTERPARTYACCOUNTID = ?,
                ZTXDESCRIPTION = ?, ZNOTES = ?, ZREFERENCENUMBER = ?, ZAUDITLOG = ?
            WHERE Z_PK = ?;
        """, (
            account_id,
            round(float(amount or 0.0), 2),
            _ts(tx_date),
            tx_type,
            entry_side,
            uuid_to_bytes(counterparty_acc_uuid) if counterparty_acc_uuid else None,
            description or '',
            notes or '',
            reference_number or '',
            audit_log or '',
            tx_id,
        ))
        db.commit()

    @staticmethod
    def delete(tx_id: int):
        db = get_db()
        db.execute("DELETE FROM ZBANKTRANSACTION WHERE Z_PK = ?;", (tx_id,))
        db.commit()

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        side = d.get('ZENTRYSIDERAW') or 'Credit'
        amt = float(d.get('ZAMOUNT') or 0.0)
        bname = d.get('bank_name') or ''
        nick = d.get('nickname') or ''
        acc_label = 'Cash in Hand' if d.get('is_cash') else (f"{bname} – {nick}" if bname else '')
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'account_id': d.get('ZACCOUNT'),
            'account_label': acc_label,
            'transaction_date': _dt(d.get('ZTRANSACTIONDATE')),
            'transaction_type': d.get('ZTRANSACTIONTYPERAW') or 'Deposit',
            'entry_side': side,
            'amount': amt,
            'signed_amount': amt if side == 'Credit' else -amt,
            'counterparty_account_uuid': bytes_to_uuid(d.get('ZCOUNTERPARTYACCOUNTID')),
            'transfer_group_uuid': bytes_to_uuid(d.get('ZTRANSFERGROUPID')),
            'linked_fd_uuid': bytes_to_uuid(d.get('ZLINKEDFDID')),
            'linked_fd_name': d.get('ZLINKEDFDNAMESNAPSHOT') or '',
            'linked_expense_uuid': bytes_to_uuid(d.get('ZLINKEDEXPENSEID')),
            'linked_credit_card_uuid': bytes_to_uuid(d.get('ZLINKEDCREDITCARDID')),
            'linked_credit_card_tx_uuid': bytes_to_uuid(d.get('ZLINKEDCREDITCARDTRANSACTIONID')),
            'reference_number': d.get('ZREFERENCENUMBER') or '',
            'description': d.get('ZTXDESCRIPTION') or '',
            'notes': d.get('ZNOTES') or '',
            'idempotency_key': d.get('ZIDEMPOTENCYKEY'),
            'audit_log': d.get('ZAUDITLOG') or '',
            'created_at': _dt(d.get('ZCREATEDAT')),
        }


class FixedDepositRepository:
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("""
            SELECT f.*, a.ZBANKNAMESNAPSHOT as bank_name, a.ZNICKNAME as nickname
            FROM ZFIXEDDEPOSIT f
            LEFT JOIN ZBANKACCOUNT a ON f.ZBANKACCOUNT = a.Z_PK
            ORDER BY f.ZMATURITYDATE ASC;
        """).fetchall()
        return [FixedDepositRepository._map(r) for r in rows]

    @staticmethod
    def get_by_account(acc_id: int):
        return [fd for fd in FixedDepositRepository.get_all() if fd['bank_account_id'] == acc_id]

    @staticmethod
    def get_by_id(fd_id: int):
        db = get_db()
        row = db.execute("""
            SELECT f.*, a.ZBANKNAMESNAPSHOT as bank_name, a.ZNICKNAME as nickname
            FROM ZFIXEDDEPOSIT f
            LEFT JOIN ZBANKACCOUNT a ON f.ZBANKACCOUNT = a.Z_PK
            WHERE f.Z_PK = ?;
        """, (fd_id,)).fetchone()
        return FixedDepositRepository._map(row) if row else None

    @staticmethod
    def get_by_uuid(uid_str: str):
        if not uid_str:
            return None
        db = get_db()
        row = db.execute("""
            SELECT f.*, a.ZBANKNAMESNAPSHOT as bank_name, a.ZNICKNAME as nickname
            FROM ZFIXEDDEPOSIT f
            LEFT JOIN ZBANKACCOUNT a ON f.ZBANKACCOUNT = a.Z_PK
            WHERE f.ZID = ? LIMIT 1;
        """, (uuid_to_bytes(uid_str),)).fetchone()
        return FixedDepositRepository._map(row) if row else None

    @staticmethod
    def create(data: dict) -> tuple:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("FixedDeposit")
        now_ts = _ts(datetime.now(timezone.utc))
        uid_str = str(data.get('uuid') or uuid.uuid4())
        db.execute("""
            INSERT INTO ZFIXEDDEPOSIT (
                Z_PK, Z_ENT, Z_OPT, ZBANKACCOUNT, ZDEDUCTFROMBANKBALANCE,
                ZINSTALLMENTSPAIDCOUNT, ZTENUREDAYS, ZTENUREMONTHS, ZTENUREYEARS,
                ZTOTALINSTALLMENTSCOUNT, ZACTUALINTERESTEARNED, ZACTUALMATURITYAMOUNT,
                ZBANKCONFIRMEDMATURITYAMOUNT, ZBOOKINGDATE, ZCLOSEDAT, ZCREATEDAT,
                ZINTERESTRATE, ZMATURITYDATE, ZMONTHLYINSTALLMENT, ZPREMATUREPENALTYRATE,
                ZPRINCIPALAMOUNT, ZPROJECTEDMATURITYAMOUNT, ZTDSDEDUCTEDTOTAL, ZUPDATEDAT,
                ZCALCULATIONCONVENTIONRAW, ZCOMPOUNDINGFREQUENCYRAW, ZDEPOSITKINDRAW,
                ZFDNAME, ZFDNUMBER, ZINTERESTTYPERAW, ZNOMINEE, ZNOTES,
                ZPAYOUTFREQUENCYRAW, ZSTATUSRAW, ZID, ZPARENTFDID, ZRENEWEDTOFDID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            data.get('bank_account_id'),
            1 if data.get('deduct_from_bank_balance', True) else 0,
            data.get('installments_paid_count'),
            int(data.get('tenure_days') or 0),
            int(data.get('tenure_months') or 0),
            int(data.get('tenure_years') or 0),
            data.get('total_installments_count'),
            data.get('actual_interest_earned'),
            data.get('actual_maturity_amount'),
            data.get('bank_confirmed_maturity_amount'),
            _ts(data.get('booking_date')),
            _ts(data.get('closed_at')),
            now_ts,
            float(data.get('interest_rate') or 0.0),
            _ts(data.get('maturity_date')),
            data.get('monthly_installment'),
            data.get('premature_penalty_rate'),
            float(data.get('principal_amount') or 0.0),
            float(data.get('projected_maturity_amount') or 0.0),
            float(data.get('tds_deducted_total') or 0.0),
            now_ts,
            data.get('calculation_convention') or 'Indian Bank Quarterly Compounding',
            data.get('compounding_frequency') or 'Quarterly',
            data.get('deposit_kind') or 'Fixed Deposit (FD)',
            data.get('fd_name') or 'Fixed Deposit',
            data.get('fd_number') or '',
            data.get('interest_type') or 'Cumulative',
            data.get('nominee') or '',
            data.get('notes') or '',
            data.get('payout_frequency') or 'At Maturity',
            data.get('status') or 'Active',
            uuid_to_bytes(uid_str),
            uuid_to_bytes(data.get('parent_fd_uuid')),
            uuid_to_bytes(data.get('renewed_to_fd_uuid')),
        ))
        db.commit()
        return new_pk, uid_str

    @staticmethod
    def update_fields(fd_id: int, fields: dict):
        db = get_db()
        fields['ZUPDATEDAT'] = _ts(datetime.now(timezone.utc))
        sets = ", ".join([f"{k} = ?" for k in fields.keys()])
        vals = list(fields.values()) + [fd_id]
        db.execute(f"UPDATE ZFIXEDDEPOSIT SET {sets} WHERE Z_PK = ?;", vals)
        db.commit()

    @staticmethod
    def delete(fd_id: int):
        db = get_db()
        db.execute("DELETE FROM ZFDINTERESTTRANSACTION WHERE ZFIXEDDEPOSIT = ?;", (fd_id,))
        db.execute("DELETE FROM ZFDMATURITYINSTRUCTION WHERE ZFIXEDDEPOSIT = ?;", (fd_id,))
        db.execute("DELETE FROM ZFDRENEWALHISTORY WHERE ZSOURCEFD = ?;", (fd_id,))
        db.execute("DELETE FROM ZFIXEDDEPOSIT WHERE Z_PK = ?;", (fd_id,))
        db.commit()

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        bname = d.get('bank_name') or ''
        nick = d.get('nickname') or ''
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'bank_account_id': d.get('ZBANKACCOUNT'),
            'bank_account_label': f"{bname} – {nick}" if bname else 'Unassigned',
            'bank_name': bname,
            'fd_name': d.get('ZFDNAME') or '',
            'fd_number': d.get('ZFDNUMBER') or '',
            'deposit_kind': d.get('ZDEPOSITKINDRAW') or 'Fixed Deposit (FD)',
            'monthly_installment': d.get('ZMONTHLYINSTALLMENT'),
            'total_installments_count': d.get('ZTOTALINSTALLMENTSCOUNT'),
            'installments_paid_count': d.get('ZINSTALLMENTSPAIDCOUNT'),
            'principal_amount': float(d.get('ZPRINCIPALAMOUNT') or 0.0),
            'booking_date': _dt(d.get('ZBOOKINGDATE')),
            'tenure_years': int(d.get('ZTENUREYEARS') or 0),
            'tenure_months': int(d.get('ZTENUREMONTHS') or 0),
            'tenure_days': int(d.get('ZTENUREDAYS') or 0),
            'maturity_date': _dt(d.get('ZMATURITYDATE')),
            'interest_rate': float(d.get('ZINTERESTRATE') or 0.0),
            'interest_type': d.get('ZINTERESTTYPERAW') or 'Cumulative',
            'compounding_frequency': d.get('ZCOMPOUNDINGFREQUENCYRAW') or 'Quarterly',
            'payout_frequency': d.get('ZPAYOUTFREQUENCYRAW') or 'At Maturity',
            'calculation_convention': d.get('ZCALCULATIONCONVENTIONRAW') or 'Indian Bank Quarterly Compounding',
            'projected_maturity_amount': float(d.get('ZPROJECTEDMATURITYAMOUNT') or 0.0),
            'bank_confirmed_maturity_amount': d.get('ZBANKCONFIRMEDMATURITYAMOUNT'),
            'actual_maturity_amount': d.get('ZACTUALMATURITYAMOUNT'),
            'actual_interest_earned': d.get('ZACTUALINTERESTEARNED'),
            'premature_penalty_rate': d.get('ZPREMATUREPENALTYRATE'),
            'tds_deducted_total': float(d.get('ZTDSDEDUCTEDTOTAL') or 0.0),
            'nominee': d.get('ZNOMINEE') or '',
            'notes': d.get('ZNOTES') or '',
            'status': d.get('ZSTATUSRAW') or 'Active',
            'parent_fd_uuid': bytes_to_uuid(d.get('ZPARENTFDID')),
            'renewed_to_fd_uuid': bytes_to_uuid(d.get('ZRENEWEDTOFDID')),
            'deduct_from_bank_balance': bool(d.get('ZDEDUCTFROMBANKBALANCE', 1)),
            'closed_at': _dt(d.get('ZCLOSEDAT')),
            'created_at': _dt(d.get('ZCREATEDAT')),
            'updated_at': _dt(d.get('ZUPDATEDAT')),
        }


class FDInterestRepository:
    @staticmethod
    def get_by_fd(fd_id: int):
        db = get_db()
        rows = db.execute(
            "SELECT * FROM ZFDINTERESTTRANSACTION WHERE ZFIXEDDEPOSIT = ? ORDER BY ZCREDITDATE DESC, ZCREATEDAT DESC;",
            (fd_id,),
        ).fetchall()
        return [FDInterestRepository._map(r) for r in rows]

    @staticmethod
    def get_by_uuid(uid_str: str):
        if not uid_str:
            return None
        db = get_db()
        row = db.execute("SELECT * FROM ZFDINTERESTTRANSACTION WHERE ZID = ? LIMIT 1;", (uuid_to_bytes(uid_str),)).fetchone()
        return FDInterestRepository._map(row) if row else None

    @staticmethod
    def find_by_schedule_key(fd_id: int, schedule_key: str):
        if not schedule_key:
            return None
        db = get_db()
        row = db.execute(
            "SELECT * FROM ZFDINTERESTTRANSACTION WHERE ZFIXEDDEPOSIT = ? AND ZSCHEDULEPERIODKEY = ? LIMIT 1;",
            (fd_id, schedule_key),
        ).fetchone()
        return FDInterestRepository._map(row) if row else None

    @staticmethod
    def create(data: dict) -> tuple:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("FDInterestTransaction")
        now_ts = _ts(datetime.now(timezone.utc))
        uid_str = str(data.get('uuid') or uuid.uuid4())
        db.execute("""
            INSERT INTO ZFDINTERESTTRANSACTION (
                Z_PK, Z_ENT, Z_OPT, ZFIXEDDEPOSIT, ZCREDITEDTOBANKACCOUNT, ZISAUTOGENERATED,
                ZCREATEDAT, ZCREDITDATE, ZGROSSINTEREST, ZNETINTEREST, ZTDSAMOUNT,
                ZFINANCIALYEAR, ZINTERESTKINDRAW, ZNOTES, ZSCHEDULEPERIODKEY,
                ZID, ZLINKEDBANKTRANSACTIONID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            data.get('fd_id'),
            1 if data.get('credited_to_bank_account') else 0,
            1 if data.get('is_auto_generated') else 0,
            now_ts,
            _ts(data.get('credit_date')),
            round(float(data.get('gross_interest') or 0.0), 2),
            round(float(data.get('net_interest') or 0.0), 2),
            round(float(data.get('tds_amount') or 0.0), 2),
            data.get('financial_year') or '',
            data.get('interest_kind') or 'Periodic Payout',
            data.get('notes') or '',
            data.get('schedule_period_key'),
            uuid_to_bytes(uid_str),
            uuid_to_bytes(data.get('linked_bank_tx_uuid')),
        ))
        db.commit()
        return new_pk, uid_str

    @staticmethod
    def update_amounts(tx_id: int, gross: float, tds: float, net: float, credit_date=None, fy: str = None):
        db = get_db()
        db.execute("""
            UPDATE ZFDINTERESTTRANSACTION SET
                ZGROSSINTEREST = ?, ZTDSAMOUNT = ?, ZNETINTEREST = ?,
                ZCREDITDATE = COALESCE(?, ZCREDITDATE),
                ZFINANCIALYEAR = COALESCE(?, ZFINANCIALYEAR)
            WHERE Z_PK = ?;
        """, (round(gross, 2), round(tds, 2), round(net, 2), _ts(credit_date) if credit_date else None, fy, tx_id))
        db.commit()

    @staticmethod
    def delete(tx_id: int):
        db = get_db()
        db.execute("DELETE FROM ZFDINTERESTTRANSACTION WHERE Z_PK = ?;", (tx_id,))
        db.commit()

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'fd_id': d.get('ZFIXEDDEPOSIT'),
            'credit_date': _dt(d.get('ZCREDITDATE')),
            'gross_interest': float(d.get('ZGROSSINTEREST') or 0.0),
            'tds_amount': float(d.get('ZTDSAMOUNT') or 0.0),
            'net_interest': float(d.get('ZNETINTEREST') or 0.0),
            'interest_kind': d.get('ZINTERESTKINDRAW') or 'Periodic Payout',
            'financial_year': d.get('ZFINANCIALYEAR') or '',
            'credited_to_bank_account': bool(d.get('ZCREDITEDTOBANKACCOUNT')),
            'linked_bank_tx_uuid': bytes_to_uuid(d.get('ZLINKEDBANKTRANSACTIONID')),
            'schedule_period_key': d.get('ZSCHEDULEPERIODKEY'),
            'is_auto_generated': bool(d.get('ZISAUTOGENERATED')),
            'notes': d.get('ZNOTES') or '',
        }


class FDMaturityInstructionRepository:
    @staticmethod
    def find_by_idempotency_key(key: str):
        db = get_db()
        row = db.execute("SELECT * FROM ZFDMATURITYINSTRUCTION WHERE ZIDEMPOTENCYKEY = ? LIMIT 1;", (key,)).fetchone()
        return dict(row) if row else None

    @staticmethod
    def get_by_fd(fd_id: int):
        db = get_db()
        rows = db.execute("SELECT * FROM ZFDMATURITYINSTRUCTION WHERE ZFIXEDDEPOSIT = ? ORDER BY ZCREATEDAT DESC;", (fd_id,)).fetchall()
        return [dict(r) for r in rows]

    @staticmethod
    def create(data: dict) -> int:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("FDMaturityInstruction")
        now_ts = _ts(datetime.now(timezone.utc))
        db.execute("""
            INSERT INTO ZFDMATURITYINSTRUCTION (
                Z_PK, Z_ENT, Z_OPT, ZFIXEDDEPOSIT, ZISPREMATURE,
                ZAMOUNTCREDITEDTOBANK, ZAMOUNTREINVESTED, ZCREATEDAT, ZEXECUTIONDATE,
                ZINTERESTAMOUNT, ZPENALTYAPPLIED, ZPRINCIPALAMOUNT, ZTDSAMOUNT, ZTOTALMATURITYAMOUNT,
                ZEXECUTIONSTATUSRAW, ZIDEMPOTENCYKEY, ZINSTRUCTIONTYPERAW, ZNOTES,
                ZID, ZTARGETNEWFDID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            data.get('fd_id'),
            1 if data.get('is_premature') else 0,
            round(float(data.get('amount_credited_to_bank') or 0.0), 2),
            round(float(data.get('amount_reinvested') or 0.0), 2),
            now_ts,
            _ts(data.get('execution_date')),
            round(float(data.get('interest_amount') or 0.0), 2),
            round(float(data.get('penalty_applied') or 0.0), 2),
            round(float(data.get('principal_amount') or 0.0), 2),
            round(float(data.get('tds_amount') or 0.0), 2),
            round(float(data.get('total_maturity_amount') or 0.0), 2),
            data.get('execution_status') or 'Executed',
            data.get('idempotency_key') or '',
            data.get('instruction_type') or 'Close FD',
            data.get('notes') or '',
            uuid_to_bytes(uuid.uuid4()),
            uuid_to_bytes(data.get('target_new_fd_uuid')),
        ))
        db.commit()
        return new_pk


class FDRenewalHistoryRepository:
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("SELECT * FROM ZFDRENEWALHISTORY ORDER BY ZRENEWALDATE ASC;").fetchall()
        return [FDRenewalHistoryRepository._map(r) for r in rows]

    @staticmethod
    def get_by_fd(fd_id: int):
        db = get_db()
        rows = db.execute("SELECT * FROM ZFDRENEWALHISTORY WHERE ZSOURCEFD = ? ORDER BY ZRENEWALDATE DESC;", (fd_id,)).fetchall()
        return [FDRenewalHistoryRepository._map(r) for r in rows]

    @staticmethod
    def create(data: dict) -> int:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("FDRenewalHistory")
        now_ts = _ts(datetime.now(timezone.utc))
        db.execute("""
            INSERT INTO ZFDRENEWALHISTORY (
                Z_PK, Z_ENT, Z_OPT, ZSOURCEFD, ZCREATEDAT,
                ZINTERESTEARNED, ZINTERESTPAIDOUT, ZNEWINTERESTRATE, ZNEWPRINCIPAL, ZPREVIOUSPRINCIPAL,
                ZRENEWALDATE, ZTDSDEDUCTED, ZNEWTENURESUMMARY, ZNOTES, ZRENEWALTYPERAW,
                ZID, ZRENEWEDFDID, ZROOTFDID, ZSOURCEFDID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            data.get('source_fd_pk'),
            now_ts,
            round(float(data.get('interest_earned') or 0.0), 2),
            round(float(data.get('interest_paid_out') or 0.0), 2),
            float(data.get('new_interest_rate') or 0.0),
            round(float(data.get('new_principal') or 0.0), 2),
            round(float(data.get('previous_principal') or 0.0), 2),
            _ts(data.get('renewal_date')),
            round(float(data.get('tds_deducted') or 0.0), 2),
            data.get('new_tenure_summary') or '',
            data.get('notes') or '',
            data.get('renewal_type') or 'Renew Principal Only',
            uuid_to_bytes(uuid.uuid4()),
            uuid_to_bytes(data.get('renewed_fd_uuid')),
            uuid_to_bytes(data.get('root_fd_uuid')),
            uuid_to_bytes(data.get('source_fd_uuid')),
        ))
        db.commit()
        return new_pk

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        return {
            'id': d['Z_PK'],
            'source_fd_pk': d.get('ZSOURCEFD'),
            'source_fd_uuid': bytes_to_uuid(d.get('ZSOURCEFDID')),
            'renewed_fd_uuid': bytes_to_uuid(d.get('ZRENEWEDFDID')),
            'root_fd_uuid': bytes_to_uuid(d.get('ZROOTFDID')),
            'renewal_date': _dt(d.get('ZRENEWALDATE')),
            'renewal_type': d.get('ZRENEWALTYPERAW') or '',
            'previous_principal': float(d.get('ZPREVIOUSPRINCIPAL') or 0.0),
            'interest_earned': float(d.get('ZINTERESTEARNED') or 0.0),
            'interest_paid_out': float(d.get('ZINTERESTPAIDOUT') or 0.0),
            'tds_deducted': float(d.get('ZTDSDEDUCTED') or 0.0),
            'new_principal': float(d.get('ZNEWPRINCIPAL') or 0.0),
            'new_interest_rate': float(d.get('ZNEWINTERESTRATE') or 0.0),
            'new_tenure_summary': d.get('ZNEWTENURESUMMARY') or '',
            'notes': d.get('ZNOTES') or '',
        }


class PassiveIncomeEntryRepository:
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("SELECT * FROM ZPASSIVEINCOMEENTRY ORDER BY ZCREDITDATE DESC, ZCREATEDAT DESC;").fetchall()
        return [PassiveIncomeEntryRepository._map(r) for r in rows]

    @staticmethod
    def get_by_account(acc_id: int):
        db = get_db()
        rows = db.execute("SELECT * FROM ZPASSIVEINCOMEENTRY WHERE ZBANKACCOUNT = ? ORDER BY ZCREDITDATE DESC;", (acc_id,)).fetchall()
        return [PassiveIncomeEntryRepository._map(r) for r in rows]

    @staticmethod
    def find_by_idempotency_key(key: str):
        if not key:
            return None
        db = get_db()
        row = db.execute("SELECT * FROM ZPASSIVEINCOMEENTRY WHERE ZIDEMPOTENCYKEY = ? LIMIT 1;", (key,)).fetchone()
        return PassiveIncomeEntryRepository._map(row) if row else None

    @staticmethod
    def find_by_bank_tx(tx_uuid: str):
        if not tx_uuid:
            return None
        db = get_db()
        row = db.execute("SELECT * FROM ZPASSIVEINCOMEENTRY WHERE ZLINKEDBANKTRANSACTIONID = ? LIMIT 1;", (uuid_to_bytes(tx_uuid),)).fetchone()
        return PassiveIncomeEntryRepository._map(row) if row else None

    @staticmethod
    def find_by_fd_interest(fd_int_uuid: str):
        if not fd_int_uuid:
            return None
        db = get_db()
        row = db.execute("SELECT * FROM ZPASSIVEINCOMEENTRY WHERE ZLINKEDFDINTERESTID = ? LIMIT 1;", (uuid_to_bytes(fd_int_uuid),)).fetchone()
        return PassiveIncomeEntryRepository._map(row) if row else None

    @staticmethod
    def create(data: dict) -> int:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("PassiveIncomeEntry")
        now_ts = _ts(datetime.now(timezone.utc))
        db.execute("""
            INSERT INTO ZPASSIVEINCOMEENTRY (
                Z_PK, Z_ENT, Z_OPT, ZBANKACCOUNT, ZCREATEDAT, ZCREDITDATE,
                ZGROSSAMOUNT, ZNETAMOUNT, ZTDSAMOUNT, ZBANKNAME, ZFINANCIALYEAR,
                ZIDEMPOTENCYKEY, ZINCOMESOURCERAW, ZINCOMETYPERAW, ZLINKEDFDNAMESNAPSHOT,
                ZNOTES, ZID, ZLINKEDBANKTRANSACTIONID, ZLINKEDFDID, ZLINKEDFDINTERESTID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            data.get('bank_account_id'),
            now_ts,
            _ts(data.get('credit_date')),
            round(float(data.get('gross_amount') or 0.0), 2),
            round(float(data.get('net_amount') or 0.0), 2),
            round(float(data.get('tds_amount') or 0.0), 2),
            data.get('bank_name') or '',
            data.get('financial_year') or '',
            data.get('idempotency_key'),
            data.get('income_source') or 'Bank Interest Income',
            data.get('income_type') or 'Savings Interest',
            data.get('linked_fd_name_snapshot'),
            data.get('notes') or '',
            uuid_to_bytes(uuid.uuid4()),
            uuid_to_bytes(data.get('linked_bank_tx_uuid')),
            uuid_to_bytes(data.get('linked_fd_uuid')),
            uuid_to_bytes(data.get('linked_fd_interest_uuid')),
        ))
        db.commit()
        return new_pk

    @staticmethod
    def update_amounts(entry_id: int, gross: float, tds: float, net: float, credit_date=None, fy: str = None):
        db = get_db()
        db.execute("""
            UPDATE ZPASSIVEINCOMEENTRY SET
                ZGROSSAMOUNT = ?, ZTDSAMOUNT = ?, ZNETAMOUNT = ?,
                ZCREDITDATE = COALESCE(?, ZCREDITDATE),
                ZFINANCIALYEAR = COALESCE(?, ZFINANCIALYEAR)
            WHERE Z_PK = ?;
        """, (round(gross, 2), round(tds, 2), round(net, 2), _ts(credit_date) if credit_date else None, fy, entry_id))
        db.commit()

    @staticmethod
    def delete(entry_id: int):
        db = get_db()
        db.execute("DELETE FROM ZPASSIVEINCOMEENTRY WHERE Z_PK = ?;", (entry_id,))
        db.commit()

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'bank_account_id': d.get('ZBANKACCOUNT'),
            'income_source': d.get('ZINCOMESOURCERAW') or 'Bank Interest Income',
            'income_type': d.get('ZINCOMETYPERAW') or 'Savings Interest',
            'bank_name': d.get('ZBANKNAME') or '',
            'linked_fd_uuid': bytes_to_uuid(d.get('ZLINKEDFDID')),
            'linked_fd_name': d.get('ZLINKEDFDNAMESNAPSHOT') or '',
            'linked_bank_tx_uuid': bytes_to_uuid(d.get('ZLINKEDBANKTRANSACTIONID')),
            'linked_fd_interest_uuid': bytes_to_uuid(d.get('ZLINKEDFDINTERESTID')),
            'gross_amount': float(d.get('ZGROSSAMOUNT') or 0.0),
            'tds_amount': float(d.get('ZTDSAMOUNT') or 0.0),
            'net_amount': float(d.get('ZNETAMOUNT') or 0.0),
            'credit_date': _dt(d.get('ZCREDITDATE')),
            'financial_year': d.get('ZFINANCIALYEAR') or '',
            'idempotency_key': d.get('ZIDEMPOTENCYKEY'),
            'notes': d.get('ZNOTES') or '',
        }


class CreditCardRepository:
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("""
            SELECT c.*, a.ZBANKNAMESNAPSHOT as bank_name, a.ZNICKNAME as nickname
            FROM ZCREDITCARD c
            LEFT JOIN ZBANKACCOUNT a ON c.ZBANKACCOUNT = a.Z_PK
            ORDER BY c.ZCARDNAME ASC;
        """).fetchall()
        return [CreditCardRepository._map(r) for r in rows]

    @staticmethod
    def get_by_id(card_id: int):
        db = get_db()
        row = db.execute("""
            SELECT c.*, a.ZBANKNAMESNAPSHOT as bank_name, a.ZNICKNAME as nickname
            FROM ZCREDITCARD c
            LEFT JOIN ZBANKACCOUNT a ON c.ZBANKACCOUNT = a.Z_PK
            WHERE c.Z_PK = ?;
        """, (card_id,)).fetchone()
        return CreditCardRepository._map(row) if row else None

    @staticmethod
    def get_by_uuid(uid_str: str):
        if not uid_str:
            return None
        db = get_db()
        row = db.execute("""
            SELECT c.*, a.ZBANKNAMESNAPSHOT as bank_name, a.ZNICKNAME as nickname
            FROM ZCREDITCARD c
            LEFT JOIN ZBANKACCOUNT a ON c.ZBANKACCOUNT = a.Z_PK
            WHERE c.ZID = ? LIMIT 1;
        """, (uuid_to_bytes(uid_str),)).fetchone()
        return CreditCardRepository._map(row) if row else None

    @staticmethod
    def get_by_account(acc_id: int):
        return [c for c in CreditCardRepository.get_all() if c['bank_account_id'] == acc_id]

    @staticmethod
    def create(data: dict) -> tuple:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("CreditCard")
        now_ts = _ts(datetime.now(timezone.utc))
        uid_str = str(data.get('uuid') or uuid.uuid4())
        billing_day = max(1, min(int(data.get('billing_cycle_day') or 15), 28))
        due_day = max(1, min(int(data.get('payment_due_day') or 5), 28))
        open_dt = data.get('opening_date') or datetime.now(timezone.utc)

        db.execute("""
            INSERT INTO ZCREDITCARD (
                Z_PK, Z_ENT, Z_OPT, ZBANKACCOUNT, ZBILLINGCYCLEDAY, ZPAYMENTDUEDAY,
                ZCREATEDAT, ZCREDITLIMIT, ZOPENINGDATE, ZOPENINGOUTSTANDING, ZUPDATEDAT,
                ZCARDNAME, ZLASTFOURDIGITS, ZNOTES, ZSTATUSRAW, ZID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            data.get('bank_account_id'),
            billing_day,
            due_day,
            now_ts,
            round(float(data.get('credit_limit') or 0.0), 2),
            _ts(open_dt),
            round(float(data.get('opening_outstanding') or 0.0), 2),
            now_ts,
            (data.get('card_name') or 'Credit Card').strip(),
            (data.get('last_four_digits') or '').strip(),
            data.get('notes') or '',
            data.get('status') or 'Active',
            uuid_to_bytes(uid_str),
        ))
        db.commit()
        return new_pk, uid_str

    @staticmethod
    def update(card_id: int, data: dict):
        db = get_db()
        now_ts = _ts(datetime.now(timezone.utc))
        billing_day = max(1, min(int(data.get('billing_cycle_day') or 15), 28))
        due_day = max(1, min(int(data.get('payment_due_day') or 5), 28))
        db.execute("""
            UPDATE ZCREDITCARD SET
                ZBANKACCOUNT = ?, ZBILLINGCYCLEDAY = ?, ZPAYMENTDUEDAY = ?,
                ZCREDITLIMIT = ?, ZOPENINGOUTSTANDING = ?, ZUPDATEDAT = ?,
                ZCARDNAME = ?, ZLASTFOURDIGITS = ?, ZNOTES = ?, ZSTATUSRAW = ?
            WHERE Z_PK = ?;
        """, (
            data.get('bank_account_id'),
            billing_day,
            due_day,
            round(float(data.get('credit_limit') or 0.0), 2),
            round(float(data.get('opening_outstanding') or 0.0), 2),
            now_ts,
            (data.get('card_name') or 'Credit Card').strip(),
            (data.get('last_four_digits') or '').strip(),
            data.get('notes') or '',
            data.get('status') or 'Active',
            card_id,
        ))
        db.commit()

    @staticmethod
    def delete(card_id: int):
        db = get_db()
        db.execute("DELETE FROM ZCREDITCARDTRANSACTION WHERE ZCREDITCARD = ?;", (card_id,))
        db.execute("DELETE FROM ZCREDITCARD WHERE Z_PK = ?;", (card_id,))
        db.commit()

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        last4 = (d.get('ZLASTFOURDIGITS') or '').strip()
        bname = d.get('bank_name') or ''
        nick = d.get('nickname') or ''
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'bank_account_id': d.get('ZBANKACCOUNT'),
            'bank_account_label': f"{bname} – {nick}" if bname else 'Unlinked',
            'card_name': d.get('ZCARDNAME') or '',
            'last_four_digits': last4,
            'display_name': f"{d.get('ZCARDNAME') or ''} •••• {last4}" if last4 else (d.get('ZCARDNAME') or ''),
            'credit_limit': float(d.get('ZCREDITLIMIT') or 0.0),
            'opening_outstanding': float(d.get('ZOPENINGOUTSTANDING') or 0.0),
            'opening_date': _dt(d.get('ZOPENINGDATE')),
            'billing_cycle_day': int(d.get('ZBILLINGCYCLEDAY') or 15),
            'payment_due_day': int(d.get('ZPAYMENTDUEDAY') or 5),
            'status': d.get('ZSTATUSRAW') or 'Active',
            'notes': d.get('ZNOTES') or '',
            'created_at': _dt(d.get('ZCREATEDAT')),
            'updated_at': _dt(d.get('ZUPDATEDAT')),
        }


class CreditCardTransactionRepository:
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("SELECT * FROM ZCREDITCARDTRANSACTION ORDER BY ZTRANSACTIONDATE DESC, ZCREATEDAT DESC;").fetchall()
        return [CreditCardTransactionRepository._map(r) for r in rows]

    @staticmethod
    def get_by_id(tx_id: int):
        db = get_db()
        row = db.execute("SELECT * FROM ZCREDITCARDTRANSACTION WHERE Z_PK = ?;", (tx_id,)).fetchone()
        return CreditCardTransactionRepository._map(row) if row else None

    @staticmethod
    def get_by_card(card_id: int):
        db = get_db()
        rows = db.execute("SELECT * FROM ZCREDITCARDTRANSACTION WHERE ZCREDITCARD = ? ORDER BY ZTRANSACTIONDATE DESC, ZCREATEDAT DESC;", (card_id,)).fetchall()
        return [CreditCardTransactionRepository._map(r) for r in rows]

    @staticmethod
    def get_by_uuid(uid_str: str):
        if not uid_str:
            return None
        db = get_db()
        row = db.execute("SELECT * FROM ZCREDITCARDTRANSACTION WHERE ZID = ? LIMIT 1;", (uuid_to_bytes(uid_str),)).fetchone()
        return CreditCardTransactionRepository._map(row) if row else None

    @staticmethod
    def create(data: dict) -> tuple:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("CreditCardTransaction")
        now_ts = _ts(datetime.now(timezone.utc))
        uid_str = str(data.get('uuid') or uuid.uuid4())
        db.execute("""
            INSERT INTO ZCREDITCARDTRANSACTION (
                Z_PK, Z_ENT, Z_OPT, ZCREDITCARD, ZISMARKEDASEXPENSE, ZAMOUNT,
                ZCREATEDAT, ZTRANSACTIONDATE, ZMERCHANT, ZNOTES, ZREFERENCENUMBER,
                ZTRANSACTIONTYPERAW, ZTXDESCRIPTION, ZID, ZLINKEDBANKACCOUNTID,
                ZLINKEDBANKTRANSACTIONID, ZLINKEDEXPENSEID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            data.get('credit_card_id'),
            1 if data.get('is_marked_as_expense') else 0,
            round(float(data.get('amount') or 0.0), 2),
            now_ts,
            _ts(data.get('transaction_date')),
            data.get('merchant') or '',
            data.get('notes') or '',
            data.get('reference_number') or '',
            data.get('transaction_type') or 'Purchase',
            data.get('description') or '',
            uuid_to_bytes(uid_str),
            uuid_to_bytes(data.get('linked_bank_account_uuid')),
            uuid_to_bytes(data.get('linked_bank_tx_uuid')),
            uuid_to_bytes(data.get('linked_expense_uuid')),
        ))
        db.commit()
        return new_pk, uid_str

    @staticmethod
    def update(tx_id: int, data: dict):
        db = get_db()
        db.execute("""
            UPDATE ZCREDITCARDTRANSACTION SET
                ZAMOUNT = ?, ZTRANSACTIONDATE = ?, ZTXDESCRIPTION = ?,
                ZMERCHANT = ?, ZNOTES = ?, ZREFERENCENUMBER = ?,
                ZISMARKEDASEXPENSE = ?
            WHERE Z_PK = ?;
        """, (
            round(float(data.get('amount') or 0.0), 2),
            _ts(data.get('transaction_date')),
            data.get('description') or '',
            data.get('merchant') or '',
            data.get('notes') or '',
            data.get('reference_number') or '',
            1 if data.get('is_marked_as_expense') else 0,
            tx_id,
        ))
        db.commit()

    @staticmethod
    def delete(tx_id: int):
        db = get_db()
        db.execute("DELETE FROM ZCREDITCARDTRANSACTION WHERE Z_PK = ?;", (tx_id,))
        db.commit()

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        ttype = d.get('ZTRANSACTIONTYPERAW') or 'Purchase'
        amt = float(d.get('ZAMOUNT') or 0.0)
        sign = -1.0 if ttype in ('Bill Payment', 'Refund / Cashback') else 1.0
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'credit_card_id': d.get('ZCREDITCARD'),
            'transaction_date': _dt(d.get('ZTRANSACTIONDATE')),
            'transaction_type': ttype,
            'amount': amt,
            'signed_amount': amt * sign,
            'merchant': d.get('ZMERCHANT') or '',
            'description': d.get('ZTXDESCRIPTION') or '',
            'is_marked_as_expense': bool(d.get('ZISMARKEDASEXPENSE')),
            'linked_expense_uuid': bytes_to_uuid(d.get('ZLINKEDEXPENSEID')),
            'linked_bank_account_uuid': bytes_to_uuid(d.get('ZLINKEDBANKACCOUNTID')),
            'linked_bank_tx_uuid': bytes_to_uuid(d.get('ZLINKEDBANKTRANSACTIONID')),
            'reference_number': d.get('ZREFERENCENUMBER') or '',
            'notes': d.get('ZNOTES') or '',
        }


class ExpenseCategoryRepository:
    @staticmethod
    def seed_defaults_if_empty():
        db = get_db()
        cnt = db.execute("SELECT COUNT(*) FROM ZEXPENSECATEGORY;").fetchone()[0]
        if cnt == 0:
            for name, icon, color in DEFAULT_EXPENSE_CATEGORIES:
                ExpenseCategoryRepository.create({'name': name, 'icon_name': icon, 'color_hex': color})

    @staticmethod
    def get_all(include_archived: bool = False):
        ExpenseCategoryRepository.seed_defaults_if_empty()
        db = get_db()
        rows = db.execute("SELECT * FROM ZEXPENSECATEGORY ORDER BY ZNAME ASC;").fetchall()
        items = [ExpenseCategoryRepository._map(r) for r in rows]
        if not include_archived:
            items = [x for x in items if not x['is_archived']]
        return items

    @staticmethod
    def get_by_id(cat_id: int):
        db = get_db()
        row = db.execute("SELECT * FROM ZEXPENSECATEGORY WHERE Z_PK = ?;", (cat_id,)).fetchone()
        return ExpenseCategoryRepository._map(row) if row else None

    @staticmethod
    def create(data: dict) -> int:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("ExpenseCategory")
        now_ts = _ts(datetime.now(timezone.utc))
        budget = data.get('monthly_budget')
        db.execute("""
            INSERT INTO ZEXPENSECATEGORY (
                Z_PK, Z_ENT, Z_OPT, ZISARCHIVED, ZCOLORHEX, ZCREATEDAT,
                ZICONNAME, ZMONTHLYBUDGET, ZNAME, ZNOTES, ZID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            1 if data.get('is_archived') else 0,
            data.get('color_hex') or '#8E8E93',
            now_ts,
            data.get('icon_name') or 'tag.fill',
            float(budget) if budget not in (None, '') else None,
            (data.get('name') or 'Expense').strip(),
            data.get('notes') or '',
            uuid_to_bytes(uuid.uuid4()),
        ))
        db.commit()
        return new_pk

    @staticmethod
    def update(cat_id: int, data: dict):
        db = get_db()
        budget = data.get('monthly_budget')
        db.execute("""
            UPDATE ZEXPENSECATEGORY SET
                ZNAME = ?, ZICONNAME = ?, ZCOLORHEX = ?, ZMONTHLYBUDGET = ?, ZISARCHIVED = ?, ZNOTES = ?
            WHERE Z_PK = ?;
        """, (
            (data.get('name') or 'Expense').strip(),
            data.get('icon_name') or 'tag.fill',
            data.get('color_hex') or '#8E8E93',
            float(budget) if budget not in (None, '') else None,
            1 if data.get('is_archived') else 0,
            data.get('notes') or '',
            cat_id,
        ))
        db.commit()

    @staticmethod
    def delete(cat_id: int):
        db = get_db()
        db.execute("UPDATE ZEXPENSEENTRY SET ZEXPENSECATEGORY = NULL WHERE ZEXPENSECATEGORY = ?;", (cat_id,))
        db.execute("DELETE FROM ZEXPENSECATEGORY WHERE Z_PK = ?;", (cat_id,))
        db.commit()

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        icon_name = d.get('ZICONNAME') or 'tag.fill'
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'name': d.get('ZNAME') or '',
            'icon_name': icon_name,
            'fa_icon': EXPENSE_ICON_MAP.get(icon_name, 'fa-solid fa-tag'),
            'color_hex': _norm_hex(d.get('ZCOLORHEX')),
            'color_raw': (d.get('ZCOLORHEX') or '#8E8E93').lstrip('#'),
            'monthly_budget': d.get('ZMONTHLYBUDGET'),
            'is_archived': bool(d.get('ZISARCHIVED')),
            'notes': d.get('ZNOTES') or '',
        }


class ExpenseEntryRepository:
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("""
            SELECT e.*, c.ZNAME as cat_name, c.ZCOLORHEX as cat_color, c.ZICONNAME as cat_icon
            FROM ZEXPENSEENTRY e
            LEFT JOIN ZEXPENSECATEGORY c ON e.ZEXPENSECATEGORY = c.Z_PK
            ORDER BY e.ZEXPENSEDATE DESC, e.ZCREATEDAT DESC;
        """).fetchall()
        return [ExpenseEntryRepository._map(r) for r in rows]

    @staticmethod
    def get_by_id(exp_id: int):
        db = get_db()
        row = db.execute("""
            SELECT e.*, c.ZNAME as cat_name, c.ZCOLORHEX as cat_color, c.ZICONNAME as cat_icon
            FROM ZEXPENSEENTRY e
            LEFT JOIN ZEXPENSECATEGORY c ON e.ZEXPENSECATEGORY = c.Z_PK
            WHERE e.Z_PK = ?;
        """, (exp_id,)).fetchone()
        return ExpenseEntryRepository._map(row) if row else None

    @staticmethod
    def find_by_credit_card_tx(cc_tx_uuid: str):
        if not cc_tx_uuid:
            return None
        db = get_db()
        row = db.execute("""
            SELECT e.*, c.ZNAME as cat_name, c.ZCOLORHEX as cat_color, c.ZICONNAME as cat_icon
            FROM ZEXPENSEENTRY e
            LEFT JOIN ZEXPENSECATEGORY c ON e.ZEXPENSECATEGORY = c.Z_PK
            WHERE e.ZLINKEDCREDITCARDTRANSACTIONID = ? LIMIT 1;
        """, (uuid_to_bytes(cc_tx_uuid),)).fetchone()
        return ExpenseEntryRepository._map(row) if row else None

    @staticmethod
    def get_by_uuid(uid_str: str):
        if not uid_str:
            return None
        db = get_db()
        row = db.execute("""
            SELECT e.*, c.ZNAME as cat_name, c.ZCOLORHEX as cat_color, c.ZICONNAME as cat_icon
            FROM ZEXPENSEENTRY e
            LEFT JOIN ZEXPENSECATEGORY c ON e.ZEXPENSECATEGORY = c.Z_PK
            WHERE e.ZID = ? LIMIT 1;
        """, (uuid_to_bytes(uid_str),)).fetchone()
        return ExpenseEntryRepository._map(row) if row else None

    @staticmethod
    def create(data: dict) -> tuple:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("ExpenseEntry")
        now_ts = _ts(datetime.now(timezone.utc))
        uid_str = str(data.get('uuid') or uuid.uuid4())
        db.execute("""
            INSERT INTO ZEXPENSEENTRY (
                Z_PK, Z_ENT, Z_OPT, ZEXPENSECATEGORY, ZAMOUNT, ZCREATEDAT, ZEXPENSEDATE,
                ZMERCHANT, ZNOTES, ZPAYMENTSOURCERAW, ZSOURCELABELSNAPSHOT, ZTITLE, ZID,
                ZLINKEDBANKACCOUNTID, ZLINKEDBANKTRANSACTIONID, ZLINKEDCREDITCARDID, ZLINKEDCREDITCARDTRANSACTIONID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk, ent_id,
            data.get('expense_category_id'),
            round(float(data.get('amount') or 0.0), 2),
            now_ts,
            _ts(data.get('expense_date')),
            data.get('merchant') or '',
            data.get('notes') or '',
            data.get('payment_source') or 'Bank Account',
            data.get('source_label') or '',
            data.get('title') or 'Expense',
            uuid_to_bytes(uid_str),
            uuid_to_bytes(data.get('linked_bank_account_uuid')),
            uuid_to_bytes(data.get('linked_bank_tx_uuid')),
            uuid_to_bytes(data.get('linked_credit_card_uuid')),
            uuid_to_bytes(data.get('linked_credit_card_tx_uuid')),
        ))
        db.commit()
        return new_pk, uid_str

    @staticmethod
    def update(exp_id: int, data: dict):
        db = get_db()
        db.execute("""
            UPDATE ZEXPENSEENTRY SET
                ZEXPENSECATEGORY = COALESCE(?, ZEXPENSECATEGORY),
                ZAMOUNT = ?,
                ZEXPENSEDATE = COALESCE(?, ZEXPENSEDATE),
                ZTITLE = ?,
                ZMERCHANT = ?,
                ZNOTES = ?
            WHERE Z_PK = ?;
        """, (
            data.get('expense_category_id'),
            round(float(data.get('amount') or 0.0), 2),
            _ts(data.get('expense_date')) if data.get('expense_date') else None,
            data.get('title') or 'Expense',
            data.get('merchant') or '',
            data.get('notes') or '',
            exp_id,
        ))
        db.commit()

    @staticmethod
    def delete(exp_id: int):
        db = get_db()
        db.execute("DELETE FROM ZEXPENSEENTRY WHERE Z_PK = ?;", (exp_id,))
        db.commit()

    @staticmethod
    def _map(r):
        if not r:
            return None
        d = dict(r)
        icon_name = d.get('cat_icon') or 'tag.fill'
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'expense_category_id': d.get('ZEXPENSECATEGORY'),
            'category_name': d.get('cat_name') or 'Uncategorized',
            'category_color': _norm_hex(d.get('cat_color')),
            'category_fa_icon': EXPENSE_ICON_MAP.get(icon_name, 'fa-solid fa-tag'),
            'title': d.get('ZTITLE') or '',
            'amount': float(d.get('ZAMOUNT') or 0.0),
            'expense_date': _dt(d.get('ZEXPENSEDATE')),
            'payment_source': d.get('ZPAYMENTSOURCERAW') or 'Bank Account',
            'source_label': d.get('ZSOURCELABELSNAPSHOT') or '',
            'linked_bank_account_uuid': bytes_to_uuid(d.get('ZLINKEDBANKACCOUNTID')),
            'linked_bank_tx_uuid': bytes_to_uuid(d.get('ZLINKEDBANKTRANSACTIONID')),
            'linked_credit_card_uuid': bytes_to_uuid(d.get('ZLINKEDCREDITCARDID')),
            'linked_credit_card_tx_uuid': bytes_to_uuid(d.get('ZLINKEDCREDITCARDTRANSACTIONID')),
            'merchant': d.get('ZMERCHANT') or '',
            'notes': d.get('ZNOTES') or '',
        }
