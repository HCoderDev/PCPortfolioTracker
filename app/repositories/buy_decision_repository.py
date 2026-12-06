import uuid
from datetime import datetime, timezone
from app.db import get_db, get_entity_and_next_pk, uuid_to_bytes, bytes_to_uuid
from app.utils.date_utils import core_data_timestamp_to_datetime, datetime_to_core_data_timestamp


RATING_META = {
    'strongBuy': {'key': 'strongBuy', 'label': 'Strong Buy', 'color': 'emerald', 'icon': 'fa-solid fa-fire'},
    'buy': {'key': 'buy', 'label': 'Buy', 'color': 'green', 'icon': 'fa-solid fa-cart-plus'},
    'accumulate': {'key': 'accumulate', 'label': 'Accumulate', 'color': 'blue', 'icon': 'fa-solid fa-chart-line'},
    'hold': {'key': 'hold', 'label': 'Hold', 'color': 'amber', 'icon': 'fa-solid fa-pause'},
    'avoidSell': {'key': 'avoidSell', 'label': 'Avoid / Sell', 'color': 'rose', 'icon': 'fa-solid fa-triangle-exclamation'},
}

CURRENCY_SYMBOLS = {
    'INR': '₹',
    'USD': '$',
    'EUR': '€',
    'GBP': '£',
    'JPY': '¥',
}


def evaluate_rating(cmp_price: float, strong_buy: float, buy: float, accumulate: float, hold: float) -> dict:
    cmp_val = float(cmp_price or 0.0)
    if cmp_val <= 0:
        return RATING_META['hold']
    if strong_buy > 0 and cmp_val <= strong_buy:
        return RATING_META['strongBuy']
    if buy > 0 and cmp_val <= buy:
        return RATING_META['buy']
    if accumulate > 0 and cmp_val <= accumulate:
        return RATING_META['accumulate']
    if hold > 0 and cmp_val <= hold:
        return RATING_META['hold']
    return RATING_META['avoidSell']


class BuyDecisionRepository:
    @staticmethod
    def get_all():
        db = get_db()
        rows = db.execute("""
            SELECT h.*,
                   a.ZNAME as linked_asset_name,
                   a.ZTICKERRAW as linked_asset_ticker,
                   a.ZCURRENTPRICE as linked_asset_price,
                   c.ZCURRENCYCODE as linked_asset_currency
            FROM ZBUYDECISIONHELPER h
            LEFT JOIN ZASSET a ON h.ZASSET = a.Z_PK
            LEFT JOIN ZCATEGORY c ON a.ZCATEGORY = c.Z_PK
            ORDER BY h.ZUPDATEDAT DESC, h.Z_PK DESC;
        """).fetchall()
        return [BuyDecisionRepository._map_row(r) for r in rows]

    @staticmethod
    def get_by_id(helper_id: int):
        db = get_db()
        row = db.execute("""
            SELECT h.*,
                   a.ZNAME as linked_asset_name,
                   a.ZTICKERRAW as linked_asset_ticker,
                   a.ZCURRENTPRICE as linked_asset_price,
                   c.ZCURRENCYCODE as linked_asset_currency
            FROM ZBUYDECISIONHELPER h
            LEFT JOIN ZASSET a ON h.ZASSET = a.Z_PK
            LEFT JOIN ZCATEGORY c ON a.ZCATEGORY = c.Z_PK
            WHERE h.Z_PK = ?;
        """, (helper_id,)).fetchone()
        return BuyDecisionRepository._map_row(row) if row else None

    @staticmethod
    def get_by_asset(asset_id: int):
        db = get_db()
        row = db.execute("""
            SELECT h.*,
                   a.ZNAME as linked_asset_name,
                   a.ZTICKERRAW as linked_asset_ticker,
                   a.ZCURRENTPRICE as linked_asset_price,
                   c.ZCURRENCYCODE as linked_asset_currency
            FROM ZBUYDECISIONHELPER h
            LEFT JOIN ZASSET a ON h.ZASSET = a.Z_PK
            LEFT JOIN ZCATEGORY c ON a.ZCATEGORY = c.Z_PK
            WHERE h.ZASSET = ?
            ORDER BY h.ZUPDATEDAT DESC LIMIT 1;
        """, (asset_id,)).fetchone()
        return BuyDecisionRepository._map_row(row) if row else None

    @staticmethod
    def create(data: dict) -> int:
        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("BuyDecisionHelper")
        now_ts = datetime_to_core_data_timestamp(datetime.now(timezone.utc))
        uid = uuid_to_bytes(uuid.uuid4())
        asset_id = data.get('asset_id') or None
        hold_price = float(data.get('hold_price') or 0.0)
        avoid_raw = data.get('avoid_price')
        avoid_price = float(avoid_raw) if (avoid_raw is not None and str(avoid_raw).strip() != '') else (hold_price if hold_price > 0 else 0.0)

        db.execute("""
            INSERT INTO ZBUYDECISIONHELPER (
                Z_PK, Z_ENT, Z_OPT, ZASSET, ZACCUMULATEPRICE, ZAVOIDPRICE, ZBUYPRICE,
                ZCURRENTPRICE, ZHOLDPRICE, ZSTRONGBUYPRICE, ZUPDATEDAT,
                ZCURRENCYCODE, ZNAME, ZNOTES, ZTICKER, ZID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """, (
            new_pk,
            ent_id,
            asset_id,
            float(data.get('accumulate_price') or 0.0),
            avoid_price,
            float(data.get('buy_price') or 0.0),
            float(data.get('current_price') or 0.0),
            hold_price,
            float(data.get('strong_buy_price') or 0.0),
            now_ts,
            (data.get('currency_code') or 'USD').strip().upper(),
            (data.get('name') or '').strip(),
            (data.get('notes') or '').strip(),
            (data.get('ticker') or '').strip().upper(),
            uid,
        ))
        db.commit()
        return new_pk

    @staticmethod
    def update(helper_id: int, data: dict):
        db = get_db()
        now_ts = datetime_to_core_data_timestamp(datetime.now(timezone.utc))
        asset_id = data.get('asset_id') or None
        hold_price = float(data.get('hold_price') or 0.0)
        avoid_raw = data.get('avoid_price')
        avoid_price = float(avoid_raw) if (avoid_raw is not None and str(avoid_raw).strip() != '') else (hold_price if hold_price > 0 else 0.0)

        db.execute("""
            UPDATE ZBUYDECISIONHELPER SET
                ZASSET = ?, ZACCUMULATEPRICE = ?, ZAVOIDPRICE = ?, ZBUYPRICE = ?,
                ZCURRENTPRICE = ?, ZHOLDPRICE = ?, ZSTRONGBUYPRICE = ?, ZUPDATEDAT = ?,
                ZCURRENCYCODE = ?, ZNAME = ?, ZNOTES = ?, ZTICKER = ?
            WHERE Z_PK = ?;
        """, (
            asset_id,
            float(data.get('accumulate_price') or 0.0),
            avoid_price,
            float(data.get('buy_price') or 0.0),
            float(data.get('current_price') or 0.0),
            hold_price,
            float(data.get('strong_buy_price') or 0.0),
            now_ts,
            (data.get('currency_code') or 'USD').strip().upper(),
            (data.get('name') or '').strip(),
            (data.get('notes') or '').strip(),
            (data.get('ticker') or '').strip().upper(),
            helper_id,
        ))
        db.commit()

    @staticmethod
    def delete(helper_id: int):
        db = get_db()
        db.execute("DELETE FROM ZBUYDECISIONHELPER WHERE Z_PK = ?;", (helper_id,))
        db.commit()

    @staticmethod
    def _map_row(r):
        if not r:
            return None
        d = dict(r)
        asset_id = d.get('ZASSET')
        is_linked = asset_id is not None

        standalone_name = (d.get('ZNAME') or '').strip()
        standalone_ticker = (d.get('ZTICKER') or '').strip()
        standalone_price = float(d.get('ZCURRENTPRICE') or 0.0)
        standalone_curr = (d.get('ZCURRENCYCODE') or 'USD').strip() or 'USD'

        active_name = (d.get('linked_asset_name') or standalone_name or 'Unnamed Entry') if is_linked else (standalone_name or 'Unnamed Entry')
        active_ticker = (d.get('linked_asset_ticker') or '') if is_linked else standalone_ticker
        active_price = float(d.get('linked_asset_price') or 0.0) if is_linked else standalone_price
        active_curr = (d.get('linked_asset_currency') or standalone_curr) if is_linked else standalone_curr

        strong_buy = float(d.get('ZSTRONGBUYPRICE') or 0.0)
        buy = float(d.get('ZBUYPRICE') or 0.0)
        accumulate = float(d.get('ZACCUMULATEPRICE') or 0.0)
        hold = float(d.get('ZHOLDPRICE') or 0.0)
        avoid = float(d.get('ZAVOIDPRICE') or 0.0)

        rating = evaluate_rating(active_price, strong_buy, buy, accumulate, hold)

        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')),
            'asset_id': asset_id,
            'is_linked': is_linked,
            'name': standalone_name,
            'ticker': standalone_ticker,
            'current_price': standalone_price,
            'currency_code': standalone_curr,
            'active_name': active_name,
            'active_ticker': active_ticker,
            'active_price': active_price,
            'active_currency_code': active_curr,
            'currency_symbol': CURRENCY_SYMBOLS.get(active_curr.upper(), '$'),
            'strong_buy_price': strong_buy,
            'buy_price': buy,
            'accumulate_price': accumulate,
            'hold_price': hold,
            'avoid_price': avoid,
            'notes': d.get('ZNOTES') or '',
            'updated_at': core_data_timestamp_to_datetime(d.get('ZUPDATEDAT')),
            'rating': rating,
        }
