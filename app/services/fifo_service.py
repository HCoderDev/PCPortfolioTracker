from datetime import datetime, timezone
import math

class TaxClassification:
    STCG = "STCG"
    LTCG = "LTCG"
    SLAB = "Slab Rate (Debt)"

class HoldingLot:
    def __init__(self, original_units: float, remaining_units: float, buy_price: float, date: datetime):
        self.original_units = original_units
        self.remaining_units = remaining_units
        self.buy_price = buy_price
        self.date = date

class HoldingLotINR:
    def __init__(self, original_units: float, remaining_units: float, buy_price: float, buy_price_inr: float, date: datetime):
        self.original_units = original_units
        self.remaining_units = remaining_units
        self.buy_price = buy_price
        self.buy_price_inr = buy_price_inr
        self.date = date

class FifoResult:
    def __init__(self, realized_profit_loss: float, lifetime_invested: float, lifetime_retrieved: float, holdings: list):
        self.realized_profit_loss = realized_profit_loss
        self.lifetime_invested = lifetime_invested
        self.lifetime_retrieved = lifetime_retrieved
        self.holdings = holdings

class FifoResultINR:
    def __init__(self, realized_profit_loss: float, lifetime_invested: float, lifetime_retrieved: float, holdings: list):
        self.realized_profit_loss = realized_profit_loss
        self.lifetime_invested = lifetime_invested
        self.lifetime_retrieved = lifetime_retrieved
        self.holdings = holdings

class FifoHoldingLot:
    def __init__(self, purchase_date: datetime, original_units: float, remaining_units: float, buy_price: float, buy_price_inr: float, tax_category: str, tax_rate: float, holding_age_days: int, current_price: float, current_price_inr: float):
        self.purchase_date = purchase_date
        self.original_units = original_units
        self.remaining_units = remaining_units
        self.buy_price = buy_price
        self.buy_price_inr = buy_price_inr
        self.tax_category = tax_category
        self.tax_rate = tax_rate
        self.holding_age_days = holding_age_days
        self.current_price = current_price
        self.current_price_inr = current_price_inr

    @property
    def unrealized_gain(self) -> float:
        return (self.current_price - self.buy_price) * self.remaining_units

    @property
    def unrealized_gain_inr(self) -> float:
        return (self.current_price_inr - self.buy_price_inr) * self.remaining_units

class FifoRealizedTrade:
    def __init__(self, sell_date: datetime, buy_date: datetime, units: float, buy_price: float, buy_price_inr: float, sell_price: float, sell_price_inr: float, tax_category: str, tax_rate: float):
        self.sell_date = sell_date
        self.buy_date = buy_date
        self.units = units
        self.buy_price = buy_price
        self.buy_price_inr = buy_price_inr
        self.sell_price = sell_price
        self.sell_price_inr = sell_price_inr
        self.tax_category = tax_category
        self.tax_rate = tax_rate

    @property
    def realized_gain(self) -> float:
        return (self.sell_price - self.buy_price) * self.units

    @property
    def realized_gain_inr(self) -> float:
        return (self.sell_price_inr - self.buy_price_inr) * self.units

class FifoTaxResult:
    def __init__(self, active_lots: list, realized_trades_current_fy: list):
        self.active_lots = active_lots
        self.realized_trades_current_fy = realized_trades_current_fy

    @property
    def total_unrealized_stcg_gains(self) -> float:
        return sum(max(0, lot.unrealized_gain_inr) for lot in self.active_lots if lot.tax_category == TaxClassification.STCG)

    @property
    def total_unrealized_ltcg_gains(self) -> float:
        return sum(max(0, lot.unrealized_gain_inr) for lot in self.active_lots if lot.tax_category == TaxClassification.LTCG)

    @property
    def total_unrealized_slab_gains(self) -> float:
        return sum(max(0, lot.unrealized_gain_inr) for lot in self.active_lots if lot.tax_category == TaxClassification.SLAB)

    @property
    def total_unrealized_tax(self) -> float:
        stcg_tax = sum(max(0, lot.unrealized_gain_inr * lot.tax_rate) for lot in self.active_lots if lot.tax_category == TaxClassification.STCG)
        ltcg_tax = sum(max(0, lot.unrealized_gain_inr * lot.tax_rate) for lot in self.active_lots if lot.tax_category == TaxClassification.LTCG)
        slab_tax = sum(max(0, lot.unrealized_gain_inr * lot.tax_rate) for lot in self.active_lots if lot.tax_category == TaxClassification.SLAB)
        return stcg_tax + ltcg_tax + slab_tax

    @property
    def total_realized_stcg_gains(self) -> float:
        return sum(t.realized_gain_inr for t in self.realized_trades_current_fy if t.tax_category == TaxClassification.STCG)

    @property
    def total_realized_ltcg_gains(self) -> float:
        return sum(t.realized_gain_inr for t in self.realized_trades_current_fy if t.tax_category == TaxClassification.LTCG)

    @property
    def total_realized_slab_gains(self) -> float:
        return sum(t.realized_gain_inr for t in self.realized_trades_current_fy if t.tax_category == TaxClassification.SLAB)

    @property
    def total_realized_tax(self) -> float:
        stcg_tax = sum(max(0, t.realized_gain_inr * t.tax_rate) for t in self.realized_trades_current_fy if t.tax_category == TaxClassification.STCG)
        ltcg_tax = sum(max(0, t.realized_gain_inr * t.tax_rate) for t in self.realized_trades_current_fy if t.tax_category == TaxClassification.LTCG)
        slab_tax = sum(max(0, t.realized_gain_inr * t.tax_rate) for t in self.realized_trades_current_fy if t.tax_category == TaxClassification.SLAB)
        return stcg_tax + ltcg_tax + slab_tax


class FifoService:
    @staticmethod
    def is_in_current_financial_year(dt: datetime, as_of_date: datetime = None) -> bool:
        """Indian Financial Year starts April 1st."""
        if dt is None: return False
        ref = as_of_date or datetime.now(timezone.utc)
        curr_year = ref.year
        curr_month = ref.month
        fy_start_year = curr_year if curr_month >= 4 else curr_year - 1
        fy_start = datetime(fy_start_year, 4, 1, tzinfo=timezone.utc)
        return dt >= fy_start and dt <= ref

    @staticmethod
    def determine_tax_class(country: str, asset_type: str, buy_date: datetime, valuation_date: datetime, slab_rate: float = 0.30, ltcg_threshold_months: int = None) -> tuple:
        if asset_type == "debt":
            return (TaxClassification.SLAB, slab_rate)

        threshold_months = ltcg_threshold_months if ltcg_threshold_months else (24 if country == "United States" or country == "us" else (12 if asset_type == "equity" else 36))
        days = (valuation_date - buy_date).days
        threshold_days = int(threshold_months * 30.4375)

        if days > threshold_days:
            return (TaxClassification.LTCG, 0.125)
        else:
            return (TaxClassification.STCG, 0.20)

    @staticmethod
    def calculate(transactions: list) -> FifoResult:
        sorted_txs = sorted(transactions, key=lambda x: (x['date'], x.get('created_at', x['date'])))
        buy_lots = []
        realized_pl = 0.0

        lifetime_invested = sum(tx['price_per_unit'] * tx['units'] for tx in transactions if tx['type'] == 'BUY')
        lifetime_retrieved = sum(tx['price_per_unit'] * (tx['units'] if tx['type'] == 'SELL' else 1.0) for tx in transactions if tx['type'] in ['SELL', 'DIVIDEND'])

        for tx in sorted_txs:
            tx_type = tx['type']
            if tx_type == 'BUY':
                buy_lots.append({
                    'original_units': tx['units'],
                    'remaining_units': tx['units'],
                    'buy_price': tx['price_per_unit'],
                    'date': tx['date']
                })
            elif tx_type == 'SELL':
                units_to_sell = tx['units']
                sell_price = tx['price_per_unit']
                for lot in buy_lots:
                    if units_to_sell <= 0: break
                    if lot['remaining_units'] > 0:
                        units_taken = min(units_to_sell, lot['remaining_units'])
                        invested = lot['buy_price'] * units_taken
                        retrieved = sell_price * units_taken
                        realized_pl += (retrieved - invested)
                        lot['remaining_units'] -= units_taken
                        units_to_sell -= units_taken
            elif tx_type == 'DIVIDEND':
                amount = tx['price_per_unit'] if tx.get('units', 0.0) == 0.0 else tx['price_per_unit'] * tx['units']
                realized_pl += amount

        holdings = [HoldingLot(l['original_units'], l['remaining_units'], l['buy_price'], l['date']) for l in buy_lots if l['remaining_units'] > 1e-6]
        return FifoResult(realized_pl, lifetime_invested, lifetime_retrieved, holdings)

    @staticmethod
    def calculate_in_inr(transactions: list, category_exchange_rate: float) -> FifoResultINR:
        sorted_txs = sorted(transactions, key=lambda x: (x['date'], x.get('created_at', x['date'])))
        buy_lots = []
        realized_pl = 0.0

        lifetime_invested = 0.0
        lifetime_retrieved = 0.0

        for tx in transactions:
            rate = tx.get('inr_exchange_rate') if tx.get('inr_exchange_rate') is not None else category_exchange_rate
            amt = tx['price_per_unit'] * (tx['units'] if tx['type'] in ['BUY', 'SELL'] else 1.0)
            if tx['type'] == 'BUY':
                lifetime_invested += (amt * rate)
            elif tx['type'] in ['SELL', 'DIVIDEND']:
                lifetime_retrieved += (amt * rate)

        for tx in sorted_txs:
            tx_rate = tx.get('inr_exchange_rate') if tx.get('inr_exchange_rate') is not None else category_exchange_rate
            tx_type = tx['type']

            if tx_type == 'BUY':
                buy_lots.append({
                    'original_units': tx['units'],
                    'remaining_units': tx['units'],
                    'buy_price': tx['price_per_unit'],
                    'buy_rate': tx_rate,
                    'date': tx['date']
                })
            elif tx_type == 'SELL':
                units_to_sell = tx['units']
                sell_price = tx['price_per_unit']
                for lot in buy_lots:
                    if units_to_sell <= 0: break
                    if lot['remaining_units'] > 0:
                        units_taken = min(units_to_sell, lot['remaining_units'])
                        invested = lot['buy_price'] * units_taken * lot['buy_rate']
                        retrieved = sell_price * units_taken * tx_rate
                        realized_pl += (retrieved - invested)
                        lot['remaining_units'] -= units_taken
                        units_to_sell -= units_taken
            elif tx_type == 'DIVIDEND':
                amount = tx['price_per_unit'] if tx.get('units', 0.0) == 0.0 else tx['price_per_unit'] * tx['units']
                realized_pl += (amount * tx_rate)

        holdings = [HoldingLotINR(l['original_units'], l['remaining_units'], l['buy_price'], l['buy_price'] * l['buy_rate'], l['date']) for l in buy_lots if l['remaining_units'] > 1e-6]
        return FifoResultINR(realized_pl, lifetime_invested, lifetime_retrieved, holdings)

    @staticmethod
    def calculate_tax(asset: dict, transactions: list, category_exchange_rate: float, slab_rate: float = 0.30) -> FifoTaxResult:
        sorted_txs = sorted(transactions, key=lambda x: (x['date'], x.get('created_at', x['date'])))
        custom_months = asset.get('ltcg_threshold_months')
        buy_lots = []
        realized_trades = []

        for tx in sorted_txs:
            tx_rate = tx.get('inr_exchange_rate') if tx.get('inr_exchange_rate') is not None else category_exchange_rate
            tx_type = tx['type']

            if tx_type == 'BUY':
                buy_lots.append({
                    'original_units': tx['units'],
                    'remaining_units': tx['units'],
                    'buy_price': tx['price_per_unit'],
                    'buy_rate': tx_rate,
                    'date': tx['date']
                })
            elif tx_type == 'SELL':
                units_to_sell = tx['units']
                sell_price = tx['price_per_unit']
                for lot in buy_lots:
                    if units_to_sell <= 0: break
                    if lot['remaining_units'] > 0:
                        units_taken = min(units_to_sell, lot['remaining_units'])
                        tax_cat, tax_r = FifoService.determine_tax_class(
                            country=asset.get('tax_country', 'India'),
                            asset_type=asset.get('tax_asset_type', 'equity'),
                            buy_date=lot['date'],
                            valuation_date=tx['date'],
                            slab_rate=slab_rate,
                            ltcg_threshold_months=custom_months
                        )
                        trade = FifoRealizedTrade(
                            sell_date=tx['date'],
                            buy_date=lot['date'],
                            units=units_taken,
                            buy_price=lot['buy_price'],
                            buy_price_inr=lot['buy_price'] * lot['buy_rate'],
                            sell_price=sell_price,
                            sell_price_inr=sell_price * tx_rate,
                            tax_category=tax_cat,
                            tax_rate=tax_r
                        )
                        if FifoService.is_in_current_financial_year(tx['date']):
                            realized_trades.append(trade)

                        lot['remaining_units'] -= units_taken
                        units_to_sell -= units_taken
            elif tx_type == 'DIVIDEND':
                if FifoService.is_in_current_financial_year(tx['date']):
                    div_income = tx['price_per_unit'] if tx.get('units', 0.0) == 0.0 else tx['price_per_unit'] * tx['units']
                    realized_trades.append(FifoRealizedTrade(
                        sell_date=tx['date'], buy_date=tx['date'], units=0.0,
                        buy_price=0.0, buy_price_inr=0.0, sell_price=div_income,
                        sell_price_inr=div_income * tx_rate, tax_category=TaxClassification.SLAB, tax_rate=slab_rate
                    ))

        now_dt = datetime.now(timezone.utc)
        active_lots = []
        if asset.get('holding_type') != 'investment': # Non-unitized asset
            active_lots = []
        else:
            for lot in buy_lots:
                if lot['remaining_units'] > 1e-6:
                    tax_cat, tax_r = FifoService.determine_tax_class(
                        country=asset.get('tax_country', 'India'),
                        asset_type=asset.get('tax_asset_type', 'equity'),
                        buy_date=lot['date'],
                        valuation_date=now_dt,
                        slab_rate=slab_rate,
                        ltcg_threshold_months=custom_months
                    )
                    age_days = (now_dt - lot['date']).days
                    active_lots.append(FifoHoldingLot(
                        purchase_date=lot['date'],
                        original_units=lot['original_units'],
                        remaining_units=lot['remaining_units'],
                        buy_price=lot['buy_price'],
                        buy_price_inr=lot['buy_price'] * lot['buy_rate'],
                        tax_category=tax_cat,
                        tax_rate=tax_r,
                        holding_age_days=age_days,
                        current_price=asset.get('current_price', 0.0),
                        current_price_inr=asset.get('current_price', 0.0) * category_exchange_rate
                    ))

        return FifoTaxResult(active_lots, realized_trades)

    @staticmethod
    def formatted_holding_duration(days: int) -> str:
        days = max(0, int(days or 0))
        if days < 30:
            return f"{days}d"
        if days < 365:
            months = days // 30
            rem_days = days % 30
            return f"{months}mo {rem_days}d" if rem_days > 0 else f"{months}mo"
        years = days // 365
        months = (days % 365) // 30
        return f"{years}yr {months}mo" if months > 0 else f"{years}yr"

    @staticmethod
    def detailed_fifo_breakdown(asset: dict, transactions: list, category_exchange_rate: float = 1.0) -> dict:
        """
        Compute per-transaction FIFO breakdown for MarketAssetDetailView & sale-time tax classification.
        Returns dict keyed by tx['id'] with buy_status, remaining_units, sold_units, matched_buy_lots,
        held_unrealized_pl, sold_realized_pl, sold_holding_duration_text, etc.
        """
        sorted_txs = sorted(transactions, key=lambda x: (x['date'], x.get('created_at') or x['date'], x.get('id', 0)))
        curr_price = float(asset.get('current_price') or 0.0)
        buy_lots = []
        tx_details = {}

        for tx in sorted_txs:
            tx_id = tx.get('id')
            tx_type = tx.get('type', 'BUY').upper()
            tx_rate = tx.get('inr_exchange_rate') if tx.get('inr_exchange_rate') is not None else category_exchange_rate
            if tx_type == 'BUY':
                units = float(tx.get('units') or 0.0)
                price = float(tx.get('price_per_unit') or 0.0)
                lot_entry = {
                    'tx_id': tx_id,
                    'date': tx['date'],
                    'original_units': units,
                    'remaining_units': units,
                    'buy_price': price,
                    'buy_rate': tx_rate,
                    'matched_sales': [],
                    'sold_realized_pl': 0.0,
                    'sold_realized_pl_inr': 0.0,
                }
                buy_lots.append(lot_entry)
                tx_details[tx_id] = {
                    'tx_id': tx_id,
                    'type': 'BUY',
                    'buy_status': 'fullyHeld',
                    'buy_status_label': '100% Held',
                    'original_units': units,
                    'remaining_units': units,
                    'sold_units': 0.0,
                    'held_unrealized_pl': (curr_price - price) * units,
                    'sold_realized_pl': 0.0,
                    'sold_realized_pl_inr': 0.0,
                    'matched_buy_lots': lot_entry['matched_sales'],
                    'sold_holding_duration_text': '',
                }
            elif tx_type == 'SELL':
                units_to_sell = float(tx.get('units') or 0.0)
                sell_price = float(tx.get('price_per_unit') or 0.0)
                matched = []
                sell_realized = 0.0
                sell_realized_inr = 0.0

                for lot in buy_lots:
                    if units_to_sell <= 1e-9:
                        break
                    if lot['remaining_units'] > 1e-9:
                        taken = min(units_to_sell, lot['remaining_units'])
                        gain = (sell_price - lot['buy_price']) * taken
                        gain_inr = (sell_price * tx_rate - lot['buy_price'] * lot['buy_rate']) * taken
                        held_days = max(0, (tx['date'] - lot['date']).days)
                        match_info = {
                            'buy_tx_id': lot['tx_id'],
                            'sell_tx_id': tx_id,
                            'buy_date': lot['date'],
                            'sell_date': tx['date'],
                            'units_taken': taken,
                            'buy_price': lot['buy_price'],
                            'sell_price': sell_price,
                            'realized_gain': gain,
                            'realized_gain_inr': gain_inr,
                            'holding_days': held_days,
                            'holding_duration_text': FifoService.formatted_holding_duration(held_days),
                        }
                        matched.append(match_info)
                        lot['matched_sales'].append(match_info)
                        lot['remaining_units'] -= taken
                        lot['sold_realized_pl'] += gain
                        lot['sold_realized_pl_inr'] += gain_inr
                        sell_realized += gain
                        sell_realized_inr += gain_inr
                        units_to_sell -= taken

                tx_details[tx_id] = {
                    'tx_id': tx_id,
                    'type': 'SELL',
                    'realized_pl': sell_realized,
                    'realized_pl_inr': sell_realized_inr,
                    'matched_buy_lots': matched,
                }

        # Finalize buy statuses after all sales are processed
        for lot in buy_lots:
            det = tx_details.get(lot['tx_id'])
            if not det:
                continue
            rem = max(0.0, lot['remaining_units'])
            orig = lot['original_units']
            sold = max(0.0, orig - rem)
            det['remaining_units'] = rem
            det['sold_units'] = sold
            det['held_unrealized_pl'] = (curr_price - lot['buy_price']) * rem
            det['sold_realized_pl'] = lot['sold_realized_pl']
            det['sold_realized_pl_inr'] = lot['sold_realized_pl_inr']

            if rem <= 1e-6:
                det['buy_status'] = 'fullySold'
                det['buy_status_label'] = 'Sold Out'
            elif sold > 1e-6:
                det['buy_status'] = 'partiallySold'
                det['buy_status_label'] = 'Partially Sold'
            else:
                det['buy_status'] = 'fullyHeld'
                det['buy_status_label'] = '100% Held'

            if lot['matched_sales']:
                total_u = sum(m['units_taken'] for m in lot['matched_sales'])
                avg_days = int(sum(m['holding_days'] * m['units_taken'] for m in lot['matched_sales']) / total_u) if total_u > 0 else lot['matched_sales'][0]['holding_days']
                det['sold_holding_duration_text'] = FifoService.formatted_holding_duration(avg_days)

        return tx_details

    HOLDING_AGE_BUCKETS = [
        {'id': 'under1Y', 'label': '< 1 year', 'short_label': '<1Y', 'color': '#FF453A', 'min_y': -1.0, 'max_y': 1.0, 'is_long_term': False},
        {'id': 'y1To2', 'label': '1–2 years', 'short_label': '1–2Y', 'color': '#FF9F0A', 'min_y': 1.0, 'max_y': 2.0, 'is_long_term': False},
        {'id': 'y2To3', 'label': '2–3 years', 'short_label': '2–3Y', 'color': '#FFD60A', 'min_y': 2.0, 'max_y': 3.0, 'is_long_term': False},
        {'id': 'y3To4', 'label': '3–4 years', 'short_label': '3–4Y', 'color': '#64D2FF', 'min_y': 3.0, 'max_y': 4.0, 'is_long_term': False},
        {'id': 'y4To5', 'label': '4–5 years', 'short_label': '4–5Y', 'color': '#0A84FF', 'min_y': 4.0, 'max_y': 5.0, 'is_long_term': False},
        {'id': 'y5To7', 'label': '5–7 years', 'short_label': '5–7Y', 'color': '#5E5CE6', 'min_y': 5.0, 'max_y': 7.0, 'is_long_term': True},
        {'id': 'y7To10', 'label': '7–10 years', 'short_label': '7–10Y', 'color': '#BF5AF2', 'min_y': 7.0, 'max_y': 10.0, 'is_long_term': True},
        {'id': 'over10Y', 'label': '10+ years', 'short_label': '10Y+', 'color': '#30D158', 'min_y': 10.0, 'max_y': 1e9, 'is_long_term': True},
    ]

    @staticmethod
    def calculate_holding_age_distribution(assets_with_txs: list, rate_map: dict = None, currency_code: str = "INR") -> dict:
        """
        Calculate FIFO-based Holding Age Distribution across active unitized lots.
        Matches iOS HoldingAgeDistributionCard.swift + FifoCalculator.swift (ecbaed3 / a5801a1).
        assets_with_txs: list of (asset_dict, transactions_list)
        """
        now_dt = datetime.now(timezone.utc)
        buckets = {
            b['id']: {
                'id': b['id'],
                'label': b['label'],
                'short_label': b['short_label'],
                'color': b['color'],
                'is_long_term': b['is_long_term'],
                'units': 0.0,
                'value': 0.0,
                'percentage': 0.0,
            }
            for b in FifoService.HOLDING_AGE_BUCKETS
        }

        total_units = 0.0
        total_value = 0.0

        for asset, txs in assets_with_txs:
            if asset.get('holding_type', 'investment') != 'investment':
                continue
            rate = (rate_map or {}).get(asset['id'], 1.0)
            fifo_res = FifoService.calculate(txs)
            cmp_price = float(asset.get('current_price') or 0.0)

            for lot in fifo_res.holdings:
                u = float(lot.remaining_units)
                if u <= 1e-6:
                    continue
                days = max(0, (now_dt - lot.date).days)
                years = days / 365.25
                val = u * cmp_price * rate

                bucket_id = 'over10Y'
                for b in FifoService.HOLDING_AGE_BUCKETS:
                    if b['min_y'] <= years < b['max_y']:
                        bucket_id = b['id']
                        break

                buckets[bucket_id]['units'] += u
                buckets[bucket_id]['value'] += val
                total_units += u
                total_value += val

        if total_units <= 0:
            return {
                'has_data': False,
                'total_units': 0.0,
                'total_value': 0.0,
                'long_term_value': 0.0,
                'long_term_units': 0.0,
                'long_term_pct': 0.0,
                'active_buckets': [],
                'all_buckets': [],
                'currency_code': currency_code,
                'caption': '',
            }

        ordered_buckets = []
        long_term_value = 0.0
        long_term_units = 0.0

        for b_def in FifoService.HOLDING_AGE_BUCKETS:
            b = buckets[b_def['id']]
            if total_value > 0:
                b['percentage'] = (b['value'] / total_value) * 100.0
            else:
                b['percentage'] = (b['units'] / total_units) * 100.0
            if b['is_long_term']:
                long_term_value += b['value']
                long_term_units += b['units']
            ordered_buckets.append(b)

        long_term_pct = (long_term_value / total_value * 100.0) if total_value > 0 else (long_term_units / total_units * 100.0)
        active_buckets = [b for b in ordered_buckets if b['units'] > 1e-6]

        if long_term_pct >= 50.0:
            caption = f"🏆 {int(round(long_term_pct))}% of your holding is 5+ years old! Exceptional long-term discipline."
        elif long_term_pct > 0.0:
            caption = f"🌱 {int(round(long_term_pct))}% is held for over 5 years. Patient holding lets compounding work its magic."
        else:
            caption = "⏳ Hold your units for the long term (3–5+ years) to maximize compounding and tax efficiency."

        return {
            'has_data': True,
            'total_units': total_units,
            'total_value': total_value,
            'long_term_value': long_term_value,
            'long_term_units': long_term_units,
            'long_term_pct': long_term_pct,
            'active_buckets': active_buckets if active_buckets else ordered_buckets,
            'all_buckets': ordered_buckets,
            'currency_code': currency_code,
            'caption': caption,
        }
