from datetime import datetime, timezone
from app.db import get_db, get_next_pk, get_entity_and_next_pk
from app.utils.date_utils import core_data_timestamp_to_datetime, datetime_to_core_data_timestamp
from app.utils.formatters import asset_freshness_badge

class AssetRepository:
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("""
            SELECT a.*, c.ZNAME as category_name, c.ZCURRENCYCODE as category_currency,
                   sc.ZNAME as subcategory_name, b.ZNAME as broker_name
            FROM ZASSET a
            LEFT JOIN ZCATEGORY c ON a.ZCATEGORY = c.Z_PK
            LEFT JOIN ZSUBCATEGORY sc ON a.ZSUBCATEGORY = sc.Z_PK
            LEFT JOIN ZBROKER b ON a.ZBROKER = b.Z_PK
            ORDER BY a.ZNAME ASC;
        """).fetchall()
        return [AssetRepository._map_row(r) for r in rows]

    @staticmethod
    def get_by_id(asset_id: int):
        db = get_db()
        row = db.execute("""
            SELECT a.*, c.ZNAME as category_name, c.ZCURRENCYCODE as category_currency,
                   sc.ZNAME as subcategory_name, b.ZNAME as broker_name
            FROM ZASSET a
            LEFT JOIN ZCATEGORY c ON a.ZCATEGORY = c.Z_PK
            LEFT JOIN ZSUBCATEGORY sc ON a.ZSUBCATEGORY = sc.Z_PK
            LEFT JOIN ZBROKER b ON a.ZBROKER = b.Z_PK
            WHERE a.Z_PK = ?;
        """, (asset_id,)).fetchone()
        return AssetRepository._map_row(row) if row else None

    @staticmethod
    def get_by_category(category_id: int):
        db = get_db()
        rows = db.execute("""
            SELECT a.*, c.ZNAME as category_name, c.ZCURRENCYCODE as category_currency,
                   sc.ZNAME as subcategory_name, b.ZNAME as broker_name
            FROM ZASSET a
            LEFT JOIN ZCATEGORY c ON a.ZCATEGORY = c.Z_PK
            LEFT JOIN ZSUBCATEGORY sc ON a.ZSUBCATEGORY = sc.Z_PK
            LEFT JOIN ZBROKER b ON a.ZBROKER = b.Z_PK
            WHERE a.ZCATEGORY = ?
            ORDER BY a.ZNAME ASC;
        """, (category_id,)).fetchall()
        return [AssetRepository._map_row(r) for r in rows]

    @staticmethod
    def create(data: dict) -> int:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("Asset")
        maturity_ts = datetime_to_core_data_timestamp(data.get('maturity_date')) if data.get('maturity_date') else None
        if 'last_updated_date' in data:
            last_upd_ts = datetime_to_core_data_timestamp(data['last_updated_date']) if data['last_updated_date'] else None
        else:
            last_upd_ts = datetime_to_core_data_timestamp(datetime.now(timezone.utc))

        db.execute("""
            INSERT INTO ZASSET (
                Z_PK, Z_ENT, Z_OPT, ZNAME, ZCURRENTPRICE, ZCATEGORY, ZSUBCATEGORY, ZBROKER,
                ZTAXCOUNTRYRAW, ZTAXASSETTYPERAW, ZHOLDINGTYPERAW, ZTICKERRAW, ZALIASESRAW,
                ZISCOMPLETEDRAW, ZINTERESTRATERAW, ZPRINCIPALAMOUNTRAW, ZMATURITYDATERAW,
                ZPAYOUTFREQUENCYRAW, ZPREMIUMAMOUNTRAW, ZPREMIUMTERMYEARSRAW, ZPOLICYNUMBERRAW, ZINSTITUTIONNAMERAW,
                ZTARGETALLOCATIONRAW, ZEXTERNALCMPSYMBOLRAW, ZLASTUPDATEDDATERAW
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk,
            ent_id,
            data.get('name'),
            data.get('current_price', 0.0),
            data.get('category_id'),
            data.get('subcategory_id'),
            data.get('broker_id'),
            data.get('tax_country', 'India'),
            data.get('tax_asset_type', 'equity'),
            data.get('holding_type', 'investment'),
            data.get('ticker', ''),
            data.get('aliases_raw', ''),
            1 if data.get('is_completed') else 0,
            data.get('interest_rate', 0.0),
            data.get('principal_amount', 0.0),
            maturity_ts,
            data.get('payout_frequency', 'cumulative'),
            data.get('premium_amount', 0.0),
            data.get('premium_term_years', 0),
            data.get('policy_number', ''),
            data.get('institution_name', ''),
            float(data.get('target_allocation', 0.0) or 0.0),
            (data.get('external_cmp_symbol') or '').strip(),
            last_upd_ts
        ))
        db.commit()
        return new_pk

    @staticmethod
    def update(asset_id: int, data: dict):
        db = get_db()
        maturity_ts = datetime_to_core_data_timestamp(data.get('maturity_date')) if data.get('maturity_date') else None
        has_upd = 'last_updated_date' in data
        last_upd_ts = (datetime_to_core_data_timestamp(data['last_updated_date']) if data['last_updated_date'] else None) if has_upd else None

        if has_upd:
            db.execute("""
                UPDATE ZASSET SET
                    ZNAME = ?, ZCURRENTPRICE = ?, ZCATEGORY = ?, ZSUBCATEGORY = ?, ZBROKER = ?,
                    ZTAXCOUNTRYRAW = ?, ZTAXASSETTYPERAW = ?, ZHOLDINGTYPERAW = ?, ZTICKERRAW = ?,
                    ZALIASESRAW = ?, ZISCOMPLETEDRAW = ?, ZINTERESTRATERAW = ?, ZPRINCIPALAMOUNTRAW = ?,
                    ZMATURITYDATERAW = ?, ZPAYOUTFREQUENCYRAW = ?, ZPREMIUMAMOUNTRAW = ?,
                    ZPREMIUMTERMYEARSRAW = ?, ZPOLICYNUMBERRAW = ?, ZINSTITUTIONNAMERAW = ?,
                    ZTARGETALLOCATIONRAW = ?, ZEXTERNALCMPSYMBOLRAW = ?, ZLASTUPDATEDDATERAW = ?
                WHERE Z_PK = ?;
            """, (
                data.get('name'),
                data.get('current_price', 0.0),
                data.get('category_id'),
                data.get('subcategory_id'),
                data.get('broker_id'),
                data.get('tax_country', 'India'),
                data.get('tax_asset_type', 'equity'),
                data.get('holding_type', 'investment'),
                data.get('ticker', ''),
                data.get('aliases_raw', ''),
                1 if data.get('is_completed') else 0,
                data.get('interest_rate', 0.0),
                data.get('principal_amount', 0.0),
                maturity_ts,
                data.get('payout_frequency', 'cumulative'),
                data.get('premium_amount', 0.0),
                data.get('premium_term_years', 0),
                data.get('policy_number', ''),
                data.get('institution_name', ''),
                float(data.get('target_allocation', 0.0) or 0.0),
                (data.get('external_cmp_symbol') or '').strip(),
                last_upd_ts,
                asset_id
            ))
        else:
            db.execute("""
                UPDATE ZASSET SET
                    ZNAME = ?, ZCURRENTPRICE = ?, ZCATEGORY = ?, ZSUBCATEGORY = ?, ZBROKER = ?,
                    ZTAXCOUNTRYRAW = ?, ZTAXASSETTYPERAW = ?, ZHOLDINGTYPERAW = ?, ZTICKERRAW = ?,
                    ZALIASESRAW = ?, ZISCOMPLETEDRAW = ?, ZINTERESTRATERAW = ?, ZPRINCIPALAMOUNTRAW = ?,
                    ZMATURITYDATERAW = ?, ZPAYOUTFREQUENCYRAW = ?, ZPREMIUMAMOUNTRAW = ?,
                    ZPREMIUMTERMYEARSRAW = ?, ZPOLICYNUMBERRAW = ?, ZINSTITUTIONNAMERAW = ?,
                    ZTARGETALLOCATIONRAW = ?, ZEXTERNALCMPSYMBOLRAW = ?
                WHERE Z_PK = ?;
            """, (
                data.get('name'),
                data.get('current_price', 0.0),
                data.get('category_id'),
                data.get('subcategory_id'),
                data.get('broker_id'),
                data.get('tax_country', 'India'),
                data.get('tax_asset_type', 'equity'),
                data.get('holding_type', 'investment'),
                data.get('ticker', ''),
                data.get('aliases_raw', ''),
                1 if data.get('is_completed') else 0,
                data.get('interest_rate', 0.0),
                data.get('principal_amount', 0.0),
                maturity_ts,
                data.get('payout_frequency', 'cumulative'),
                data.get('premium_amount', 0.0),
                data.get('premium_term_years', 0),
                data.get('policy_number', ''),
                data.get('institution_name', ''),
                float(data.get('target_allocation', 0.0) or 0.0),
                (data.get('external_cmp_symbol') or '').strip(),
                asset_id
            ))
        db.commit()

    @staticmethod
    def update_last_updated_date(asset_id: int, dt):
        db = get_db()
        ts = datetime_to_core_data_timestamp(dt) if dt else None
        db.execute("UPDATE ZASSET SET ZLASTUPDATEDDATERAW = ? WHERE Z_PK = ?;", (ts, asset_id))
        db.commit()

    @staticmethod
    def update_price(asset_id: int, current_price: float, updated_at=None):
        db = get_db()
        ts = datetime_to_core_data_timestamp(updated_at or datetime.now(timezone.utc))
        db.execute(
            "UPDATE ZASSET SET ZCURRENTPRICE = ?, ZLASTUPDATEDDATERAW = ? WHERE Z_PK = ?;",
            (current_price, ts, asset_id)
        )
        db.commit()

    @staticmethod
    def update_cmp_metadata(asset_id: int, current_price: float, external_cmp_date=None, retrieved_at=None):
        db = get_db()
        eff_now = retrieved_at or datetime.now(timezone.utc)
        ext_ts = datetime_to_core_data_timestamp(external_cmp_date) if external_cmp_date else None
        ret_ts = datetime_to_core_data_timestamp(eff_now)
        if ext_ts is not None:
            db.execute(
                "UPDATE ZASSET SET ZCURRENTPRICE = ?, ZEXTERNALCMPDATERAW = ?, ZCMPLASTRETRIEVEDATRAW = ?, ZLASTUPDATEDDATERAW = ? WHERE Z_PK = ?;",
                (float(current_price), ext_ts, ret_ts, ret_ts, asset_id)
            )
        else:
            db.execute(
                "UPDATE ZASSET SET ZCURRENTPRICE = ?, ZCMPLASTRETRIEVEDATRAW = ?, ZLASTUPDATEDDATERAW = ? WHERE Z_PK = ?;",
                (float(current_price), ret_ts, ret_ts, asset_id)
            )
        db.commit()

    @staticmethod
    def update_target_allocation(asset_id: int, target_allocation: float):
        db = get_db()
        db.execute("UPDATE ZASSET SET ZTARGETALLOCATIONRAW = ? WHERE Z_PK = ?;", (float(target_allocation or 0.0), asset_id))
        db.commit()

    @staticmethod
    def mark_completed(asset_id: int, is_completed: bool = True):
        db = get_db()
        db.execute("UPDATE ZASSET SET ZISCOMPLETEDRAW = ? WHERE Z_PK = ?;", (1 if is_completed else 0, asset_id))
        db.commit()

    @staticmethod
    def delete(asset_id: int):
        db = get_db()
        db.execute("DELETE FROM ZASSETTRANSACTION WHERE ZASSET = ?;", (asset_id,))
        db.execute("DELETE FROM ZASSETNOTE WHERE ZASSET = ?;", (asset_id,))
        db.execute("DELETE FROM ZASSETREMINDER WHERE ZASSET = ?;", (asset_id,))
        db.execute("DELETE FROM ZASSET WHERE Z_PK = ?;", (asset_id,))
        db.commit()

    @staticmethod
    def _map_row(r):
        if not r: return None
        d = dict(r)
        maturity_date = core_data_timestamp_to_datetime(d.get('ZMATURITYDATERAW')) if d.get('ZMATURITYDATERAW') is not None else None
        
        # Parse aliases
        raw_aliases = d.get('ZALIASESRAW') or ''
        aliases = [a.strip() for a in raw_aliases.split('|||') if a.strip()] if raw_aliases else []

        raw_holding = d.get('ZHOLDINGTYPERAW')
        raw_tax = d.get('ZTAXASSETTYPERAW')
        
        category_name = d.get('category_name', '') or ''
        subcategory_name = d.get('subcategory_name', '') or ''
        combined_cat = f"{category_name} {subcategory_name}".lower()

        if raw_holding and str(raw_holding).strip() and str(raw_holding).strip() != 'investment':
            holding_type = str(raw_holding).strip()
        else:
            cat_lower = category_name.lower()
            if 'post office' in cat_lower or 'ppf' in cat_lower or 'nsc' in cat_lower:
                holding_type = 'postOffice'
            elif 'bank' in cat_lower or 'savings' in cat_lower or 'cash' in cat_lower:
                holding_type = 'bankBalance'
            elif 'fixed deposit' in cat_lower or 'fd' in cat_lower or 'rd' in cat_lower:
                holding_type = 'fixedDeposit'
            elif 'lic' in cat_lower or 'insurance' in cat_lower or 'annuity' in cat_lower:
                holding_type = 'insuranceAnnuity'
            elif 'epf' in cat_lower or 'provident' in cat_lower:
                holding_type = 'epf'
            elif raw_holding and str(raw_holding).strip():
                holding_type = str(raw_holding).strip()
            else:
                holding_type = 'investment'

        if raw_tax and str(raw_tax).strip():
            tax_asset_type = str(raw_tax).strip()
        else:
            if holding_type in ['bankAccount', 'bankBalance']:
                tax_asset_type = 'cash'
            elif holding_type in ['fixedDeposit', 'postOffice', 'insuranceAnnuity', 'epf']:
                tax_asset_type = 'debt'
            else:
                tax_asset_type = 'equity'

        ticker = d.get('ZTICKERRAW') or ''
        ext_symbol = (d.get('ZEXTERNALCMPSYMBOLRAW') or '').strip()
        ext_cmp_date = core_data_timestamp_to_datetime(d.get('ZEXTERNALCMPDATERAW')) if d.get('ZEXTERNALCMPDATERAW') is not None else None
        cmp_retrieved_at = core_data_timestamp_to_datetime(d.get('ZCMPLASTRETRIEVEDATRAW')) if d.get('ZCMPLASTRETRIEVEDATRAW') is not None else None
        last_updated_date = core_data_timestamp_to_datetime(d.get('ZLASTUPDATEDDATERAW')) if d.get('ZLASTUPDATEDDATERAW') is not None else None

        return {
            'id': d['Z_PK'],
            'name': d.get('ZNAME', ''),
            'current_price': d.get('ZCURRENTPRICE', 0.0) or 0.0,
            'category_id': d.get('ZCATEGORY'),
            'category_name': category_name,
            'category_currency': d.get('category_currency', 'INR'),
            'subcategory_id': d.get('ZSUBCATEGORY'),
            'subcategory_name': subcategory_name,
            'broker_id': d.get('ZBROKER'),
            'broker_name': (d.get('broker_name') or '').strip(),
            'is_cash_position': holding_type in ('brokerCash', 'bankBalance'),
            'tax_country': d.get('ZTAXCOUNTRYRAW') or ('India' if d.get('category_currency') == 'INR' else 'United States'),
            'tax_asset_type': tax_asset_type,
            'holding_type': holding_type,
            'ticker': ticker,
            'aliases_raw': raw_aliases,
            'aliases': aliases,
            'is_completed': bool(d.get('ZISCOMPLETEDRAW')),
            'interest_rate': d.get('ZINTERESTRATERAW') or 0.0,
            'principal_amount': d.get('ZPRINCIPALAMOUNTRAW') or 0.0,
            'maturity_date': maturity_date,
            'payout_frequency': d.get('ZPAYOUTFREQUENCYRAW') or 'cumulative',
            'premium_amount': d.get('ZPREMIUMAMOUNTRAW') or 0.0,
            'premium_term_years': d.get('ZPREMIUMTERMYEARSRAW') or 0,
            'policy_number': d.get('ZPOLICYNUMBERRAW') or '',
            'institution_name': d.get('ZINSTITUTIONNAMERAW') or '',
            'target_allocation': float(d.get('ZTARGETALLOCATIONRAW') or 0.0),
            'external_cmp_symbol': ext_symbol,
            'effective_cmp_symbol': ext_symbol if ext_symbol else ticker,
            'external_cmp_date': ext_cmp_date,
            'cmp_last_retrieved_at': cmp_retrieved_at,
            'last_updated_date': last_updated_date,
            'last_updated_badge': asset_freshness_badge(last_updated_date),
            'value_analysis_id': d.get('ZVALUEANALYSIS'),
            'dcf_analysis_id': d.get('ZDCFANALYSIS')
        }
