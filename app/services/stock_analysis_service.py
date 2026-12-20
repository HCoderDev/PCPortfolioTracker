import math
from datetime import datetime, timezone
from app.db import get_db
from app.repositories.transaction_repository import TransactionRepository
from app.repositories.asset_repository import AssetRepository
from app.repositories.note_repository import NoteRepository
from app.repositories.reminder_repository import ReminderRepository
from app.repositories.category_repository import CategoryRepository
from app.services.portfolio_service import PortfolioService

class StockAnalysisService:
    @staticmethod
    def calculate_dcf(cmp: float, starting_fcf: float, growth_rate: float, discount_rate: float, terminal_growth: float, shares: float) -> dict:
        """
        Discounted Cash Flow 10-Year Valuation Model.
        """
        if shares <= 0:
            return {'intrinsic_value_per_share': 0.0, 'margin_of_safety_pct': 0.0}

        g = growth_rate / 100.0
        d = discount_rate / 100.0
        tg = terminal_growth / 100.0

        pv_fcf_sum = 0.0
        current_fcf = starting_fcf

        for yr in range(1, 11):
            current_fcf *= (1.0 + g)
            discount_factor = math.pow(1.0 + d, yr)
            pv_fcf_sum += (current_fcf / discount_factor)

        terminal_value = (current_fcf * (1.0 + tg)) / max(0.001, d - tg)
        pv_terminal_value = terminal_value / math.pow(1.0 + d, 10)

        total_intrinsic_value = pv_fcf_sum + pv_terminal_value
        value_per_share = total_intrinsic_value / shares

        margin_of_safety = ((value_per_share - cmp) / value_per_share * 100.0) if value_per_share > 0 else 0.0

        return {
            'pv_fcf_sum': pv_fcf_sum,
            'pv_terminal_value': pv_terminal_value,
            'total_intrinsic_value': total_intrinsic_value,
            'intrinsic_value_per_share': value_per_share,
            'margin_of_safety_pct': margin_of_safety
        }

    @staticmethod
    def process_stock_split(asset_id: int, split_ratio_new: float, split_ratio_old: float):
        """
        Applies a Stock Split / Reverse Split to all historical transactions of an asset.
        Multiplier = split_ratio_new / split_ratio_old.
        Units are multiplied by Multiplier; Price per unit is divided by Multiplier.
        """
        if split_ratio_old <= 0 or split_ratio_new <= 0: return

        multiplier = split_ratio_new / split_ratio_old
        txs = TransactionRepository.get_by_asset(asset_id)
        asset = AssetRepository.get_by_id(asset_id)

        for tx in txs:
            if tx['type'] in ['BUY', 'SELL']:
                new_units = tx['units'] * multiplier
                new_price = tx['price_per_unit'] / multiplier
                TransactionRepository.update(tx['id'], {
                    'asset_id': tx['asset_id'],
                    'broker_id': tx['broker_id'],
                    'type': tx['type'],
                    'raw_type': tx['raw_type'],
                    'units': new_units,
                    'price_per_unit': new_price,
                    'date': tx['date'],
                    'inr_exchange_rate': tx['inr_exchange_rate'],
                    'notes': f"{tx['notes']} (Split {int(split_ratio_new)}:{int(split_ratio_old)})".strip()
                })

        if asset:
            new_cmp = asset['current_price'] / multiplier
            AssetRepository.update_price(asset_id, new_cmp)

    @staticmethod
    def _utc_end_of_day(dt: datetime) -> datetime:
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        else:
            dt = dt.astimezone(timezone.utc)
        return dt.replace(hour=23, minute=59, second=59, microsecond=999999)

    @staticmethod
    def _normalize_dt(dt) -> datetime:
        if dt is None:
            return datetime.now(timezone.utc)
        if dt.tzinfo is None:
            return dt.replace(tzinfo=timezone.utc)
        return dt.astimezone(timezone.utc)

    @staticmethod
    def preview_company_merger(params: dict):
        src_id = int(params.get('source_asset_id') or 0)
        src = AssetRepository.get_by_id(src_id) if src_id > 0 else None
        if not src:
            return None

        source_shares = float(params.get('source_shares') or 0.0)
        target_shares = float(params.get('target_shares') or 0.0)
        if source_shares <= 0.0 or target_shares <= 0.0:
            return None

        target_mode = params.get('target_mode', 'existing')
        if target_mode == 'existing':
            tgt_id = int(params.get('target_asset_id') or 0)
            if tgt_id <= 0 or tgt_id == src_id:
                return None
            tgt = AssetRepository.get_by_id(tgt_id)
            if not tgt:
                return None
            tgt_txs = TransactionRepository.get_by_asset(tgt_id)
            target_display_name = tgt['name']
            target_currency_code = tgt.get('category_currency', 'INR')
            target_cmp = float(tgt.get('current_price') or 0.0)
            existing_target_units = PortfolioService.total_units(tgt_txs, tgt.get('holding_type', 'investment'))
            existing_target_cost_basis = PortfolioService.invested_value(tgt, tgt_txs)
        else:
            clean_name = (params.get('new_target_name') or '').strip()
            if not clean_name:
                return None
            cat_id = int(params.get('new_target_category_id') or src.get('category_id') or 0)
            cat = CategoryRepository.get_by_id(cat_id) if cat_id > 0 else None
            target_display_name = clean_name
            target_currency_code = (cat or {}).get('currency_code') or src.get('category_currency', 'INR')
            target_cmp = max(0.0, float(params.get('new_target_price') or 0.0))
            existing_target_units = 0.0
            existing_target_cost_basis = 0.0

        ratio = target_shares / source_shares
        merger_dt = StockAnalysisService._normalize_dt(params.get('merger_date'))
        cutoff = StockAnalysisService._utc_end_of_day(merger_dt)

        all_src_txs = TransactionRepository.get_by_asset(src_id)
        affected_txs = [tx for tx in all_src_txs if StockAnalysisService._normalize_dt(tx.get('date')) <= cutoff]
        remaining_txs = [tx for tx in all_src_txs if StockAnalysisService._normalize_dt(tx.get('date')) > cutoff]

        source_units = max(0.0, PortfolioService.total_units(affected_txs, src.get('holding_type', 'investment')))
        source_cost_basis = max(0.0, PortfolioService.invested_value(src, affected_txs))

        raw_target_units = source_units * ratio
        whole_target_units = math.floor(raw_target_units + 1e-7)
        fractional_remainder = max(0.0, raw_target_units - whole_target_units)

        fractional_handling = params.get('fractional_handling', 'keepExact')
        cash_in_lieu_input = float(params.get('cash_in_lieu_amount') or 0.0)
        if fractional_handling == 'roundDownCashInLieu' and fractional_remainder > 1e-6:
            effective_units = whole_target_units
            estimated_cash = cash_in_lieu_input if cash_in_lieu_input > 0.0 else (fractional_remainder * target_cmp)
        else:
            effective_units = raw_target_units
            estimated_cash = 0.0

        combined_units = existing_target_units + effective_units
        combined_cost_basis = existing_target_cost_basis + source_cost_basis
        combined_avg_buy_price = (combined_cost_basis / combined_units) if combined_units > 0.0 else 0.0

        migrate_notes = bool(params.get('migrate_notes_and_reminders', True))
        notes_count = len(NoteRepository.get_by_asset(src_id)) if migrate_notes else 0
        reminders_count = len(ReminderRepository.get_by_asset(src_id)) if migrate_notes else 0
        source_currency_code = src.get('category_currency', 'INR')

        return {
            'ratio': ratio,
            'affected_transactions_count': len(affected_txs),
            'remaining_source_transactions_count': len(remaining_txs),
            'source_units_to_merge': source_units,
            'source_cost_basis_to_merge': source_cost_basis,
            'raw_target_units_received': raw_target_units,
            'whole_target_units_received': whole_target_units,
            'fractional_remainder_units': fractional_remainder,
            'estimated_cash_in_lieu': estimated_cash,
            'existing_target_units': existing_target_units,
            'existing_target_cost_basis': existing_target_cost_basis,
            'combined_target_units': combined_units,
            'combined_target_cost_basis': combined_cost_basis,
            'combined_avg_buy_price': combined_avg_buy_price,
            'notes_to_migrate_count': notes_count,
            'reminders_to_migrate_count': reminders_count,
            'source_currency_code': source_currency_code,
            'target_currency_code': target_currency_code,
            'has_currency_mismatch': source_currency_code != target_currency_code,
            'target_display_name': target_display_name,
            'target_cmp': target_cmp,
        }

    @staticmethod
    def execute_company_merger(params: dict) -> dict:
        source_shares = float(params.get('source_shares') or 0.0)
        target_shares = float(params.get('target_shares') or 0.0)
        if source_shares <= 0.0 or target_shares <= 0.0:
            raise ValueError("Source and target share counts must both be greater than zero.")

        src_id = int(params.get('source_asset_id') or 0)
        src = AssetRepository.get_by_id(src_id) if src_id > 0 else None
        if not src:
            raise ValueError("Please select a valid source company.")

        merger_dt = StockAnalysisService._normalize_dt(params.get('merger_date'))
        cutoff = StockAnalysisService._utc_end_of_day(merger_dt)

        all_src_txs = TransactionRepository.get_by_asset(src_id)
        affected_txs = [tx for tx in all_src_txs if StockAnalysisService._normalize_dt(tx.get('date')) <= cutoff]
        remaining_txs = [tx for tx in all_src_txs if StockAnalysisService._normalize_dt(tx.get('date')) > cutoff]
        if not affected_txs:
            raise ValueError("The source company has no transactions on or before the merger date.")

        target_mode = params.get('target_mode', 'existing')
        if target_mode == 'existing':
            tgt_id = int(params.get('target_asset_id') or 0)
            if tgt_id <= 0:
                raise ValueError("Please select both a source company and a target company.")
            if tgt_id == src_id:
                raise ValueError("Source and target companies must be different.")
            target_asset = AssetRepository.get_by_id(tgt_id)
            if not target_asset:
                raise ValueError("Selected target company was not found.")
        else:
            clean_name = (params.get('new_target_name') or '').strip()
            if not clean_name:
                raise ValueError("Please enter a name for the new merged company.")
            cat_id = int(params.get('new_target_category_id') or src.get('category_id') or 0) or None
            new_cmp = max(0.0, float(params.get('new_target_price') or 0.0))
            new_ticker = (params.get('new_target_ticker') or '').strip().upper()
            tgt_id = AssetRepository.create({
                'name': clean_name,
                'current_price': new_cmp,
                'category_id': cat_id,
                'subcategory_id': src.get('subcategory_id'),
                'tax_country': src.get('tax_country', 'India'),
                'tax_asset_type': src.get('tax_asset_type', 'equity'),
                'holding_type': src.get('holding_type', 'investment'),
                'ticker': new_ticker,
            })
            target_asset = AssetRepository.get_by_id(tgt_id)

        ratio = target_shares / source_shares
        ratio_text = f"{source_shares:g}:{target_shares:g}"
        date_text = merger_dt.strftime("%d %b %Y")
        source_units_before = max(0.0, PortfolioService.total_units(affected_txs, src.get('holding_type', 'investment')))
        raw_target_units = source_units_before * ratio
        whole_target_units = math.floor(raw_target_units + 1e-7)
        fractional_remainder = max(0.0, raw_target_units - whole_target_units)

        append_audit_note = bool(params.get('append_audit_note_to_transactions', True))
        target_name = target_asset['name']
        target_cmp = float(target_asset.get('current_price') or 0.0)

        # 1. Move & scale transactions from source to target
        for tx in affected_txs:
            new_units = tx['units'] * ratio if tx['type'] != 'DIVIDEND' else tx['units']
            new_price = tx['price_per_unit'] / ratio if tx['type'] != 'DIVIDEND' else tx['price_per_unit']
            notes = (tx.get('notes') or '').strip()
            if append_audit_note:
                tag = f"[Merged {src['name']} → {target_name} @ {ratio_text} on {date_text}]"
                if tag not in notes:
                    notes = f"{notes} • {tag}" if notes else tag
            TransactionRepository.update(tx['id'], {
                'asset_id': tgt_id,
                'broker_id': tx.get('broker_id'),
                'type': tx['type'],
                'raw_type': tx['raw_type'],
                'units': new_units,
                'price_per_unit': new_price,
                'date': tx['date'],
                'inr_exchange_rate': tx.get('inr_exchange_rate'),
                'notes': notes,
                'is_reinvested': tx.get('is_reinvested'),
                'reinvested_into_asset_name': tx.get('reinvested_into_asset_name'),
            })

        # 2. Optional fractional-share cash-in-lieu settlement
        recorded_cash_in_lieu = 0.0
        fractional_handling = params.get('fractional_handling', 'keepExact')
        cash_in_lieu_input = float(params.get('cash_in_lieu_amount') or 0.0)
        if fractional_handling == 'roundDownCashInLieu' and fractional_remainder > 1e-6:
            cash_total = cash_in_lieu_input if cash_in_lieu_input > 0.0 else (fractional_remainder * target_cmp)
            sale_price = (cash_total / fractional_remainder) if fractional_remainder > 0.0 else target_cmp
            TransactionRepository.create({
                'asset_id': tgt_id,
                'type': 'SELL',
                'raw_type': 'SELL',
                'units': fractional_remainder,
                'price_per_unit': sale_price,
                'date': merger_dt,
                'notes': f"Cash-in-lieu for fractional shares from {src['name']} → {target_name} merger ({ratio_text})",
            })
            recorded_cash_in_lieu = cash_total

        # 3. Migrate notes & reminders before potential source deletion
        migrated_notes = 0
        migrated_reminders = 0
        if params.get('migrate_notes_and_reminders', True):
            db = get_db()
            src_notes = NoteRepository.get_by_asset(src_id)
            if src_notes:
                db.execute("UPDATE ZASSETNOTE SET ZASSET = ? WHERE ZASSET = ?;", (tgt_id, src_id))
                migrated_notes = len(src_notes)
            src_reminders = ReminderRepository.get_by_asset(src_id)
            if src_reminders:
                db.execute("UPDATE ZASSETREMINDER SET ZASSET = ? WHERE ZASSET = ?;", (tgt_id, src_id))
                migrated_reminders = len(src_reminders)
            db.commit()

        # 4. Preserve source name, ticker, and aliases on target
        if params.get('add_source_as_alias', True):
            merged_aliases = []
            seen = set()
            for candidate in (target_asset.get('aliases', []) + [src['name'], src.get('ticker', '')] + src.get('aliases', [])):
                c = (candidate or '').strip()
                if c and c not in seen:
                    seen.add(c)
                    merged_aliases.append(c)
            db = get_db()
            db.execute("UPDATE ZASSET SET ZALIASESRAW = ? WHERE Z_PK = ?;", ("|||".join(merged_aliases), tgt_id))
            db.commit()

        # 5. Create merger audit summary note on target
        if params.get('create_merger_summary_note', True):
            if fractional_handling == 'roundDownCashInLieu' and fractional_remainder > 1e-6:
                final_units_text = f"{whole_target_units:.0f} whole shares (cash-in-lieu: {recorded_cash_in_lieu:.2f} for {fractional_remainder:.4f} fractional)"
            else:
                final_units_text = f"{raw_target_units:.4f} shares"
            NoteRepository.create({
                'asset_id': tgt_id,
                'title': f"Company Merger: {src['name']} → {target_name}",
                'description': (
                    f"Merged {src['name']} into {target_name} on {date_text}.\n"
                    f"• Swap Ratio: {ratio_text} ({ratio:.4f}x)\n"
                    f"• Transactions Moved: {len(affected_txs)}\n"
                    f"• Source Units Merged: {source_units_before:.4f}\n"
                    f"• Target Units Received: {final_units_text}\n"
                    f"• Migrated Notes: {migrated_notes}, Reminders: {migrated_reminders}"
                ),
                'date': merger_dt,
            })

        AssetRepository.update_last_updated_date(tgt_id, datetime.now(timezone.utc))

        # 6. Clean up or archive source asset
        source_deleted = False
        if params.get('delete_source_if_empty', True) and not remaining_txs:
            AssetRepository.delete(src_id)
            source_deleted = True
        elif not remaining_txs:
            AssetRepository.mark_completed(src_id, True)

        summary_msg = (
            f"Merged {src['name']} into {target_name} ({len(affected_txs)} txs moved) and removed {src['name']}."
            if source_deleted
            else f"Merged {src['name']} into {target_name} ({len(affected_txs)} txs moved)."
        )
        return {
            'target_asset_id': tgt_id,
            'target_asset_name': target_name,
            'merged_transactions_count': len(affected_txs),
            'migrated_notes_count': migrated_notes,
            'migrated_reminders_count': migrated_reminders,
            'source_deleted': source_deleted,
            'cash_in_lieu_recorded': recorded_cash_in_lieu,
            'summary_message': summary_msg,
        }
