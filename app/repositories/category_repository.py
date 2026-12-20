from app.db import get_db, get_next_pk, get_entity_and_next_pk
from app.utils.date_utils import core_data_timestamp_to_datetime, datetime_to_core_data_timestamp
from app.services.transaction_type_registry import TransactionTypeRegistry


class CategoryRepository:
    EMPTY_PASSIVE_TYPES_SENTINEL = "__NONE__"
    KNOWN_DISTINCT_PASSIVE_TYPE_IDS = {
        'DIVIDEND', 'INTEREST', 'INTEREST_PAYOUT', 'SURVIVAL_BENEFIT',
        'BONUS', 'COUPON', 'RENT', 'ROYALTY'
    }

    @staticmethod
    def serialize_passive_types(selected_types) -> str:
        cleaned = sorted({str(p).strip().upper() for p in (selected_types or []) if str(p).strip()})
        return CategoryRepository.EMPTY_PASSIVE_TYPES_SENTINEL if not cleaned else '|||'.join(cleaned)
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("SELECT * FROM ZCATEGORY ORDER BY ZNAME ASC;").fetchall()
        return [CategoryRepository._map_row(r) for r in rows]

    @staticmethod
    def get_by_id(cat_id: int):
        db = get_db()
        row = db.execute("SELECT * FROM ZCATEGORY WHERE Z_PK = ?;", (cat_id,)).fetchone()
        return CategoryRepository._map_row(row) if row else None

    @staticmethod
    def get_subcategories(cat_id: int):
        db = get_db()
        rows = db.execute("SELECT * FROM ZSUBCATEGORY WHERE ZCATEGORY = ? ORDER BY ZNAME ASC;", (cat_id,)).fetchall()
        return [
            {
                'id': r['Z_PK'],
                'category_id': r['ZCATEGORY'],
                'name': r['ZNAME'],
                'target_allocation': float(dict(r).get('ZTARGETALLOCATIONRAW') or 0.0),
            }
            for r in rows
        ]

    @staticmethod
    def create(data: dict) -> int:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("Category")
        last_updated_ts = datetime_to_core_data_timestamp(data['last_updated_date']) if data.get('last_updated_date') else None
        is_bank = bool(data.get('is_bank', False))
        is_equity = False if is_bank else bool(data.get('is_individual_equity', False))
        cmp_cfg = data.get('cmp_config') or {}
        db.execute("""
            INSERT INTO ZCATEGORY (
                Z_PK, Z_ENT, Z_OPT, ZNAME, ZCURRENCYCODE, ZLASTINREXCHANGERATE,
                ZCONVERTTOINR, ZISINDIVIDUALEQUITY, ZISBANK, ZTARGETALLOCATION, ZLTCGTHRESHOLDMONTHS,
                ZPASSIVETRANSACTIONTYPESRAW, ZLASTUPDATEDDATE,
                ZCMPAUTOUPDATEENABLEDRAW, ZCMPPROVIDERNAMERAW, ZCMPBASEURLRAW,
                ZCMPHTTPMETHODRAW, ZCMPHEADERSJSONRAW, ZCMPQUERYPARAMSJSONRAW,
                ZCMPSYMBOLPLACEHOLDERRAW, ZCMPJSONPATHRAW, ZCMPDATEJSONPATHRAW,
                ZCMPCURRENCYJSONPATHRAW, ZCMPDATEFORMATRAW, ZCMPTIMEOUTSECONDSRAW, ZCMPRETRYCOUNTRAW
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk,
            ent_id,
            data.get('name'),
            data.get('currency_code', 'INR'),
            data.get('last_inr_exchange_rate', 1.0),
            1 if data.get('convert_to_inr', True) else 0,
            1 if is_equity else 0,
            1 if is_bank else 0,
            data.get('target_allocation', 0.0),
            data.get('ltcg_threshold_months', 12),
            data.get('passive_transaction_types_raw'),
            last_updated_ts,
            1 if cmp_cfg.get('is_enabled') else 0,
            cmp_cfg.get('provider_name', ''),
            cmp_cfg.get('base_url', ''),
            cmp_cfg.get('http_method', 'GET') or 'GET',
            cmp_cfg.get('headers_json', '{}') or '{}',
            cmp_cfg.get('query_params_json', '{}') or '{}',
            cmp_cfg.get('symbol_placeholder', '{symbol}') or '{symbol}',
            cmp_cfg.get('cmp_json_path', ''),
            cmp_cfg.get('date_json_path', ''),
            cmp_cfg.get('currency_json_path', ''),
            cmp_cfg.get('date_format', ''),
            max(3, min(int(cmp_cfg.get('timeout_seconds', 15) or 15), 60)),
            max(0, min(int(cmp_cfg.get('retry_count', 1) if cmp_cfg.get('retry_count') is not None else 1), 3)),
        ))
        db.commit()
        return new_pk

    @staticmethod
    def update(cat_id: int, data: dict):
        db = get_db()
        last_updated_ts = datetime_to_core_data_timestamp(data['last_updated_date']) if data.get('last_updated_date') else None
        is_bank = bool(data.get('is_bank', False))
        is_equity = False if is_bank else bool(data.get('is_individual_equity', False))
        db.execute("""
            UPDATE ZCATEGORY SET
                ZNAME = ?, ZCURRENCYCODE = ?, ZLASTINREXCHANGERATE = ?,
                ZCONVERTTOINR = ?, ZISINDIVIDUALEQUITY = ?, ZISBANK = ?, ZTARGETALLOCATION = ?,
                ZLTCGTHRESHOLDMONTHS = ?, ZPASSIVETRANSACTIONTYPESRAW = ?, ZLASTUPDATEDDATE = ?
            WHERE Z_PK = ?;
        """, (
            data.get('name'),
            data.get('currency_code', 'INR'),
            data.get('last_inr_exchange_rate', 1.0),
            1 if data.get('convert_to_inr', True) else 0,
            1 if is_equity else 0,
            1 if is_bank else 0,
            data.get('target_allocation', 0.0),
            data.get('ltcg_threshold_months', 12),
            data.get('passive_transaction_types_raw'),
            last_updated_ts,
            cat_id
        ))
        db.commit()

    @staticmethod
    def update_cmp_config(cat_id: int, cfg: dict):
        db = get_db()
        placeholder = (cfg.get('symbol_placeholder') or '{symbol}').strip() or '{symbol}'
        timeout = max(3, min(int(cfg.get('timeout_seconds', 15) or 15), 60))
        retries = max(0, min(int(cfg.get('retry_count', 1) if cfg.get('retry_count') is not None else 1), 3))
        db.execute("""
            UPDATE ZCATEGORY SET
                ZCMPAUTOUPDATEENABLEDRAW = ?,
                ZCMPPROVIDERNAMERAW = ?,
                ZCMPBASEURLRAW = ?,
                ZCMPHTTPMETHODRAW = ?,
                ZCMPHEADERSJSONRAW = ?,
                ZCMPQUERYPARAMSJSONRAW = ?,
                ZCMPSYMBOLPLACEHOLDERRAW = ?,
                ZCMPJSONPATHRAW = ?,
                ZCMPDATEJSONPATHRAW = ?,
                ZCMPCURRENCYJSONPATHRAW = ?,
                ZCMPDATEFORMATRAW = ?,
                ZCMPTIMEOUTSECONDSRAW = ?,
                ZCMPRETRYCOUNTRAW = ?
            WHERE Z_PK = ?;
        """, (
            1 if cfg.get('is_enabled') else 0,
            cfg.get('provider_name', ''),
            cfg.get('base_url', ''),
            (cfg.get('http_method') or 'GET').upper(),
            cfg.get('headers_json', '{}') or '{}',
            cfg.get('query_params_json', '{}') or '{}',
            placeholder,
            cfg.get('cmp_json_path', ''),
            cfg.get('date_json_path', ''),
            cfg.get('currency_json_path', ''),
            cfg.get('date_format', ''),
            timeout,
            retries,
            cat_id
        ))
        db.commit()

    @staticmethod
    def update_last_updated_date(cat_id: int, dt):
        db = get_db()
        last_updated_ts = datetime_to_core_data_timestamp(dt) if dt else None
        db.execute("UPDATE ZCATEGORY SET ZLASTUPDATEDDATE = ? WHERE Z_PK = ?;", (last_updated_ts, cat_id))
        db.commit()

    @staticmethod
    def delete(cat_id: int):
        db = get_db()
        db.execute("DELETE FROM ZSUBCATEGORY WHERE ZCATEGORY = ?;", (cat_id,))
        db.execute("DELETE FROM ZCATEGORY WHERE Z_PK = ?;", (cat_id,))
        db.commit()

    @staticmethod
    def create_subcategory(category_id: int, name: str, target_allocation: float = 0.0) -> int:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("SubCategory")
        db.execute(
            "INSERT INTO ZSUBCATEGORY (Z_PK, Z_ENT, Z_OPT, ZCATEGORY, ZNAME, ZTARGETALLOCATIONRAW) VALUES (?, ?, 1, ?, ?, ?);",
            (new_pk, ent_id, category_id, name, float(target_allocation or 0.0))
        )
        db.commit()
        return new_pk

    @staticmethod
    def update_subcategory_target(subcategory_id: int, target_allocation: float):
        db = get_db()
        db.execute("UPDATE ZSUBCATEGORY SET ZTARGETALLOCATIONRAW = ? WHERE Z_PK = ?;", (float(target_allocation or 0.0), subcategory_id))
        db.commit()

    @staticmethod
    def delete_subcategory(subcategory_id: int):
        db = get_db()
        db.execute("DELETE FROM ZSUBCATEGORY WHERE Z_PK = ?;", (subcategory_id,))
        db.commit()

    @staticmethod
    def allowed_passive_transaction_types(
        cat_id: int,
        cat_name: str = '',
        include_existing_transactions: bool = True,
        holding_types_override: set = None,
        extra_tx_raws_override: list = None,
    ) -> list:
        if holding_types_override is not None:
            holding_types = set(holding_types_override)
        else:
            db = get_db()
            rows = db.execute("SELECT ZHOLDINGTYPERAW FROM ZASSET WHERE ZCATEGORY = ?;", (cat_id,)).fetchall()
            holding_types = set([r['ZHOLDINGTYPERAW'] for r in rows if r['ZHOLDINGTYPERAW']])

        if not holding_types:
            lower_name = (cat_name or '').lower()
            if 'epf' in lower_name or 'provident' in lower_name:
                holding_types.add('epf')
            elif 'lic' in lower_name or 'insurance' in lower_name or 'policy' in lower_name or 'annuity' in lower_name:
                holding_types.add('insuranceAnnuity')
            elif 'fd' in lower_name or 'fixed deposit' in lower_name or 'rd' in lower_name:
                holding_types.add('fixedDeposit')
            elif 'post office' in lower_name or 'ppf' in lower_name or 'nsc' in lower_name:
                holding_types.add('postOffice')
            else:
                holding_types.add('investment')

        result = []
        for h_type in holding_types:
            config = TransactionTypeRegistry.get_config_for_holding_type(h_type)
            for tx_cfg in config['allowed_transactions']:
                raw = tx_cfg['raw_type'].upper()
                if raw in ['BUY', 'SELL', 'DEPOSIT', 'WITHDRAWAL', 'CONTRIBUTION', 'EMPLOYEE_CONTRIBUTION', 'EMPLOYER_CONTRIBUTION', 'MATURITY', 'SURRENDER', 'PREMIUM']:
                    continue
                if tx_cfg.get('affects_profit') or any(k in raw for k in ['DIVIDEND', 'INTEREST', 'BONUS', 'SURVIVAL', 'COUPON', 'RENT', 'ROYALTY']):
                    if not any(r['id'] == raw for r in result):
                        result.append({'id': raw, 'name': tx_cfg['display_name'], 'icon': tx_cfg['icon_name']})

        if include_existing_transactions:
            if extra_tx_raws_override is not None:
                tx_raws = extra_tx_raws_override
            else:
                db = get_db()
                tx_rows = db.execute("""
                    SELECT DISTINCT ZTYPE, ZRAWTYPERAW FROM ZASSETTRANSACTION
                    JOIN ZASSET ON ZASSETTRANSACTION.ZASSET = ZASSET.Z_PK
                    WHERE ZASSET.ZCATEGORY = ?;
                """, (cat_id,)).fetchall()
                tx_raws = [(r['ZRAWTYPERAW'] or r['ZTYPE'] or '').upper() for r in tx_rows]

            for raw in tx_raws:
                if any(k in raw for k in ['EMPLOYER', 'EMPLOYEE', 'BUY', 'SELL', 'CONTRIBUTION', 'DEPOSIT', 'MATURITY', 'PREMIUM']):
                    continue
                if any(k in raw for k in ['DIVIDEND', 'INTEREST', 'BONUS', 'SURVIVAL', 'COUPON', 'RENT', 'ROYALTY']) and not any(res['id'] == raw for res in result):
                    result.append({'id': raw, 'name': raw.title(), 'icon': 'fa-solid fa-tag'})

        if not result:
            result.append({'id': 'DIVIDEND', 'name': 'Dividend Received', 'icon': 'fa-solid fa-gift'})

        return result

    @staticmethod
    def batch_allowed_passive_types(categories: list, include_existing_transactions: bool = True) -> dict:
        """Preload holding types and existing tx types across all categories in 2 queries (avoids N+1)."""
        db = get_db()
        holding_by_cat = {}
        for r in db.execute("SELECT ZCATEGORY, ZHOLDINGTYPERAW FROM ZASSET WHERE ZCATEGORY IS NOT NULL;").fetchall():
            if r['ZHOLDINGTYPERAW']:
                holding_by_cat.setdefault(r['ZCATEGORY'], set()).add(r['ZHOLDINGTYPERAW'])

        tx_raws_by_cat = {}
        if include_existing_transactions:
            for r in db.execute("""
                SELECT DISTINCT a.ZCATEGORY AS cat_id, t.ZTYPE, t.ZRAWTYPERAW
                FROM ZASSETTRANSACTION t
                JOIN ZASSET a ON t.ZASSET = a.Z_PK
                WHERE a.ZCATEGORY IS NOT NULL;
            """).fetchall():
                raw = (r['ZRAWTYPERAW'] or r['ZTYPE'] or '').upper()
                if raw:
                    tx_raws_by_cat.setdefault(r['cat_id'], []).append(raw)

        out = {}
        for cat in categories:
            cid = cat['id']
            out[cid] = CategoryRepository.allowed_passive_transaction_types(
                cid,
                cat['name'],
                include_existing_transactions=include_existing_transactions,
                holding_types_override=holding_by_cat.get(cid, set()),
                extra_tx_raws_override=tx_raws_by_cat.get(cid, []),
            )
        return out

    @staticmethod
    def resolve_passive_types(category: dict, default_allowed_ids: set = None) -> set:
        raw = category.get('passive_transaction_types_raw')
        if raw is None:
            if default_allowed_ids is not None:
                return set(default_allowed_ids)
            return {
                item['id']
                for item in CategoryRepository.allowed_passive_transaction_types(
                    category['id'], category.get('name', ''), include_existing_transactions=False
                )
            }
        trimmed = raw.strip()
        if not trimmed or trimmed == CategoryRepository.EMPTY_PASSIVE_TYPES_SENTINEL:
            return set()
        return {p.strip().upper() for p in trimmed.split('|||') if p.strip()}

    @staticmethod
    def is_passive_transaction_type(category: dict, raw_type: str, precomputed_active: set = None) -> bool:
        clean = (raw_type or '').strip().upper()
        if any(k in clean for k in ('EMPLOYER', 'EMPLOYEE', 'CONTRIBUTION')) or clean in (
            'BUY', 'SELL', 'DEPOSIT', 'WITHDRAWAL', 'MATURITY', 'SURRENDER', 'PREMIUM'
        ):
            return False
        raw_rule = category.get('passive_transaction_types_raw') if category else None
        if raw_rule is None:
            return (
                clean in CategoryRepository.KNOWN_DISTINCT_PASSIVE_TYPE_IDS
                or any(k in clean for k in ('DIVIDEND', 'INTEREST', 'BONUS', 'SURVIVAL', 'COUPON', 'RENT', 'ROYALTY'))
            )
        active = precomputed_active if precomputed_active is not None else CategoryRepository.resolve_passive_types(category)
        if not active:
            return False
        if clean in active:
            return True
        if clean in CategoryRepository.KNOWN_DISTINCT_PASSIVE_TYPE_IDS:
            return False
        return any(r in clean for r in active)

    @staticmethod
    def _map_row(r):
        if not r: return None
        d = dict(r)
        passive_types_raw = d.get('ZPASSIVETRANSACTIONTYPESRAW')
        if passive_types_raw is None:
            passive_types = set()
        else:
            trimmed_pt = passive_types_raw.strip()
            if not trimmed_pt or trimmed_pt == CategoryRepository.EMPTY_PASSIVE_TYPES_SENTINEL:
                passive_types = set()
            else:
                passive_types = {p.strip().upper() for p in trimmed_pt.split('|||') if p.strip()}

        last_updated_date = core_data_timestamp_to_datetime(d.get('ZLASTUPDATEDDATE')) if d.get('ZLASTUPDATEDDATE') is not None else None
        is_bank = bool(d.get('ZISBANK', 0))
        is_equity = False if is_bank else bool(d.get('ZISINDIVIDUALEQUITY', False))

        cmp_config = {
            'is_enabled': bool(d.get('ZCMPAUTOUPDATEENABLEDRAW', 0)),
            'provider_name': d.get('ZCMPPROVIDERNAMERAW') or '',
            'base_url': d.get('ZCMPBASEURLRAW') or '',
            'http_method': d.get('ZCMPHTTPMETHODRAW') or 'GET',
            'headers_json': d.get('ZCMPHEADERSJSONRAW') or '{}',
            'query_params_json': d.get('ZCMPQUERYPARAMSJSONRAW') or '{}',
            'symbol_placeholder': d.get('ZCMPSYMBOLPLACEHOLDERRAW') or '{symbol}',
            'cmp_json_path': d.get('ZCMPJSONPATHRAW') or '',
            'date_json_path': d.get('ZCMPDATEJSONPATHRAW') or '',
            'currency_json_path': d.get('ZCMPCURRENCYJSONPATHRAW') or '',
            'date_format': d.get('ZCMPDATEFORMATRAW') or '',
            'timeout_seconds': max(3, min(int(d.get('ZCMPTIMEOUTSECONDSRAW') or 15), 60)),
            'retry_count': max(0, min(int(d.get('ZCMPRETRYCOUNTRAW') if d.get('ZCMPRETRYCOUNTRAW') is not None else 1), 3)),
        }

        return {
            'id': d['Z_PK'],
            'name': d.get('ZNAME', ''),
            'currency_code': d.get('ZCURRENCYCODE', 'INR'),
            'last_inr_exchange_rate': d.get('ZLASTINREXCHANGERATE', 1.0) or 1.0,
            'convert_to_inr': bool(d.get('ZCONVERTTOINR', True)),
            'is_individual_equity': is_equity,
            'is_bank': is_bank,
            'target_allocation': d.get('ZTARGETALLOCATION', 0.0) or 0.0,
            'ltcg_threshold_months': d.get('ZLTCGTHRESHOLDMONTHS', 12) or 12,
            'passive_transaction_types_raw': passive_types_raw,
            'passive_transaction_types': passive_types,
            'last_updated_date': last_updated_date,
            'cmp_config': cmp_config,
        }
