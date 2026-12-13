def format_inr_commas(val: float) -> str:
    """Format double value in Indian numbering format: 12,34,567.89"""
    if val is None:
        return "0.00"
    
    is_negative = val < 0
    val = abs(val)
    
    s = f"{val:.2f}"
    parts = s.split(".")
    integer_part = parts[0]
    decimal_part = parts[1]
    
    if len(integer_part) <= 3:
        formatted_int = integer_part
    else:
        last3 = integer_part[-3:]
        rest = integer_part[:-3]
        
        # Split rest into 2-digit chunks from right
        chunks = []
        while len(rest) > 2:
            chunks.insert(0, rest[-2:])
            rest = rest[:-2]
        if rest:
            chunks.insert(0, rest)
        
        formatted_int = ",".join(chunks) + "," + last3
        
    result = f"{formatted_int}.{decimal_part}"
    return f"-{result}" if is_negative else result

def format_currency(val: float, currency_code: str = "INR") -> str:
    if val is None:
        val = 0.0
    symbol = "₹" if currency_code == "INR" else "$" if currency_code == "USD" else f"{currency_code} "
    formatted_num = format_inr_commas(val) if currency_code == "INR" else f"{val:,.2f}"
    return f"{symbol}{formatted_num}"

def format_percent(val: float, decimals: int = 2) -> str:
    if val is None:
        return "0.00%"
    sign = "+" if val > 0 else ""
    return f"{sign}{val:.{decimals}f}%"

def format_number(val: float, decimals: int = 2) -> str:
    if val is None:
        return "0.00"
    return f"{val:,.{decimals}f}"


def format_compact_currency(val: float, currency_code: str = "INR") -> str:
    """Format currency values in compact Indian (Cr/L/K) or International (B/M/K) notation."""
    if val is None:
        val = 0.0
    sign = "-" if val < 0 else ""
    abs_val = abs(float(val))
    code = (currency_code or "INR").upper()
    symbol = "₹" if code == "INR" else ("$" if code == "USD" else f"{code} ")

    if code == "INR":
        if abs_val >= 1e7:
            return f"{sign}{symbol}{abs_val / 1e7:.2f} Cr"
        if abs_val >= 1e5:
            return f"{sign}{symbol}{abs_val / 1e5:.2f} L"
        if abs_val >= 1e3:
            return f"{sign}{symbol}{abs_val / 1e3:.2f} K"
        return f"{sign}{symbol}{abs_val:.0f}"
    else:
        if abs_val >= 1e9:
            return f"{sign}{symbol}{abs_val / 1e9:.2f} B"
        if abs_val >= 1e6:
            return f"{sign}{symbol}{abs_val / 1e6:.2f} M"
        if abs_val >= 1e3:
            return f"{sign}{symbol}{abs_val / 1e3:.2f} K"
        return f"{sign}{symbol}{abs_val:.2f}"


def asset_freshness_badge(dt) -> dict:
    """
    Matches iOS AssetLastUpdatedCard.swift (`minimalFreshnessText` + `lastUpdatedMinimalColor`).
    Returns {'text': str, 'color': str, 'is_set': bool}.
    """
    if dt is None:
        return {'text': 'Not set', 'color': 'slate', 'is_set': False}
    from datetime import datetime, timezone
    now = datetime.now(timezone.utc)
    d = dt if dt.tzinfo is not None else dt.replace(tzinfo=timezone.utc)
    today_date = now.astimezone().date() if dt.tzinfo is not None else now.date()
    d_date = d.astimezone().date() if dt.tzinfo is not None else d.date()
    diff_days = (today_date - d_date).days

    if diff_days == 0:
        text = "Today"
    elif diff_days == 1:
        text = "Yesterday"
    elif d_date.year == today_date.year:
        text = d_date.strftime("%d %b").lstrip("0")
    else:
        text = d_date.strftime("%d %b %y").lstrip("0")

    age_days = max(0, (now - d).days)
    if age_days <= 7:
        color = 'emerald'
    elif age_days <= 30:
        color = 'indigo'
    else:
        color = 'amber'
    return {'text': text, 'color': color, 'is_set': True}
