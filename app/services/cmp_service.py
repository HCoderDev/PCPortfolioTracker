import ipaddress
import json
import re
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone


CMP_PRESETS = {
    'yahoo': {
        'is_enabled': True,
        'provider_name': 'Yahoo Finance',
        'base_url': 'https://query1.finance.yahoo.com/v8/finance/chart/{symbol}?range=1d&interval=1m',
        'http_method': 'GET',
        'headers_json': json.dumps({'User-Agent': 'Mozilla/5.0'}, indent=2),
        'query_params_json': '{}',
        'symbol_placeholder': '{symbol}',
        'cmp_json_path': 'chart.result[0].meta.regularMarketPrice',
        'date_json_path': 'chart.result[0].meta.regularMarketTime',
        'currency_json_path': 'chart.result[0].meta.currency',
        'date_format': '',
        'timeout_seconds': 15,
        'retry_count': 1,
    },
    'mfapi': {
        'is_enabled': True,
        'provider_name': 'MFAPI (Mutual Funds)',
        'base_url': 'https://api.mfapi.in/mf/{symbol}/latest',
        'http_method': 'GET',
        'headers_json': '{}',
        'query_params_json': '{}',
        'symbol_placeholder': '{symbol}',
        'cmp_json_path': 'data[0].nav',
        'date_json_path': 'data[0].date',
        'currency_json_path': '',
        'date_format': 'dd-MM-yyyy',
        'timeout_seconds': 15,
        'retry_count': 1,
    },
}


class CmpValidationError(Exception):
    pass


class CmpSecurityValidator:
    MAX_PAYLOAD_BYTES = 5 * 1024 * 1024

    BLOCKED_HOSTNAMES = {
        'localhost',
        '127.0.0.1',
        '::1',
        '0.0.0.0',
        'metadata.google.internal',
    }
    BLOCKED_SUFFIXES = ('.local', '.internal', '.lan', '.corp')

    @classmethod
    def is_restricted_host(cls, host: str) -> bool:
        if not host:
            return True
        h = host.strip().lower().strip('[]')
        if h in cls.BLOCKED_HOSTNAMES or any(h.endswith(s) for s in cls.BLOCKED_SUFFIXES):
            return True
        try:
            ip = ipaddress.ip_address(h)
            if (
                ip.is_loopback
                or ip.is_private
                or ip.is_link_local
                or ip.is_unspecified
                or ip.is_reserved
                or ip.is_multicast
            ):
                return True
        except ValueError:
            pass
        return False

    @classmethod
    def validate_url(cls, url_str: str) -> str:
        if not url_str or not isinstance(url_str, str):
            raise CmpValidationError("URL cannot be empty.")
        parsed = urllib.parse.urlparse(url_str.strip())
        if parsed.scheme.lower() not in ('http', 'https'):
            raise CmpValidationError(f"Unsupported URL scheme '{parsed.scheme}'. Only HTTP/HTTPS allowed.")
        if not parsed.hostname:
            raise CmpValidationError("URL is missing a valid host.")
        if cls.is_restricted_host(parsed.hostname):
            raise CmpValidationError(f"Host '{parsed.hostname}' is restricted for security (SSRF protection).")
        return url_str.strip()

    @staticmethod
    def sanitize_symbol(symbol: str) -> str:
        if not symbol or not isinstance(symbol, str):
            raise CmpValidationError("Ticker/symbol cannot be empty.")
        clean = symbol.strip()
        if not clean or '..' in clean or '\0' in clean or '\r' in clean or '\n' in clean:
            raise CmpValidationError("Invalid symbol characters detected.")
        return urllib.parse.quote(clean, safe='.-_:')

    @classmethod
    def construct_url(cls, template: str, placeholder: str, symbol: str) -> str:
        if not template or not template.strip():
            raise CmpValidationError("Base URL template cannot be empty.")
        ph = (placeholder or '{symbol}').strip() or '{symbol}'
        safe_sym = cls.sanitize_symbol(symbol)
        final_url = template.strip().replace(ph, safe_sym)
        return cls.validate_url(final_url)


class JsonPathExtractor:
    _TOKEN_RE = re.compile(r'([^\.\[\]]+)|\[(\d+)\]')

    @classmethod
    def tokenize(cls, path: str) -> list:
        if not path or not path.strip():
            return []
        tokens = []
        for part in path.strip().split('.'):
            part = part.strip()
            if not part:
                continue
            for m in cls._TOKEN_RE.finditer(part):
                if m.group(1) is not None:
                    tokens.append(('key', m.group(1)))
                elif m.group(2) is not None:
                    tokens.append(('index', int(m.group(2))))
        return tokens

    @classmethod
    def resolve(cls, obj, path: str):
        tokens = cls.tokenize(path)
        if not tokens:
            return None
        cur = obj
        for kind, val in tokens:
            if kind == 'key':
                if isinstance(cur, dict) and val in cur:
                    cur = cur[val]
                else:
                    return None
            elif kind == 'index':
                if isinstance(cur, list) and 0 <= val < len(cur):
                    cur = cur[val]
                else:
                    return None
        return cur

    @classmethod
    def extract_cmp(cls, obj, path: str) -> float:
        raw = cls.resolve(obj, path)
        if raw is None or isinstance(raw, bool):
            raise CmpValidationError(f"CMP value not found at path '{path}'.")
        if isinstance(raw, (int, float)):
            price = float(raw)
        elif isinstance(raw, str):
            clean = raw.replace(',', '').strip()
            try:
                price = float(clean)
            except ValueError:
                raise CmpValidationError(f"Invalid numeric price '{raw}' at path '{path}'.")
        else:
            raise CmpValidationError(f"Unsupported CMP value type at '{path}'.")

        if price <= 0.0:
            raise CmpValidationError(f"Extracted CMP must be positive (got {price}).")
        return price

    _FALLBACK_DATE_FORMATS = [
        '%d-%m-%Y',
        '%Y-%m-%d',
        '%Y-%m-%dT%H:%M:%SZ',
        '%Y-%m-%dT%H:%M:%S%z',
        '%d/%m/%Y',
        '%m/%d/%Y',
        '%d-%b-%Y',
    ]

    @staticmethod
    def _swift_fmt_to_strptime(fmt: str) -> str:
        if not fmt:
            return ''
        return (
            fmt.replace('yyyy', '%Y')
            .replace('MM', '%m')
            .replace('dd', '%d')
            .replace('MMM', '%b')
            .replace('HH', '%H')
            .replace('mm', '%M')
            .replace('ss', '%S')
        )

    @classmethod
    def extract_date(cls, obj, path: str, configured_format: str = ''):
        if not path or not path.strip():
            return None, ''
        raw = cls.resolve(obj, path)
        if raw is None:
            return None, ''

        if isinstance(raw, (int, float)) and not isinstance(raw, bool):
            ts = float(raw)
            if ts > 100_000_000_000:
                ts /= 1000.0
            dt = datetime.fromtimestamp(ts, tz=timezone.utc)
            return dt, dt.strftime('%d-%m-%Y')

        clean_str = str(raw).strip()
        if not clean_str:
            return None, ''

        try:
            num = float(clean_str)
            if num > 10_000_000:
                if num > 100_000_000_000:
                    num /= 1000.0
                dt = datetime.fromtimestamp(num, tz=timezone.utc)
                return dt, dt.strftime('%d-%m-%Y')
        except ValueError:
            pass

        formats = []
        if configured_format:
            formats.append(cls._swift_fmt_to_strptime(configured_format))
        formats.extend(cls._FALLBACK_DATE_FORMATS)

        for fmt in formats:
            if not fmt:
                continue
            try:
                dt = datetime.strptime(clean_str, fmt)
                if dt.tzinfo is None:
                    dt = dt.replace(tzinfo=timezone.utc)
                return dt, clean_str
            except ValueError:
                continue

        return None, clean_str

    @classmethod
    def extract_currency(cls, obj, path: str) -> str:
        if not path or not path.strip():
            return ''
        raw = cls.resolve(obj, path)
        if raw is None:
            return ''
        return str(raw).strip().upper()


class CmpDataService:
    @staticmethod
    def fetch_cmp(config: dict, symbol: str, capture_preview: bool = False, opener=None) -> dict:
        if not symbol or not symbol.strip():
            return {'success': False, 'error': 'Missing ticker/symbol'}
        if not config.get('base_url'):
            return {'success': False, 'error': 'Missing Base URL'}
        if not config.get('cmp_json_path'):
            return {'success': False, 'error': 'Missing CMP JSON Path'}

        try:
            url = CmpSecurityValidator.construct_url(
                config.get('base_url', ''),
                config.get('symbol_placeholder', '{symbol}'),
                symbol,
            )
        except CmpValidationError as e:
            return {'success': False, 'error': str(e)}

        method = (config.get('http_method') or 'GET').upper()
        timeout = max(3, min(int(config.get('timeout_seconds') or 15), 60))
        retry_count = max(0, min(int(config.get('retry_count') if config.get('retry_count') is not None else 1), 3))
        max_attempts = max(1, 1 + retry_count)

        headers = {}
        raw_headers = (config.get('headers_json') or '').strip()
        if raw_headers and raw_headers != '{}':
            try:
                parsed_h = json.loads(raw_headers)
                if isinstance(parsed_h, dict):
                    headers = {str(k): str(v) for k, v in parsed_h.items()}
            except Exception:
                pass

        if not any(k.lower() == 'user-agent' for k in headers):
            headers['User-Agent'] = 'Mozilla/5.0'
        headers['Accept'] = 'application/json'

        last_error = 'Unknown error'
        last_status = None
        last_preview = ''

        for attempt in range(max_attempts):
            try:
                req = urllib.request.Request(url, headers=headers, method=method)
                if opener is not None:
                    resp = opener(req, timeout=timeout)
                else:
                    resp = urllib.request.urlopen(req, timeout=timeout)

                with resp:
                    last_status = getattr(resp, 'status', 200)
                    raw_bytes = resp.read(CmpSecurityValidator.MAX_PAYLOAD_BYTES + 1)
                    if len(raw_bytes) > CmpSecurityValidator.MAX_PAYLOAD_BYTES:
                        return {'success': False, 'status_code': last_status, 'error': 'Payload exceeded 5 MB limit'}

                    text = raw_bytes.decode('utf-8', errors='replace')
                    if capture_preview:
                        try:
                            last_preview = json.dumps(json.loads(text), indent=2)[:4000]
                        except Exception:
                            last_preview = text[:2000]

                    if 200 <= last_status <= 299:
                        data = json.loads(text)
                        price = JsonPathExtractor.extract_cmp(data, config['cmp_json_path'])
                        ext_dt, ext_dt_str = JsonPathExtractor.extract_date(
                            data, config.get('date_json_path', ''), config.get('date_format', '')
                        )
                        curr = JsonPathExtractor.extract_currency(data, config.get('currency_json_path', ''))
                        return {
                            'success': True,
                            'status_code': last_status,
                            'price': price,
                            'price_date': ext_dt,
                            'price_date_str': ext_dt_str or (ext_dt.strftime('%d-%m-%Y') if ext_dt else ''),
                            'currency': curr,
                            'raw_preview': last_preview,
                            'retrieved_at': datetime.now(timezone.utc),
                        }
                    last_error = f"HTTP {last_status}"
            except urllib.error.HTTPError as he:
                last_status = he.code
                last_error = f"HTTP {he.code}: {he.reason}"
                if he.code == 404:
                    break
                if he.code == 429 and attempt + 1 < max_attempts:
                    time.sleep(1.0)
                    continue
                if 500 <= he.code <= 599 and attempt + 1 < max_attempts:
                    time.sleep(0.5)
                    continue
                break
            except Exception as exc:
                last_error = str(exc)
                if attempt + 1 < max_attempts:
                    time.sleep(0.5)
                    continue
                break

        return {
            'success': False,
            'status_code': last_status,
            'error': last_error,
            'raw_preview': last_preview,
        }


def run_cmp_diagnostics() -> list:
    """Automated diagnostic test suite matching CmpAutoUpdaterTests.swift."""
    results = []

    def _run(name, fn):
        try:
            fn()
            results.append({'name': name, 'passed': True, 'detail': 'Passed'})
        except Exception as e:
            results.append({'name': name, 'passed': False, 'detail': str(e)})

    def t_yahoo_extract():
        sample = {'chart': {'result': [{'meta': {'regularMarketPrice': 2845.5, 'regularMarketTime': 1700000000, 'currency': 'INR'}}]}}
        p = JsonPathExtractor.extract_cmp(sample, 'chart.result[0].meta.regularMarketPrice')
        dt, _ = JsonPathExtractor.extract_date(sample, 'chart.result[0].meta.regularMarketTime')
        cur = JsonPathExtractor.extract_currency(sample, 'chart.result[0].meta.currency')
        assert p == 2845.5 and dt is not None and cur == 'INR'

    def t_mfapi_extract():
        sample = {'data': [{'nav': '1,234.56', 'date': '15-11-2026'}]}
        p = JsonPathExtractor.extract_cmp(sample, 'data[0].nav')
        dt, _ = JsonPathExtractor.extract_date(sample, 'data[0].date', 'dd-MM-yyyy')
        assert abs(p - 1234.56) < 1e-6 and dt.day == 15 and dt.month == 11 and dt.year == 2026

    def t_ssrf_block():
        for bad in ('http://127.0.0.1/x', 'http://192.168.1.1/x', 'http://localhost:5000/x', 'ftp://example.com/x'):
            try:
                CmpSecurityValidator.validate_url(bad)
                raise AssertionError(f"Should block {bad}")
            except CmpValidationError:
                pass

    def t_symbol_subst():
        url = CmpSecurityValidator.construct_url('https://api.mfapi.in/mf/{symbol}/latest', '{symbol}', ' 122639 ')
        assert url == 'https://api.mfapi.in/mf/122639/latest'

    def t_non_positive_price():
        try:
            JsonPathExtractor.extract_cmp({'price': 0}, 'price')
            raise AssertionError("Should reject 0")
        except CmpValidationError:
            pass

    def t_retry_mock():
        calls = {'n': 0}

        class FakeResp:
            def __init__(self, code, body):
                self.status = code
                self._body = body
            def read(self, n=-1):
                return self._body
            def __enter__(self):
                return self
            def __exit__(self, *a):
                pass

        def fake_open(req, timeout=15):
            calls['n'] += 1
            if calls['n'] == 1:
                raise urllib.error.HTTPError(req.full_url, 500, 'Server Error', {}, None)
            return FakeResp(200, b'{"price": 99.5}')

        res = CmpDataService.fetch_cmp(
            {'base_url': 'https://example.com/{symbol}', 'cmp_json_path': 'price', 'retry_count': 1},
            'TEST', opener=fake_open
        )
        assert res['success'] and res['price'] == 99.5 and calls['n'] == 2

    _run('Yahoo Finance JSON Path Extraction', t_yahoo_extract)
    _run('MFAPI Comma NAV & Date Extraction', t_mfapi_extract)
    _run('SSRF & Scheme Security Validator', t_ssrf_block)
    _run('Symbol Sanitization & URL Substitution', t_symbol_subst)
    _run('Reject Non-Positive CMP Values', t_non_positive_price)
    _run('HTTP 500 Automatic Retry Engine', t_retry_mock)

    return results
