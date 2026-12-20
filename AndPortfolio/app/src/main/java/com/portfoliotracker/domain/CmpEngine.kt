package com.portfoliotracker.domain

import android.content.ContentValues
import com.portfoliotracker.data.*
import com.portfoliotracker.data.SwiftDataSqliteStore.Companion.putTimestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

// MARK: - CMP Security Validator

object CmpSecurityValidator {
    const val MAX_PAYLOAD_BYTES = 5 * 1024 * 1024

    fun validateURLString(urlString: String): URL {
        val clean = urlString.trim()
        val url = runCatching { URL(clean) }.getOrNull()
            ?: throw IllegalArgumentException("The configured URL '$urlString' is not a valid URL.")
        val scheme = url.protocol.lowercase(Locale.US)
        if (scheme != "https" && scheme != "http") {
            throw IllegalArgumentException("Protocol '$scheme' is not allowed. Only HTTP and HTTPS are permitted.")
        }
        val host = url.host?.lowercase(Locale.US).orEmpty()
        if (host.isEmpty()) throw IllegalArgumentException("The configured URL '$urlString' is not a valid URL.")
        if (isRestrictedHost(host)) {
            throw IllegalArgumentException("Access to host '$host' is restricted for security (private or local network).")
        }
        return url
    }

    fun isRestrictedHost(host: String): Boolean {
        val clean = host.trim().lowercase(Locale.US)
        if (clean == "localhost" || clean == "127.0.0.1" || clean == "::1" || clean == "0.0.0.0" ||
            clean == "metadata.google.internal" || clean.endsWith(".local") || clean.endsWith(".internal") ||
            clean.endsWith(".lan") || clean.endsWith(".corp")
        ) return true

        val parts = clean.split(".")
        if (parts.size == 4) {
            val p0 = parts[0].toIntOrNull()
            val p1 = parts[1].toIntOrNull()
            if (p0 != null && p1 != null) {
                if (p0 == 127 || p0 == 10 || p0 == 0) return true
                if (p0 == 172 && p1 in 16..31) return true
                if (p0 == 192 && p1 == 168) return true
                if (p0 == 169 && p1 == 254) return true
            }
        }
        return false
    }

    fun sanitizeSymbol(rawSymbol: String): String {
        val trimmed = rawSymbol.trim()
        if (trimmed.isEmpty() || trimmed.contains("..") || trimmed.contains('\u0000') || trimmed.contains('\r') || trimmed.contains('\n')) {
            throw IllegalArgumentException("Symbol '$rawSymbol' contains invalid or unsafe characters.")
        }
        return URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
    }

    fun constructURL(template: String, placeholder: String = "{symbol}", symbol: String): URL {
        val cleanTemplate = template.trim()
        if (cleanTemplate.isEmpty()) throw IllegalArgumentException("The configured URL '$template' is not a valid URL.")
        val safeSym = sanitizeSymbol(symbol)
        val token = placeholder.ifEmpty { "{symbol}" }
        val constructed = cleanTemplate.replace(token, safeSym)
        return validateURLString(constructed)
    }
}

// MARK: - JSON Path Extractor

object JsonPathExtractor {
    private sealed class PathToken {
        data class Key(val key: String) : PathToken()
        data class Index(val idx: Int) : PathToken()
    }

    private fun tokenize(path: String): List<PathToken> {
        val clean = path.trim()
        if (clean.isEmpty()) return emptyList()
        val tokens = mutableListOf<PathToken>()
        for (segment in clean.split(".")) {
            var currentKey = StringBuilder()
            var i = 0
            while (i < segment.length) {
                val ch = segment[i]
                if (ch == '[') {
                    if (currentKey.isNotEmpty()) {
                        tokens.add(PathToken.Key(currentKey.toString()))
                        currentKey = StringBuilder()
                    }
                    i++
                    val idxBuf = StringBuilder()
                    while (i < segment.length && segment[i] != ']') {
                        idxBuf.append(segment[i])
                        i++
                    }
                    idxBuf.toString().trim().toIntOrNull()?.let { tokens.add(PathToken.Index(it)) }
                } else if (ch != ']') {
                    currentKey.append(ch)
                }
                i++
            }
            if (currentKey.isNotEmpty()) tokens.add(PathToken.Key(currentKey.toString()))
        }
        return tokens
    }

    fun resolveValue(path: String, jsonObject: Any): Any {
        val tokens = tokenize(path)
        if (tokens.isEmpty()) throw IllegalArgumentException("Path element '$path' was not found in the response.")
        var current: Any = jsonObject
        for (token in tokens) {
            current = when (token) {
                is PathToken.Key -> {
                    val obj = current as? JSONObject ?: throw IllegalArgumentException("Path element '${token.key}' was not found in the response.")
                    if (!obj.has(token.key) || obj.isNull(token.key)) throw IllegalArgumentException("Path element '${token.key}' was not found in the response.")
                    obj.get(token.key)
                }
                is PathToken.Index -> {
                    val arr = current as? JSONArray ?: throw IllegalArgumentException("Index [${token.idx}] for non-array value is out of bounds.")
                    if (token.idx < 0 || token.idx >= arr.length()) throw IllegalArgumentException("Index [${token.idx}] for array of size ${arr.length()} is out of bounds.")
                    arr.get(token.idx)
                }
            }
        }
        return current
    }

    fun extractCMP(jsonObject: Any, path: String): Double {
        if (path.trim().isEmpty()) throw IllegalArgumentException("CMP JSON path is not configured.")
        val raw = resolveValue(path, jsonObject)
        val price = when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.trim().replace(",", "").toDoubleOrNull()
                ?: throw IllegalArgumentException("Price value '$raw' cannot be converted to a valid number.")
            else -> throw IllegalArgumentException("Price value '$raw' cannot be converted to a valid number.")
        }
        if (price <= 0.0) throw IllegalArgumentException("Extracted price ($price) must be greater than zero.")
        return price
    }

    fun extractDate(jsonObject: Any, path: String, configuredFormat: String? = null): Pair<Long?, String?> {
        val cleanPath = path.trim()
        if (cleanPath.isEmpty()) return null to null
        val raw = runCatching { resolveValue(cleanPath, jsonObject) }.getOrNull() ?: return null to null
        if (raw is Number) {
            val ts = raw.toDouble()
            val millis = if (ts > 100_000_000_000.0) ts.toLong() else (ts * 1000.0).toLong()
            return millis to Formatters.formatDateAbbreviated(millis)
        }
        if (raw is String) {
            val cleanStr = raw.trim()
            if (cleanStr.isEmpty()) return null to null
            cleanStr.toDoubleOrNull()?.takeIf { it > 10_000_000.0 }?.let { numTs ->
                val millis = if (numTs > 100_000_000_000.0) numTs.toLong() else (numTs * 1000.0).toLong()
                return millis to Formatters.formatDateAbbreviated(millis)
            }
            val fmtList = buildList {
                configuredFormat?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
                addAll(listOf("dd-MM-yyyy", "yyyy-MM-dd", "yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd'T'HH:mm:ss.SSSZ", "dd/MM/yyyy", "MM/dd/yyyy", "d-MMM-yyyy", "dd-MMM-yyyy"))
            }
            for (fmt in fmtList) {
                runCatching {
                    val sdf = SimpleDateFormat(fmt, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                    sdf.parse(cleanStr)
                }.getOrNull()?.let { d -> return d.time to cleanStr }
            }
            return null to cleanStr
        }
        return null to null
    }

    fun extractCurrency(jsonObject: Any, path: String): String? {
        val cleanPath = path.trim()
        if (cleanPath.isEmpty()) return null
        val raw = runCatching { resolveValue(cleanPath, jsonObject) }.getOrNull() as? String ?: return null
        return raw.trim().uppercase(Locale.US).takeIf { it.isNotEmpty() }
    }
}

// MARK: - CMP Fetch Result & Service

data class CmpFetchResult(
    val isSuccess: Boolean,
    val price: Double? = null,
    val priceDateMillis: Long? = null,
    val priceDateString: String? = null,
    val currency: String? = null,
    val retrievedAtMillis: Long = System.currentTimeMillis(),
    val errorMessage: String? = null,
    val httpStatusCode: Int? = null,
    val rawResponsePreview: String? = null
) {
    companion object {
        fun failure(message: String, httpStatusCode: Int? = null, rawPreview: String? = null) =
            CmpFetchResult(isSuccess = false, errorMessage = message, httpStatusCode = httpStatusCode, rawResponsePreview = rawPreview)
    }
}

object CmpDataService {
    suspend fun fetchCmp(config: CategoryCmpConfig, symbol: String, captureRawPreview: Boolean = false): CmpFetchResult = withContext(Dispatchers.IO) {
        val trimmedSym = symbol.trim()
        if (trimmedSym.isEmpty()) return@withContext CmpFetchResult.failure("Symbol/Identifier is empty.")
        if (config.baseURL.trim().isEmpty()) return@withContext CmpFetchResult.failure("Category API Base URL is not configured.")
        if (config.cmpJsonPath.trim().isEmpty()) return@withContext CmpFetchResult.failure("CMP JSON extraction path is not configured.")

        val url = try {
            CmpSecurityValidator.constructURL(config.baseURL, config.symbolPlaceholder, trimmedSym)
        } catch (e: Exception) {
            return@withContext CmpFetchResult.failure(e.message ?: "Invalid URL")
        }

        val maxAttempts = maxOf(1, 1 + config.retryCount)
        var lastError: String? = null
        var lastStatus: Int? = null
        var lastRawPreview: String? = null

        for (attempt in 1..maxAttempts) {
            try {
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = config.httpMethod.ifEmpty { "GET" }.uppercase(Locale.US)
                    connectTimeout = config.timeoutSeconds * 1000
                    readTimeout = config.timeoutSeconds * 1000
                    var hasUa = false
                    runCatching {
                        val cleanHeaders = config.headersJSON.trim()
                        if (cleanHeaders.isNotEmpty()) {
                            val json = JSONObject(cleanHeaders)
                            json.keys().forEach { k ->
                                val v = json.optString(k)
                                setRequestProperty(k, v)
                                if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
                            }
                        }
                    }
                    if (!hasUa) setRequestProperty("User-Agent", "Mozilla/5.0")
                    setRequestProperty("Accept", "application/json")
                }

                val status = conn.responseCode
                lastStatus = status
                val stream = if (status in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val bytes = ByteArrayOutputStream().use { out ->
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val r = stream?.read(buf) ?: -1
                        if (r <= 0) break
                        total += r
                        if (total > CmpSecurityValidator.MAX_PAYLOAD_BYTES) {
                            throw IllegalStateException("API response exceeded maximum allowed size (${total / 1024} KB).")
                        }
                        out.write(buf, 0, r)
                    }
                    out.toByteArray()
                }
                conn.disconnect()

                if (captureRawPreview || status != 200) {
                    val str = String(bytes, Charsets.UTF_8).trim()
                    val formatted = runCatching {
                        when {
                            str.startsWith("{") -> JSONObject(str).toString(2)
                            str.startsWith("[") -> JSONArray(str).toString(2)
                            else -> str
                        }
                    }.getOrDefault(str)
                    lastRawPreview = if (formatted.length > 4000) formatted.take(4000) + "\n... (truncated)" else formatted
                }

                when (status) {
                    in 200..299 -> {
                        val rawStr = String(bytes, Charsets.UTF_8).trim()
                        val jsonObject: Any = try {
                            if (rawStr.startsWith("[")) JSONArray(rawStr) else JSONObject(rawStr)
                        } catch (e: Exception) {
                            return@withContext CmpFetchResult.failure("Failed to parse response as JSON: ${e.message}", status, lastRawPreview)
                        }
                        val price = try {
                            JsonPathExtractor.extractCMP(jsonObject, config.cmpJsonPath)
                        } catch (e: Exception) {
                            return@withContext CmpFetchResult.failure("CMP extraction failed: ${e.message}", status, lastRawPreview)
                        }
                        val (pDate, pDateStr) = JsonPathExtractor.extractDate(jsonObject, config.dateJsonPath, config.dateFormat)
                        val currency = JsonPathExtractor.extractCurrency(jsonObject, config.currencyJsonPath)
                        return@withContext CmpFetchResult(
                            isSuccess = true,
                            price = price,
                            priceDateMillis = pDate,
                            priceDateString = pDateStr,
                            currency = currency,
                            retrievedAtMillis = System.currentTimeMillis(),
                            httpStatusCode = status,
                            rawResponsePreview = lastRawPreview
                        )
                    }
                    404 -> return@withContext CmpFetchResult.failure("Symbol '$trimmedSym' not found (HTTP 404).", 404, lastRawPreview)
                    429 -> {
                        if (attempt < maxAttempts) { delay(1000); continue }
                        return@withContext CmpFetchResult.failure("Rate limit exceeded (HTTP 429). Please try again later.", 429, lastRawPreview)
                    }
                    in 500..599 -> {
                        if (attempt < maxAttempts) { delay(500); continue }
                        return@withContext CmpFetchResult.failure("Server error (HTTP $status).", status, lastRawPreview)
                    }
                    else -> return@withContext CmpFetchResult.failure("HTTP error $status.", status, lastRawPreview)
                }
            } catch (e: Exception) {
                lastError = e.message ?: "Network request failed."
                if (attempt < maxAttempts) delay(500)
            }
        }
        CmpFetchResult.failure(lastError ?: "Network request failed.", lastStatus, lastRawPreview)
    }

    suspend fun fetchCmpForAsset(asset: AssetEntity, category: CategoryEntity?): CmpFetchResult {
        if (category == null) return CmpFetchResult.failure("Asset has no assigned Category.")
        val config = category.cmpConfig
        if (!config.isEnabled) return CmpFetchResult.failure("CMP Auto Update is not enabled for Category '${category.name}'.")
        val sym = asset.externalCmpSymbol.ifEmpty { asset.ticker }.trim()
        if (sym.isEmpty()) return CmpFetchResult.failure("Asset '${asset.name}' has no External Symbol or Ticker configured.")
        return fetchCmp(config, sym, captureRawPreview = false)
    }
}

// MARK: - Bulk CMP Processor

enum class BulkCmpStatus(val rawValue: String) {
    PENDING("Pending"), PROCESSING("Processing"), SUCCESS("Success"), FAILED("Failed"), IGNORED("Ignored")
}

enum class BulkCmpFilter(val rawValue: String) {
    ALL("All"), SUCCESSFUL("Successful"), FAILED("Failed"), IGNORED("Ignored")
}

data class BulkCmpItem(
    val id: UUID = UUID.randomUUID(),
    val asset: AssetEntity,
    val symbol: String,
    val existingPrice: Double,
    val retrievedPrice: Double? = null,
    val currency: String? = null,
    val priceDateMillis: Long? = null,
    val priceDateString: String? = null,
    val retrievedAtMillis: Long? = null,
    val status: BulkCmpStatus = BulkCmpStatus.PENDING,
    val errorMessage: String? = null,
    val isSelected: Boolean = false
) {
    val priceDiff: Double? get() = retrievedPrice?.let { it - existingPrice }
    val percentChange: Double?
        get() {
            val diff = priceDiff ?: return null
            return if (existingPrice > 0) (diff / existingPrice) * 100.0 else null
        }
    val formattedPriceDate: String
        get() = when {
            priceDateMillis != null -> Formatters.formatDateAbbreviated(priceDateMillis)
            !priceDateString.isNullOrEmpty() -> priceDateString
            else -> "Price date unavailable"
        }
}

data class BulkCmpProgress(
    val total: Int = 0,
    val processed: Int = 0,
    val successful: Int = 0,
    val failed: Int = 0,
    val ignored: Int = 0,
    val currentAssetName: String = "",
    val currentSymbol: String = "",
    val statusText: String = "",
    val isCompleted: Boolean = false,
    val isCancelled: Boolean = false
) {
    val remaining: Int get() = maxOf(0, total - processed)
    val percentage: Double get() = if (total > 0) minOf(100.0, (processed.toDouble() / total.toDouble()) * 100.0) else 0.0
}

class BulkCmpProcessor(private val store: SwiftDataSqliteStore) {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _isFinished = MutableStateFlow(false)
    val isFinished: StateFlow<Boolean> = _isFinished.asStateFlow()

    private val _progress = MutableStateFlow(BulkCmpProgress())
    val progress: StateFlow<BulkCmpProgress> = _progress.asStateFlow()

    private val _items = MutableStateFlow<List<BulkCmpItem>>(emptyList())
    val items: StateFlow<List<BulkCmpItem>> = _items.asStateFlow()

    private var cancelled = false

    fun reset() {
        if (_isRunning.value) return
        cancelled = false
        _isFinished.value = false
        _progress.value = BulkCmpProgress()
        _items.value = emptyList()
    }

    suspend fun startBulkUpdate(category: CategoryEntity, assetsInCategory: List<AssetEntity>) {
        if (_isRunning.value) return
        _isRunning.value = true
        _isFinished.value = false
        cancelled = false

        val sorted = assetsInCategory.sortedBy { it.name.lowercase(Locale.US) }
        val config = category.cmpConfig
        val working = mutableListOf<BulkCmpItem>()
        val eligibleIndices = mutableListOf<Int>()

        for (asset in sorted) {
            val sym = asset.externalCmpSymbol.ifEmpty { asset.ticker }.trim()
            if (!config.isEnabled) {
                working.add(BulkCmpItem(asset = asset, symbol = sym, existingPrice = asset.currentPrice, status = BulkCmpStatus.IGNORED, errorMessage = "CMP Auto Update is disabled for category '${category.name}'."))
            } else if (sym.isEmpty()) {
                working.add(BulkCmpItem(asset = asset, symbol = "", existingPrice = asset.currentPrice, status = BulkCmpStatus.IGNORED, errorMessage = "External CMP Symbol / Identifier is missing."))
            } else {
                working.add(BulkCmpItem(asset = asset, symbol = sym, existingPrice = asset.currentPrice, status = BulkCmpStatus.PENDING))
                eligibleIndices.add(working.lastIndex)
            }
        }
        _items.value = working.toList()
        val ignoredCount = working.count { it.status == BulkCmpStatus.IGNORED }
        _progress.value = BulkCmpProgress(
            total = working.size,
            processed = ignoredCount,
            ignored = ignoredCount,
            statusText = "Starting sequential updates..."
        )

        for (idx in eligibleIndices) {
            if (cancelled) break
            val cur = working[idx]
            working[idx] = cur.copy(status = BulkCmpStatus.PROCESSING)
            _items.value = working.toList()
            _progress.value = _progress.value.copy(
                currentAssetName = cur.asset.name,
                currentSymbol = cur.symbol,
                statusText = "Fetching latest CMP for ${cur.asset.name} (${cur.symbol})..."
            )
            val result = CmpDataService.fetchCmp(config, cur.symbol)
            if (cancelled) break
            if (result.isSuccess && result.price != null) {
                working[idx] = working[idx].copy(
                    retrievedPrice = result.price,
                    currency = result.currency ?: category.currencyCode,
                    priceDateMillis = result.priceDateMillis,
                    priceDateString = result.priceDateString,
                    retrievedAtMillis = result.retrievedAtMillis,
                    status = BulkCmpStatus.SUCCESS,
                    isSelected = true,
                    errorMessage = null
                )
                _progress.value = _progress.value.copy(processed = _progress.value.processed + 1, successful = _progress.value.successful + 1)
            } else {
                working[idx] = working[idx].copy(
                    status = BulkCmpStatus.FAILED,
                    isSelected = false,
                    errorMessage = result.errorMessage ?: "Failed to fetch price."
                )
                _progress.value = _progress.value.copy(processed = _progress.value.processed + 1, failed = _progress.value.failed + 1)
            }
            _items.value = working.toList()
            delay(150)
        }

        _progress.value = _progress.value.copy(
            isCompleted = true,
            isCancelled = cancelled,
            statusText = if (cancelled) "Operation cancelled by user." else "Completed CMP updates."
        )
        _isRunning.value = false
        _isFinished.value = true
    }

    fun cancel() {
        if (_isRunning.value) {
            cancelled = true
            _progress.value = _progress.value.copy(statusText = "Cancelling...")
        }
    }

    fun toggleSelection(itemId: UUID) {
        _items.value = _items.value.map {
            if (it.id == itemId && it.status == BulkCmpStatus.SUCCESS) it.copy(isSelected = !it.isSelected) else it
        }
    }

    fun selectAllSuccessful() {
        _items.value = _items.value.map {
            if (it.status == BulkCmpStatus.SUCCESS) it.copy(isSelected = true) else it
        }
    }

    fun deselectAll() {
        _items.value = _items.value.map { it.copy(isSelected = false) }
    }

    fun applyResults(onlySelected: Boolean): Triple<Int, Int, Int> {
        val currentItems = _items.value
        val targets = currentItems.filter { item ->
            item.status == BulkCmpStatus.SUCCESS && item.retrievedPrice != null && (!onlySelected || item.isSelected)
        }.associateBy { it.id }

        var applied = 0; var skipped = 0; var failed = 0
        store.inTransaction { db ->
            for (item in currentItems) {
                if (targets.containsKey(item.id)) {
                    val newPrice = item.retrievedPrice
                    if (newPrice == null || newPrice <= 0.0) {
                        failed++
                        continue
                    }
                    val now = item.retrievedAtMillis ?: System.currentTimeMillis()
                    store.updateRow(db, "ZASSET", item.asset.pk, ContentValues().apply {
                        put("ZCURRENTPRICE", newPrice)
                        if (item.priceDateMillis != null) putTimestamp("ZEXTERNALCMPDATERAW", item.priceDateMillis)
                        putTimestamp("ZCMPLASTRETRIEVEDATRAW", now)
                        putTimestamp("ZLASTUPDATEDDATERAW", now)
                    })
                    applied++
                } else {
                    skipped++
                }
            }
        }
        return Triple(applied, skipped, failed)
    }
}
