from datetime import datetime, timezone, timedelta
from app.services.transaction_registry import TransactionTypeRegistry, CashDirection
from app.services.fifo_service import FifoService
from app.services.xirr_service import XirrService, CashFlow

class InvestmentRecencyStatus:
    ACTIVE = "Active (<= 30d)"
    MODERATE = "Moderate (30-90d)"
    DORMANT = "Stale (> 90d)"
    NEVER = "Never Invested"

class PortfolioService:
    @staticmethod
    def current_inr_exchange_rate(category: dict, currencies: list) -> float:
        if not category:
            return 1.0
        code = category.get('currency_code', 'INR')
        if code == "INR":
            return 1.0
        if category.get('last_inr_exchange_rate'):
            return float(category['last_inr_exchange_rate'])

        inr_curr = next((c for c in currencies if c['code'] == "INR"), None)
        cat_curr = next((c for c in currencies if c['code'] == code), None)

        if cat_curr and inr_curr and inr_curr['exchange_rate'] != 0:
            return float(cat_curr['exchange_rate']) / float(inr_curr['exchange_rate'])
        elif code == "USD":
            return 83.0
        return 1.0

    @staticmethod
    def total_units(transactions: list, holding_type: str = "investment") -> float:
        if holding_type != "investment":
            return 1.0

        total = 0.0
        for tx in transactions:
            tx_type = tx.get('type', 'BUY')
            raw_type = tx.get('raw_type', tx_type)
            cfg = TransactionTypeRegistry.config(raw_type, holding_type)

            if tx_type == 'DIVIDEND' or 'DIVIDEND' in raw_type.upper() or not cfg.is_unit_based:
                continue

            if tx_type == 'BUY':
                total += tx.get('units', 0.0)
            elif tx_type == 'SELL':
                total -= tx.get('units', 0.0)

        return 0.0 if abs(total) < 1e-6 else total

    @staticmethod
    def is_sold_off(asset: dict, transactions: list) -> bool:
        if asset.get('is_completed'):
            return True
        holding_type = asset.get('holding_type', 'investment')
        if holding_type != 'investment':
            if holding_type in ('brokerCash', 'bankBalance'):
                for tx in transactions:
                    raw_u = (tx.get('raw_type') or tx.get('type') or '').upper()
                    cfg = TransactionTypeRegistry.config(raw_u, holding_type)
                    if cfg.closes_asset:
                        return True
                return False
            for tx in transactions:
                raw_u = (tx.get('raw_type') or tx.get('type') or '').upper()
                cfg = TransactionTypeRegistry.config(raw_u, holding_type)
                if cfg.closes_asset or tx.get('type') == 'SELL' or raw_u in ('SELL', 'MATURITY', 'SURRENDER', 'CLOSURE'):
                    return True
            has_outflow = any(
                TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type).cash_direction == CashDirection.OUTFLOW
                for tx in transactions
            )
            has_inflow = any(
                TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type).cash_direction == CashDirection.INFLOW
                for tx in transactions
            )
            if has_outflow and has_inflow:
                tx_bal = 0.0
                for tx in transactions:
                    cfg = TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type)
                    if cfg.affects_asset_value:
                        amt = tx['price_per_unit'] * (tx['units'] if cfg.is_unit_based else 1.0)
                        if cfg.cash_direction in (CashDirection.OUTFLOW, CashDirection.INTERNAL_ACCRUAL):
                            tx_bal += amt
                        elif cfg.cash_direction == CashDirection.INFLOW:
                            tx_bal -= amt
                if tx_bal <= 0.0001:
                    return True
            return False

        rem_units = PortfolioService.total_units(transactions, holding_type)
        has_buy = any(tx['type'] == 'BUY' for tx in transactions)
        return abs(rem_units) <= 1e-6 and has_buy

    @staticmethod
    def invested_value(asset: dict, transactions: list) -> float:
        if PortfolioService.is_sold_off(asset, transactions):
            return 0.0

        holding_type = asset.get('holding_type', 'investment')
        if holding_type != 'investment':
            tx_invested = 0.0
            has_invested_tx = False
            for tx in transactions:
                cfg = TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type)
                if cfg.affects_invested_amount:
                    has_invested_tx = True
                    amt = tx['price_per_unit'] * (tx['units'] if cfg.is_unit_based else 1.0)
                    if cfg.cash_direction == CashDirection.OUTFLOW:
                        tx_invested += amt
                    elif cfg.cash_direction == CashDirection.INFLOW:
                        tx_invested -= amt

            if has_invested_tx:
                return max(0.0, tx_invested)
            if asset.get('principal_amount', 0.0) > 0:
                return asset['principal_amount']
            if asset.get('premium_amount', 0.0) > 0:
                return asset['premium_amount']
            return max(0.0, asset.get('current_price', 0.0))

        fifo_res = FifoService.calculate(transactions)
        return sum(lot.remaining_units * lot.buy_price for lot in fifo_res.holdings)

    @staticmethod
    def current_value(asset: dict, transactions: list) -> float:
        if PortfolioService.is_sold_off(asset, transactions):
            return 0.0

        holding_type = asset.get('holding_type', 'investment')
        if holding_type != 'investment':
            tx_bal = 0.0
            has_val_tx = False
            for tx in transactions:
                cfg = TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type)
                if cfg.affects_asset_value:
                    has_val_tx = True
                    amt = tx['price_per_unit'] * (tx['units'] if cfg.is_unit_based else 1.0)
                    if cfg.cash_direction in [CashDirection.OUTFLOW, CashDirection.INTERNAL_ACCRUAL]:
                        tx_bal += amt
                    elif cfg.cash_direction == CashDirection.INFLOW:
                        tx_bal -= amt

            if has_val_tx:
                if tx_bal > 0:
                    if holding_type in ('brokerCash', 'bankBalance'):
                        return tx_bal
                    return max(tx_bal, asset.get('current_price', 0.0))
                return 0.0

            if asset.get('current_price', 0.0) > 0:
                return asset['current_price']
            if asset.get('principal_amount', 0.0) > 0:
                return asset['principal_amount']
            if asset.get('premium_amount', 0.0) > 0:
                return asset['premium_amount']
            return 0.0

        units = PortfolioService.total_units(transactions, holding_type)
        return units * asset.get('current_price', 0.0)

    @staticmethod
    def invested_value_inr(asset: dict, transactions: list, rate: float) -> float:
        if asset.get('holding_type') != 'investment':
            return PortfolioService.invested_value(asset, transactions) * rate
        fifo_inr = FifoService.calculate_in_inr(transactions, rate)
        return sum(lot.remaining_units * lot.buy_price_inr for lot in fifo_inr.holdings)

    @staticmethod
    def current_value_inr(asset: dict, transactions: list, rate: float) -> float:
        return PortfolioService.current_value(asset, transactions) * rate

    @staticmethod
    def cash_flows(asset: dict, transactions: list, mode: str = "lifetime", valuation_date: datetime = None) -> list:
        val_date = valuation_date or datetime.now(timezone.utc)
        holding_type = asset.get('holding_type', 'investment')
        cfs = []

        sorted_txs = sorted(transactions, key=lambda x: (x['date'], x.get('created_at', x['date'])))

        if mode == "active" and holding_type == "investment" and any(tx['type'] == 'SELL' for tx in transactions):
            fifo_res = FifoService.calculate(transactions)
            holdings = fifo_res.holdings
            if not holdings: return []

            for lot in holdings:
                cfs.append(CashFlow(amount=-(lot.remaining_units * lot.buy_price), date=lot.date))

            oldest_active_date = min(lot.date for lot in holdings)
            for tx in transactions:
                if tx['type'] == 'DIVIDEND' and tx['date'] >= oldest_active_date:
                    amt = tx['price_per_unit'] * (tx['units'] if tx['units'] > 0 else 1.0)
                    cfs.append(CashFlow(amount=amt, date=tx['date']))
        else:
            for tx in sorted_txs:
                cfg = TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type)
                amt = tx['price_per_unit'] * (tx['units'] if cfg.is_unit_based else 1.0)
                raw_u = tx.get('raw_type', tx['type']).upper()

                if cfg.cash_direction == CashDirection.OUTFLOW:
                    cfs.append(CashFlow(amount=-amt, date=tx['date']))
                elif cfg.cash_direction in [CashDirection.INFLOW, CashDirection.INTERNAL_ACCRUAL] or tx['type'] == 'DIVIDEND' or 'DIVIDEND' in raw_u:
                    cfs.append(CashFlow(amount=amt, date=tx['date']))

        curr_val = PortfolioService.current_value(asset, transactions)
        if curr_val > 0 and not PortfolioService.is_sold_off(asset, transactions):
            cfs.append(CashFlow(amount=curr_val, date=val_date))

        return cfs

    @staticmethod
    def cash_flows_inr(asset: dict, transactions: list, rate: float, mode: str = "lifetime", valuation_date: datetime = None) -> list:
        val_date = valuation_date or datetime.now(timezone.utc)
        holding_type = asset.get('holding_type', 'investment')
        cfs = []

        sorted_txs = sorted(transactions, key=lambda x: (x['date'], x.get('created_at', x['date'])))

        if mode == "active" and holding_type == "investment" and any(tx['type'] == 'SELL' for tx in transactions):
            fifo_inr = FifoService.calculate_in_inr(transactions, rate)
            holdings = fifo_inr.holdings
            if not holdings: return []

            for lot in holdings:
                cfs.append(CashFlow(amount=-(lot.remaining_units * lot.buy_price_inr), date=lot.date))

            oldest_active_date = min(lot.date for lot in holdings)
            for tx in transactions:
                if tx['type'] == 'DIVIDEND' and tx['date'] >= oldest_active_date:
                    tx_rate = tx.get('inr_exchange_rate') if tx.get('inr_exchange_rate') is not None else rate
                    amt = tx['price_per_unit'] * (tx['units'] if tx['units'] > 0 else 1.0)
                    cfs.append(CashFlow(amount=amt * tx_rate, date=tx['date']))
        else:
            for tx in sorted_txs:
                cfg = TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type)
                tx_rate = tx.get('inr_exchange_rate') if tx.get('inr_exchange_rate') is not None else rate
                amt = tx['price_per_unit'] * (tx['units'] if cfg.is_unit_based else 1.0) * tx_rate
                raw_u = tx.get('raw_type', tx['type']).upper()

                if cfg.cash_direction == CashDirection.OUTFLOW:
                    cfs.append(CashFlow(amount=-amt, date=tx['date']))
                elif cfg.cash_direction in [CashDirection.INFLOW, CashDirection.INTERNAL_ACCRUAL] or tx['type'] == 'DIVIDEND' or 'DIVIDEND' in raw_u:
                    cfs.append(CashFlow(amount=amt, date=tx['date']))

        curr_val_inr = PortfolioService.current_value_inr(asset, transactions, rate)
        if curr_val_inr > 0 and not PortfolioService.is_sold_off(asset, transactions):
            cfs.append(CashFlow(amount=curr_val_inr, date=val_date))

        return cfs

    @staticmethod
    def xirr(asset: dict, transactions: list, mode: str = "lifetime", valuation_date: datetime = None) -> float:
        cfs = PortfolioService.cash_flows(asset, transactions, mode, valuation_date)
        return XirrService.calculate_xirr(cfs)

    @staticmethod
    def xirr_inr(asset: dict, transactions: list, rate: float, mode: str = "lifetime", valuation_date: datetime = None) -> float:
        cfs = PortfolioService.cash_flows_inr(asset, transactions, rate, mode, valuation_date)
        return XirrService.calculate_xirr(cfs)

    @staticmethod
    def recency_badge(transactions: list) -> dict:
        buy_txs = [
            tx for tx in transactions
            if tx['type'] == 'BUY' or TransactionTypeRegistry.config(
                tx.get('raw_type', tx['type']),
                tx.get('asset_holding_type', 'investment')
            ).cash_direction == CashDirection.OUTFLOW
        ]
        if not buy_txs:
            return {'status': InvestmentRecencyStatus.NEVER, 'title': 'Never', 'short_label': 'Never', 'days': None, 'color': 'slate'}

        last_tx = max(buy_txs, key=lambda x: x['date'])
        now_dt = datetime.now(timezone.utc)
        days = max(0, (now_dt - last_tx['date']).days)

        if days <= 30:
            return {'status': InvestmentRecencyStatus.ACTIVE, 'title': 'Active', 'short_label': '<= 30d', 'days': days, 'color': 'emerald'}
        if days <= 90:
            return {'status': InvestmentRecencyStatus.MODERATE, 'title': 'Moderate', 'short_label': '30-90d', 'days': days, 'color': 'amber'}
        return {'status': InvestmentRecencyStatus.DORMANT, 'title': 'Stale', 'short_label': '> 90d', 'days': days, 'color': 'rose'}

    @staticmethod
    def recency_status(transactions: list) -> str:
        return PortfolioService.recency_badge(transactions)['status']

    @staticmethod
    def lifetime_invested(asset: dict, transactions: list) -> float:
        holding_type = asset.get('holding_type', 'investment')
        total = 0.0
        for tx in transactions:
            cfg = TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type)
            if cfg.cash_direction == CashDirection.OUTFLOW:
                total += tx['price_per_unit'] * (tx['units'] if cfg.is_unit_based else 1.0)
        return total

    @staticmethod
    def lifetime_invested_inr(asset: dict, transactions: list, rate: float) -> float:
        holding_type = asset.get('holding_type', 'investment')
        total = 0.0
        for tx in transactions:
            cfg = TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type)
            if cfg.cash_direction == CashDirection.OUTFLOW:
                tx_rate = tx.get('inr_exchange_rate') if tx.get('inr_exchange_rate') is not None else rate
                total += tx['price_per_unit'] * (tx['units'] if cfg.is_unit_based else 1.0) * tx_rate
        return total

    @staticmethod
    def lifetime_retrieved(asset: dict, transactions: list) -> float:
        holding_type = asset.get('holding_type', 'investment')
        total = 0.0
        for tx in transactions:
            cfg = TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type)
            if cfg.cash_direction in [CashDirection.INFLOW, CashDirection.INTERNAL_ACCRUAL] or tx['type'] == 'DIVIDEND' or 'DIVIDEND' in tx.get('raw_type', tx['type']).upper():
                total += tx['price_per_unit'] * (tx['units'] if cfg.is_unit_based else 1.0)
        return total

    @staticmethod
    def lifetime_retrieved_inr(asset: dict, transactions: list, rate: float) -> float:
        holding_type = asset.get('holding_type', 'investment')
        total = 0.0
        for tx in transactions:
            cfg = TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), holding_type)
            if cfg.cash_direction in [CashDirection.INFLOW, CashDirection.INTERNAL_ACCRUAL] or tx['type'] == 'DIVIDEND' or 'DIVIDEND' in tx.get('raw_type', tx['type']).upper():
                tx_rate = tx.get('inr_exchange_rate') if tx.get('inr_exchange_rate') is not None else rate
                total += tx['price_per_unit'] * (tx['units'] if cfg.is_unit_based else 1.0) * tx_rate
        return total

    @staticmethod
    def lifetime_dividend(asset: dict, transactions: list) -> float:
        total = 0.0
        for tx in transactions:
            if tx['type'] == 'DIVIDEND' or 'DIVIDEND' in tx.get('raw_type', tx['type']).upper():
                total += tx['price_per_unit'] * (tx['units'] if tx['units'] > 0 else 1.0)
        return total

    @staticmethod
    def lifetime_dividend_inr(asset: dict, transactions: list, rate: float) -> float:
        total = 0.0
        for tx in transactions:
            if tx['type'] == 'DIVIDEND' or 'DIVIDEND' in tx.get('raw_type', tx['type']).upper():
                tx_rate = tx.get('inr_exchange_rate') if tx.get('inr_exchange_rate') is not None else rate
                total += tx['price_per_unit'] * (tx['units'] if tx['units'] > 0 else 1.0) * tx_rate
        return total

    @staticmethod
    def transaction_counts(transactions: list, holding_type: str = "investment") -> dict:
        buy_count = 0
        sell_count = 0
        rebalanced_sell_count = 0
        cashed_out_sell_count = 0
        unclassified_sell_count = 0
        for tx in transactions:
            raw_u = (tx.get('raw_type') or tx.get('type') or '').upper()
            if tx.get('type') == 'DIVIDEND' or 'DIVIDEND' in raw_u or 'INTEREST' in raw_u or 'COUPON' in raw_u:
                continue
            cfg = TransactionTypeRegistry.config(raw_u, holding_type)
            if cfg.cash_direction == CashDirection.OUTFLOW:
                buy_count += 1
            elif cfg.cash_direction == CashDirection.INFLOW:
                sell_count += 1
                is_reinv = tx.get('is_reinvested')
                if is_reinv is None:
                    unclassified_sell_count += 1
                elif is_reinv:
                    rebalanced_sell_count += 1
                else:
                    cashed_out_sell_count += 1

        total = buy_count + sell_count
        buy_pct = (buy_count / total * 100.0) if total > 0 else 100.0
        if rebalanced_sell_count > 0 and cashed_out_sell_count == 0 and unclassified_sell_count == 0:
            discipline_text = f"{buy_pct:.0f}% Buy / Rebalance (0% Cashed Out)"
        elif sell_count == 0:
            discipline_text = "100% Buy"
        else:
            discipline_text = f"{buy_pct:.0f}% Buy"
        return {
            'buy_count': buy_count,
            'sell_count': sell_count,
            'rebalanced_sell_count': rebalanced_sell_count,
            'cashed_out_sell_count': cashed_out_sell_count,
            'unclassified_sell_count': unclassified_sell_count,
            'total': total,
            'buy_pct': buy_pct,
            'discipline_text': discipline_text
        }

    @staticmethod
    def calculate_flow_summary(transactions: list, rate_map: dict = None) -> dict:
        """Compute capital flows separating rebalanced sells from fresh capital inflows (f2b63fa / 3d1f3ff)."""
        total_buy_vol = 0.0
        total_sell_vol = 0.0
        reinvested_sell_vol = 0.0
        cashed_out_sell_vol = 0.0
        buy_count = 0
        sell_count = 0
        dividend_count = 0
        rebalanced_sell_count = 0
        cashed_out_sell_count = 0
        unclassified_sell_count = 0

        for tx in transactions:
            raw_u = (tx.get('raw_type') or tx.get('type') or '').upper()
            tx_type = (tx.get('type') or '').upper()
            holding_type = tx.get('asset_holding_type', 'investment')
            cfg = TransactionTypeRegistry.config(raw_u, holding_type)
            rate = (rate_map or {}).get(tx.get('id'), tx.get('inr_rate') or tx.get('inr_exchange_rate') or 1.0)
            amt = float(tx.get('price_per_unit') or 0.0) * (float(tx.get('units') or 0.0) if cfg.is_unit_based else 1.0) * float(rate)

            if tx_type == 'DIVIDEND' or 'DIVIDEND' in raw_u or 'INTEREST' in raw_u or 'COUPON' in raw_u:
                dividend_count += 1
                continue

            if tx_type == 'BUY' or cfg.cash_direction == CashDirection.OUTFLOW:
                total_buy_vol += amt
                buy_count += 1
            elif tx_type == 'SELL' or cfg.cash_direction == CashDirection.INFLOW:
                total_sell_vol += amt
                sell_count += 1
                is_reinv = tx.get('is_reinvested')
                if is_reinv is None:
                    unclassified_sell_count += 1
                    cashed_out_sell_vol += amt
                elif is_reinv:
                    rebalanced_sell_count += 1
                    reinvested_sell_vol += amt
                else:
                    cashed_out_sell_count += 1
                    cashed_out_sell_vol += amt

        rebalanced_volume = (min(total_buy_vol, reinvested_sell_vol) if total_buy_vol > 0 else reinvested_sell_vol) if reinvested_sell_vol > 0 else 0.0
        new_investment_inflow = max(0.0, total_buy_vol - reinvested_sell_vol)
        net_cash_flow = new_investment_inflow - cashed_out_sell_vol

        return {
            'total_buy_volume': total_buy_vol,
            'total_sell_volume': total_sell_vol,
            'reinvested_sell_volume': reinvested_sell_vol,
            'cashed_out_sell_volume': cashed_out_sell_vol,
            'rebalanced_volume': rebalanced_volume,
            'new_investment_inflow': new_investment_inflow,
            'net_cash_flow': net_cash_flow,
            'buy_count': buy_count,
            'sell_count': sell_count,
            'dividend_count': dividend_count,
            'rebalanced_sell_count': rebalanced_sell_count,
            'cashed_out_sell_count': cashed_out_sell_count,
            'unclassified_sell_count': unclassified_sell_count,
        }

    @staticmethod
    def tax_badge_info(tx: dict, asset: dict, fifo_detail: dict = None, all_asset_txs: list = None) -> dict:
        """
        Compute STCG/LTCG/Slab badge for buy/outflow transactions.
        Freezes holding period at sale date when buy lot is fully sold (f2b63fa).
        """
        holding_type = asset.get('holding_type', 'investment')
        raw_u = (tx.get('raw_type') or tx.get('type') or '').upper()
        cfg = TransactionTypeRegistry.config(raw_u, holding_type)
        if tx.get('type') != 'BUY' and cfg.cash_direction != CashDirection.OUTFLOW:
            return None

        tax_country = asset.get('tax_country', 'India')
        tax_asset_type = asset.get('tax_asset_type', 'equity')
        custom_months = asset.get('ltcg_threshold_months')
        if custom_months:
            threshold_months = int(custom_months)
        elif tax_country in ('United States', 'us') or asset.get('category_currency') == 'USD':
            threshold_months = 24
        elif tax_asset_type == 'equity':
            threshold_months = 12
        else:
            threshold_months = 36

        yr_text = f"{threshold_months // 12}yr" if threshold_months % 12 == 0 else f"{threshold_months}mo"
        buy_dt = tx.get('date') or datetime.now(timezone.utc)
        now_dt = datetime.now(timezone.utc)

        is_fully_sold = bool(tx.get('type') == 'BUY' and fifo_detail and fifo_detail.get('buy_status') == 'fullySold')
        if is_fully_sold:
            matched = fifo_detail.get('matched_buy_lots') or []
            if matched:
                ltcg_units = 0.0
                stcg_units = 0.0
                slab_units = 0.0
                total_units = 0.0
                weighted_days = 0.0
                for m in matched:
                    u = m['units_taken'] if m['units_taken'] > 0 else 1.0
                    t_cat, _ = FifoService.determine_tax_class(
                        country=tax_country, asset_type=tax_asset_type,
                        buy_date=m['buy_date'], valuation_date=m['sell_date'],
                        ltcg_threshold_months=threshold_months
                    )
                    if t_cat == 'LTCG':
                        ltcg_units += u
                    elif t_cat == 'STCG':
                        stcg_units += u
                    else:
                        slab_units += u
                    weighted_days += max(0, (m['sell_date'] - m['buy_date']).days) * u
                    total_units += u

                avg_days = int(weighted_days / total_units) if total_units > 0 else 0
                if tax_asset_type == 'debt' or slab_units == total_units:
                    return {
                        'label': 'Slab', 'full_label': 'Slab Rate at Sale',
                        'is_ltcg': False, 'is_mixed': False, 'is_realized_at_sale': True,
                        'days_held': avg_days, 'held_duration_text': FifoService.formatted_holding_duration(avg_days),
                        'color': 'amber',
                    }
                if ltcg_units > 0 and stcg_units > 0:
                    return {
                        'label': 'STCG / LTCG', 'full_label': 'Mixed at Sale (STCG / LTCG)',
                        'is_ltcg': ltcg_units >= stcg_units, 'is_mixed': True, 'is_realized_at_sale': True,
                        'days_held': avg_days, 'held_duration_text': FifoService.formatted_holding_duration(avg_days),
                        'color': 'purple',
                    }
                if ltcg_units > 0:
                    return {
                        'label': 'LTCG', 'full_label': f'LTCG at Sale (>{yr_text})',
                        'is_ltcg': True, 'is_mixed': False, 'is_realized_at_sale': True,
                        'days_held': avg_days, 'held_duration_text': FifoService.formatted_holding_duration(avg_days),
                        'color': 'emerald',
                    }
                return {
                    'label': 'STCG', 'full_label': f'STCG at Sale (<{yr_text})',
                    'is_ltcg': False, 'is_mixed': False, 'is_realized_at_sale': True,
                    'days_held': avg_days, 'held_duration_text': FifoService.formatted_holding_duration(avg_days),
                    'color': 'amber',
                }
            else:
                sells = [t for t in (all_asset_txs or []) if t.get('type') == 'SELL' and t.get('date') and t['date'] >= buy_dt]
                sell_dt = min(sells, key=lambda x: x['date'])['date'] if sells else buy_dt
                days = max(0, (sell_dt - buy_dt).days)
                t_cat, _ = FifoService.determine_tax_class(
                    country=tax_country, asset_type=tax_asset_type,
                    buy_date=buy_dt, valuation_date=sell_dt,
                    ltcg_threshold_months=threshold_months
                )
                if t_cat == 'LTCG':
                    return {'label': 'LTCG', 'full_label': f'LTCG at Sale (>{yr_text})', 'is_ltcg': True, 'is_mixed': False, 'is_realized_at_sale': True, 'days_held': days, 'held_duration_text': FifoService.formatted_holding_duration(days), 'color': 'emerald'}
                if t_cat == 'STCG':
                    return {'label': 'STCG', 'full_label': f'STCG at Sale (<{yr_text})', 'is_ltcg': False, 'is_mixed': False, 'is_realized_at_sale': True, 'days_held': days, 'held_duration_text': FifoService.formatted_holding_duration(days), 'color': 'amber'}
                return {'label': 'Slab', 'full_label': 'Slab Rate at Sale', 'is_ltcg': False, 'is_mixed': False, 'is_realized_at_sale': True, 'days_held': days, 'held_duration_text': FifoService.formatted_holding_duration(days), 'color': 'amber'}

        # Not fully sold -> evaluate up to now
        days = max(0, (now_dt - buy_dt).days)
        t_cat, _ = FifoService.determine_tax_class(
            country=tax_country, asset_type=tax_asset_type,
            buy_date=buy_dt, valuation_date=now_dt,
            ltcg_threshold_months=threshold_months
        )
        if t_cat == 'LTCG':
            return {'label': 'LTCG', 'full_label': f'LTCG (>{yr_text})', 'is_ltcg': True, 'is_mixed': False, 'is_realized_at_sale': False, 'days_held': days, 'held_duration_text': FifoService.formatted_holding_duration(days), 'color': 'emerald'}
        if t_cat == 'STCG':
            return {'label': 'STCG', 'full_label': f'STCG (<{yr_text})', 'is_ltcg': False, 'is_mixed': False, 'is_realized_at_sale': False, 'days_held': days, 'held_duration_text': FifoService.formatted_holding_duration(days), 'color': 'amber'}
        return {'label': 'Slab', 'full_label': 'Slab Rate', 'is_ltcg': False, 'is_mixed': False, 'is_realized_at_sale': False, 'days_held': days, 'held_duration_text': FifoService.formatted_holding_duration(days), 'color': 'amber'}

    @staticmethod
    def inception_date_info(transactions: list) -> dict:
        outflows = [tx for tx in transactions if tx['type'] == 'BUY' or TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), tx.get('asset_holding_type', 'investment')).cash_direction == CashDirection.OUTFLOW]
        if not outflows:
            return {'date': None, 'text': 'N/A'}
        first_tx = min(outflows, key=lambda x: x['date'])
        now_dt = datetime.now(timezone.utc)
        days = (now_dt - first_tx['date']).days
        date_str = first_tx['date'].strftime('%d-%m-%Y')
        if days >= 365:
            duration = f"({days // 365} yr, {(days % 365) // 30} mo ago)"
        elif days >= 30:
            duration = f"({days // 30} mo ago)"
        else:
            duration = f"({days} days ago)"
        return {'date': first_tx['date'], 'text': f"{date_str} {duration}"}

    @staticmethod
    def last_invested_date_info(transactions: list) -> dict:
        outflows = [tx for tx in transactions if tx['type'] == 'BUY' or TransactionTypeRegistry.config(tx.get('raw_type', tx['type']), tx.get('asset_holding_type', 'investment')).cash_direction == CashDirection.OUTFLOW]
        if not outflows:
            return {'date': None, 'text': 'Never Invested'}
        last_tx = max(outflows, key=lambda x: x['date'])
        date_str = last_tx['date'].strftime('%d-%m-%Y')
        return {'date': last_tx['date'], 'text': date_str}

    @staticmethod
    def total_interest_accrued(asset: dict, transactions: list) -> float:
        total = 0.0
        holding_type = asset.get('holding_type', 'investment')
        for tx in transactions:
            raw = tx.get('raw_type', tx['type']).upper()
            if 'INTEREST' in raw or 'BONUS' in raw:
                total += tx['price_per_unit'] * (tx['units'] if tx['units'] > 0 else 1.0)
        return total

    @staticmethod
    def broker_allocation(assets: list, tx_by_asset: dict, rate: float = 1.0, is_conversion_active: bool = False) -> list:
        """
        Compute FIFO-accurate broker-level value allocation across active assets.
        Matches iOS PortfolioMetrics.brokerAllocation:
          - Non-unitized: asset.broker_name -> latest tx broker_name -> institution_name -> 'Unassigned'
          - Unitized (investment): FIFO buy lots, sells match sell broker_id first then spillover;
            lot value uses lot.broker_name -> asset.broker_name -> 'Unassigned'.
        """
        factor = rate if is_conversion_active else 1.0
        broker_totals = {}
        broker_assets_map = {}

        for asset in assets:
            txs = tx_by_asset.get(asset['id'], [])
            if PortfolioService.is_sold_off(asset, txs):
                continue

            holding_type = asset.get('holding_type', 'investment')
            if holding_type != 'investment':
                val = PortfolioService.current_value(asset, txs) * factor
                if val <= 0:
                    continue
                resolved_broker = (asset.get('broker_name') or '').strip()
                if not resolved_broker:
                    ordered = sorted(txs, key=lambda x: (x['date'], x.get('created_at') or x['date'], x.get('id', 0)))
                    for tx in reversed(ordered):
                        bn = (tx.get('broker_name') or '').strip()
                        if bn:
                            resolved_broker = bn
                            break
                if not resolved_broker:
                    resolved_broker = (asset.get('institution_name') or '').strip()
                if not resolved_broker:
                    resolved_broker = 'Unassigned'

                broker_totals[resolved_broker] = broker_totals.get(resolved_broker, 0.0) + val
                b_map = broker_assets_map.setdefault(resolved_broker, {})
                entry = b_map.get(asset['id'])
                if entry is None:
                    b_map[asset['id']] = {'asset': asset, 'value': val}
                else:
                    entry['value'] += val
                continue

            curr_price = float(asset.get('current_price') or 0.0)
            if curr_price <= 0:
                continue

            ordered = sorted(txs, key=lambda x: (x['date'], x.get('created_at') or x['date'], x.get('id', 0)))
            lots = []
            for tx in ordered:
                tx_type = (tx.get('type') or 'BUY').upper()
                if tx_type == 'BUY':
                    u = float(tx.get('units') or 0.0)
                    if u <= 0:
                        continue
                    lots.append({
                        'remaining_units': u,
                        'broker_id': tx.get('broker_id'),
                        'broker_name': (tx.get('broker_name') or '').strip(),
                    })
                elif tx_type == 'SELL':
                    units_to_sell = float(tx.get('units') or 0.0)
                    if units_to_sell <= 0:
                        continue
                    sell_broker_id = tx.get('broker_id')
                    if sell_broker_id is not None:
                        for lot in lots:
                            if units_to_sell <= 0:
                                break
                            if lot['remaining_units'] > 0 and lot['broker_id'] == sell_broker_id:
                                taken = min(units_to_sell, lot['remaining_units'])
                                lot['remaining_units'] -= taken
                                units_to_sell -= taken
                    for lot in lots:
                        if units_to_sell <= 0:
                            break
                        if lot['remaining_units'] > 0:
                            taken = min(units_to_sell, lot['remaining_units'])
                            lot['remaining_units'] -= taken
                            units_to_sell -= taken

            per_asset_broker_val = {}
            asset_broker = (asset.get('broker_name') or '').strip()
            for lot in lots:
                if lot['remaining_units'] > 1e-6:
                    val = lot['remaining_units'] * curr_price * factor
                    if val <= 0:
                        continue
                    b_name = lot['broker_name'] or asset_broker or 'Unassigned'
                    per_asset_broker_val[b_name] = per_asset_broker_val.get(b_name, 0.0) + val

            for b_name, val in per_asset_broker_val.items():
                broker_totals[b_name] = broker_totals.get(b_name, 0.0) + val
                b_map = broker_assets_map.setdefault(b_name, {})
                entry = b_map.get(asset['id'])
                if entry is None:
                    b_map[asset['id']] = {'asset': asset, 'value': val}
                else:
                    entry['value'] += val

        result = []
        for b_name, total in broker_totals.items():
            if total <= 0:
                continue
            items = sorted(broker_assets_map.get(b_name, {}).values(), key=lambda x: x['value'], reverse=True)
            result.append({
                'broker_name': b_name,
                'total_value': total,
                'assets': items,
            })
        result.sort(key=lambda x: x['total_value'], reverse=True)
        return result

