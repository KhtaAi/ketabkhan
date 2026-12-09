package com.ketabkhan.app.data.model.remote

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class HuggingFaceTreeEntry(
  val path: String,
  val sizeBytes: Long,
  val sha256: String? = null,
  val xetHash: String? = null,
  val gitOid: String? = null,
)

class HuggingFaceClientException(
  val kind: Kind,
  message: String,
  val httpCode: Int? = null,
  cause: Throwable? = null,
) : Exception(message, cause) {
  enum class Kind {
    INVALID_INPUT,
    UNAUTHORIZED,
    FORBIDDEN_GATED,
    NOT_FOUND,
    RATE_LIMITED,
    NETWORK,
    SERVER,
    INVALID_RESPONSE,
  }
}

data class HuggingFaceDownloadStream(
  val inputStream: InputStream,
  val statusCode: Int,
  val contentLength: Long,
  val totalExpectedBytes: Long?,
  val responseSha256: String?,
  val connection: HttpURLConnection,
) : AutoCloseable {
  override fun close() {
    runCatching { inputStream.close() }
    runCatching { connection.disconnect() }
  }
}

/**
 * Pure HttpURLConnection + org.json client for Hugging Face Hub tree inspection and file download.
 * - Attaches Authorization Bearer header ONLY to Hugging Face hosts (never in URL/query params).
 * - Never leaks the token in error messages or exceptions.
 */
class HuggingFaceClient(
  private val baseUrl: String = DEFAULT_BASE_URL,
  private val allowLoopbackForTests: Boolean = false,
) {

  private val normalizedBaseUrl: String = baseUrl.trimEnd('/')

  suspend fun fetchRepositoryTree(
    repoIdOrUrl: String,
    revision: String? = DEFAULT_REVISION,
    token: String? = null,
  ): Result<List<HuggingFaceTreeEntry>> = withContext(Dispatchers.IO) {
    try {
      val repoId = parseRepoId(repoIdOrUrl)
      val cleanRevision = parseRevision(revision)
      val cleanToken = token?.trim()?.takeIf { it.isNotEmpty() }

      val collected = mutableListOf<HuggingFaceTreeEntry>()
      var nextUrl: String? = buildTreeApiUrl(repoId, cleanRevision)
      var pageGuard = 0

      while (nextUrl != null && pageGuard < MAX_TREE_PAGES) {
        coroutineContext.ensureActive()
        pageGuard += 1
        val (body, linkHeader) = executeTreeRequest(
          urlString = nextUrl,
          repoId = repoId,
          revision = cleanRevision,
          token = cleanToken,
        )
        collected += parseTreeJson(body)
        nextUrl = parseNextLinkHeader(linkHeader)
      }

      val distinct = collected.distinctBy { it.path }
      Result.success(distinct)
    } catch (e: HuggingFaceClientException) {
      Result.failure(
        HuggingFaceClientException(
          kind = e.kind,
          message = HfTokenStore.redactToken(e.message ?: "خطا در ارتباط با هاگینگ‌فیس.", token),
          httpCode = e.httpCode,
        )
      )
    } catch (t: Throwable) {
      val safeMsg = HfTokenStore.redactToken(
        mapNetworkError(t, token),
        token,
      )
      Result.failure(
        HuggingFaceClientException(
          kind = HuggingFaceClientException.Kind.NETWORK,
          message = safeMsg,
        )
      )
    }
  }

  fun openFileDownloadStream(
    repoId: String,
    revision: String,
    remotePath: String,
    token: String?,
    resumeFromByte: Long = 0L,
  ): HuggingFaceDownloadStream {
    val cleanRepoId = parseRepoId(repoId)
    val cleanRevision = parseRevision(revision)
    if (!isSafeRelativePath(remotePath)) {
      throw HuggingFaceClientException(
        kind = HuggingFaceClientException.Kind.INVALID_INPUT,
        message = "مسیر فایل غیرمجاز است: $remotePath",
      )
    }
    val initialUrl = buildFileDownloadUrl(cleanRepoId, cleanRevision, remotePath)
    val cleanToken = token?.trim()?.takeIf { it.isNotEmpty() }
    return openWithManualRedirects(
      initialUrl = initialUrl,
      repoId = cleanRepoId,
      revision = cleanRevision,
      token = cleanToken,
      resumeFromByte = resumeFromByte,
    )
  }

  fun buildTreeApiUrl(repoId: String, revision: String): String {
    val cleanRepo = parseRepoId(repoId)
    val cleanRev = parseRevision(revision)
    return "$normalizedBaseUrl/api/models/$cleanRepo/tree/${encodeSegment(cleanRev)}?recursive=1"
  }

  fun buildFileDownloadUrl(repoId: String, revision: String, remotePath: String): String {
    val cleanRepo = parseRepoId(repoId)
    val cleanRev = parseRevision(revision)
    if (!isSafeRelativePath(remotePath)) {
      throw HuggingFaceClientException(
        kind = HuggingFaceClientException.Kind.INVALID_INPUT,
        message = "مسیر فایل غیرمجاز است: $remotePath",
      )
    }
    val encodedPath = remotePath.trimStart('/')
      .split('/')
      .filter { it.isNotEmpty() }
      .joinToString("/") { encodeSegment(it) }
    return "$normalizedBaseUrl/$cleanRepo/resolve/${encodeSegment(cleanRev)}/$encodedPath"
  }

  private fun executeTreeRequest(
    urlString: String,
    repoId: String,
    revision: String,
    token: String?,
  ): Pair<String, String?> {
    var currentUrl = urlString
    var redirects = 0

    while (true) {
      val url = URL(currentUrl)
      validateTargetHostForInitialOrApi(url.host, isRedirect = redirects > 0)
      val conn = (url.openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        instanceFollowRedirects = false
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        setRequestProperty("Accept", "application/json")
        setRequestProperty("User-Agent", USER_AGENT)
        if (token != null && shouldSendAuthHeader(url.host)) {
          setRequestProperty("Authorization", "Bearer $token")
        }
      }

      try {
        val code = conn.responseCode
        if (code in REDIRECT_CODES) {
          val location = conn.getHeaderField("Location")
          conn.disconnect()
          if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
            throw HuggingFaceClientException(
              kind = HuggingFaceClientException.Kind.NETWORK,
              message = "تغییر مسیر نامعتبر هنگام دریافت فهرست فایل‌ها از هاگینگ‌فیس.",
            )
          }
          currentUrl = URI(currentUrl).resolve(location).toString()
          redirects += 1
          continue
        }

        if (code == HttpURLConnection.HTTP_OK) {
          val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
          val linkHeader = conn.getHeaderField("Link")
          return body to linkHeader
        }

        throw mapHttpFailure(code, repoId, revision)
      } finally {
        conn.disconnect()
      }
    }
  }

  private fun openWithManualRedirects(
    initialUrl: String,
    repoId: String,
    revision: String,
    token: String?,
    resumeFromByte: Long,
  ): HuggingFaceDownloadStream {
    var currentUrl = initialUrl
    var redirects = 0

    while (true) {
      val url = URL(currentUrl)
      validateTargetHostForInitialOrApi(url.host, isRedirect = redirects > 0)
      val conn = (url.openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        instanceFollowRedirects = false
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        setRequestProperty("User-Agent", USER_AGENT)
        if (resumeFromByte > 0L) {
          setRequestProperty("Range", "bytes=$resumeFromByte-")
        }
        // Only send Hugging Face token to Hugging Face domains (never leak to S3/CDN redirects)
        if (token != null && shouldSendAuthHeader(url.host)) {
          setRequestProperty("Authorization", "Bearer $token")
        }
      }

      val code = try {
        conn.responseCode
      } catch (t: Throwable) {
        conn.disconnect()
        throw HuggingFaceClientException(
          kind = HuggingFaceClientException.Kind.NETWORK,
          message = mapNetworkError(t, token),
          cause = t,
        )
      }

      if (code in REDIRECT_CODES) {
        val location = conn.getHeaderField("Location")
        conn.disconnect()
        if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
          throw HuggingFaceClientException(
            kind = HuggingFaceClientException.Kind.NETWORK,
            message = "تغییر مسیر نامعتبر یا بیش از حد هنگام دریافت فایل از هاگینگ‌فیس.",
          )
        }
        currentUrl = URI(currentUrl).resolve(location).toString()
        redirects += 1
        continue
      }

      if (code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
        if (code == HttpURLConnection.HTTP_OK && resumeFromByte > 0L) {
          conn.disconnect()
          throw HuggingFaceClientException(
            kind = HuggingFaceClientException.Kind.SERVER,
            message = CONTENT_RANGE_MISMATCH_MESSAGE,
            httpCode = HttpURLConnection.HTTP_PARTIAL,
          )
        }
        val contentLen = conn.getHeaderFieldLong("Content-Length", -1L)
        val totalExpected = if (code == HttpURLConnection.HTTP_PARTIAL) {
          val parsedRange = parseContentRange(conn.getHeaderField("Content-Range"))
          if (resumeFromByte > 0L && (parsedRange == null || parsedRange.start != resumeFromByte)) {
            conn.disconnect()
            throw HuggingFaceClientException(
              kind = HuggingFaceClientException.Kind.SERVER,
              message = CONTENT_RANGE_MISMATCH_MESSAGE,
              httpCode = HttpURLConnection.HTTP_PARTIAL,
            )
          }
          if (resumeFromByte == 0L && parsedRange != null && parsedRange.start != 0L) {
            conn.disconnect()
            throw HuggingFaceClientException(
              kind = HuggingFaceClientException.Kind.SERVER,
              message = CONTENT_RANGE_MISMATCH_MESSAGE,
              httpCode = HttpURLConnection.HTTP_PARTIAL,
            )
          }
          parsedRange?.total
            ?: if (contentLen >= 0L) resumeFromByte + contentLen else null
        } else {
          if (contentLen >= 0L) contentLen else null
        }
        val shaHeader = extractSha256FromHeaders(conn)
        return HuggingFaceDownloadStream(
          inputStream = conn.inputStream,
          statusCode = code,
          contentLength = contentLen,
          totalExpectedBytes = totalExpected,
          responseSha256 = shaHeader,
          connection = conn,
        )
      }

      if (code == 416) {
        conn.disconnect()
        throw HuggingFaceClientException(
          kind = HuggingFaceClientException.Kind.SERVER,
          message = "بازهٔ ادامهٔ دانلود (Range) با فایل سرور هم‌خوانی ندارد؛ دریافت از ابتدا تکرار می‌شود.",
          httpCode = 416,
        )
      }

      conn.disconnect()
      throw mapHttpFailure(code, repoId, revision)
    }
  }

  private fun validateTargetHostForInitialOrApi(host: String?, isRedirect: Boolean) {
    val cleanHost = host?.lowercase().orEmpty()
    if (cleanHost.isEmpty()) {
      throw HuggingFaceClientException(
        kind = HuggingFaceClientException.Kind.INVALID_INPUT,
        message = "آدرس میزبان معتبر نیست.",
      )
    }
    if (allowLoopbackForTests && (cleanHost == "127.0.0.1" || cleanHost == "localhost" || cleanHost == "::1")) {
      return
    }
    if (!isRedirect && !isHuggingFaceHost(cleanHost)) {
      throw HuggingFaceClientException(
        kind = HuggingFaceClientException.Kind.INVALID_INPUT,
        message = "اتصال فقط به دامنهٔ هاگینگ‌فیس (huggingface.co) مجاز است.",
      )
    }
  }

  private fun shouldSendAuthHeader(host: String?): Boolean {
    val cleanHost = host?.lowercase().orEmpty()
    if (allowLoopbackForTests && (cleanHost == "127.0.0.1" || cleanHost == "localhost")) {
      return true
    }
    return isHuggingFaceHost(cleanHost)
  }

  private fun mapHttpFailure(code: Int, repoId: String, revision: String): HuggingFaceClientException {
    return when (code) {
      HttpURLConnection.HTTP_UNAUTHORIZED -> HuggingFaceClientException(
        kind = HuggingFaceClientException.Kind.UNAUTHORIZED,
        message = "توکن هاگینگ‌فیس نامعتبر یا منقضی است (خطای ۴۰۱). لطفاً توکن خواندن معتبر وارد کنید.",
        httpCode = code,
      )
      HttpURLConnection.HTTP_FORBIDDEN -> HuggingFaceClientException(
        kind = HuggingFaceClientException.Kind.FORBIDDEN_GATED,
        message = "دسترسی به مخزن «$repoId» رد شد (خطای ۴۰۳). این مخزن محدود (gated) است؛ مطمئن شوید با حساب خود شرایط مخزن را در سایت هاگینگ‌فیس پذیرفته‌اید و توکن مجوز خواندن دارد.",
        httpCode = code,
      )
      HttpURLConnection.HTTP_NOT_FOUND -> HuggingFaceClientException(
        kind = HuggingFaceClientException.Kind.NOT_FOUND,
        message = "مخزن «$repoId» یا نسخهٔ «$revision» در هاگینگ‌فیس یافت نشد (خطای ۴۰۴). شناسه، شاخه یا نیاز به توکن را بررسی کنید.",
        httpCode = code,
      )
      429 -> HuggingFaceClientException(
        kind = HuggingFaceClientException.Kind.RATE_LIMITED,
        message = "محدودیت موقت درخواست‌های هاگینگ‌فیس (خطای ۴۲۹). لحظاتی صبر کرده و دوباره تلاش کنید.",
        httpCode = code,
      )
      in 500..599 -> HuggingFaceClientException(
        kind = HuggingFaceClientException.Kind.SERVER,
        message = "خطای موقت سرور هاگینگ‌فیس (کد $code). لطفاً دوباره تلاش کنید.",
        httpCode = code,
      )
      else -> HuggingFaceClientException(
        kind = HuggingFaceClientException.Kind.SERVER,
        message = "درخواست از هاگینگ‌فیس با خطای غیرمنتظره مواجه شد (کد $code).",
        httpCode = code,
      )
    }
  }

  private fun mapNetworkError(t: Throwable, token: String?): String {
    val msg = when (t) {
      is UnknownHostException -> "اتصال اینترنت برقرار نیست یا دامنهٔ هاگینگ‌فیس در دسترس نیست."
      is SocketTimeoutException -> "زمان انتظار برای پاسخ سرور هاگینگ‌فیس به پایان رسید."
      is IOException -> "خطای شبکه هنگام ارتباط با هاگینگ‌فیس. اتصال اینترنت خود را بررسی کنید."
      else -> "خطای شبکه هنگام دریافت اطلاعات از هاگینگ‌فیس."
    }
    return HfTokenStore.redactToken(msg, token)
  }

  private fun parseNextLinkHeader(linkHeader: String?): String? {
    if (linkHeader.isNullOrBlank()) return null
    val parts = linkHeader.split(',')
    for (part in parts) {
      if (part.contains("rel=\"next\"") || part.contains("rel='next'")) {
        val start = part.indexOf('<')
        val end = part.indexOf('>')
        if (start >= 0 && end > start + 1) {
          return part.substring(start + 1, end).trim()
        }
      }
    }
    return null
  }

  private fun extractSha256FromHeaders(conn: HttpURLConnection): String? {
    val candidates = listOfNotNull(
      conn.getHeaderField("X-Linked-ETag"),
      conn.getHeaderField("ETag"),
    )
    for (raw in candidates) {
      val cleaned = raw.trim()
        .removePrefix("W/")
        .trim('"', ' ')
        .lowercase()
      if (isValidSha256Hex(cleaned)) return cleaned
    }
    return null
  }

  internal data class ParsedContentRange(
    val start: Long,
    val end: Long,
    val total: Long?,
  )

  private fun parseContentRange(header: String?): ParsedContentRange? {
    if (header.isNullOrBlank()) return null
    val match = CONTENT_RANGE_REGEX.matchEntire(header) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    val totalToken = match.groupValues[3]
    val total = if (totalToken == "*") {
      null
    } else {
      totalToken.toLongOrNull() ?: return null
    }
    if (start < 0L || end < start) return null
    if (total != null && end >= total) return null
    return ParsedContentRange(start = start, end = end, total = total)
  }

  companion object {
    const val DEFAULT_BASE_URL = "https://huggingface.co"
    const val DEFAULT_REPO_ID = "mehdi-hf/cilla-mini"
    const val DEFAULT_REVISION = "main"
    const val CONTENT_RANGE_MISMATCH_MESSAGE =
      "نقطهٔ شروع واقعی در Content-Range با درخواست Range هم‌خوان نیست؛ دانلود این فایل از ابتدا تکرار می‌شود."

    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 5
    private const val MAX_TREE_PAGES = 20
    private const val USER_AGENT = "KetabkhanAndroid/1.0"

    private val REDIRECT_CODES = setOf(
      HttpURLConnection.HTTP_MOVED_PERM,
      HttpURLConnection.HTTP_MOVED_TEMP,
      HttpURLConnection.HTTP_SEE_OTHER,
      307,
      308,
    )

    private val REPO_SEGMENT_REGEX = Regex("^[A-Za-z0-9._-]+$")
    private val REVISION_REGEX = Regex("^[A-Za-z0-9._-]+$")
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val CONTENT_RANGE_REGEX = Regex("^\\s*bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)\\s*$", RegexOption.IGNORE_CASE)

    fun isContentRangeMismatch(error: Throwable?): Boolean {
      return error is HuggingFaceClientException &&
        error.kind == HuggingFaceClientException.Kind.SERVER &&
        error.httpCode == HttpURLConnection.HTTP_PARTIAL &&
        error.message == CONTENT_RANGE_MISMATCH_MESSAGE
    }

    fun parseRepoId(rawInput: String): String {
      val trimmed = rawInput.trim()
      if (trimmed.isEmpty()) {
        throw HuggingFaceClientException(
          kind = HuggingFaceClientException.Kind.INVALID_INPUT,
          message = "شناسه یا لینک مخزن هاگینگ‌فیس را وارد کنید (مثلاً mehdi-hf/cilla-mini).",
        )
      }

      val normalizedPath = if (
        trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("huggingface.co/", ignoreCase = true) ||
        trimmed.startsWith("www.huggingface.co/", ignoreCase = true)
      ) {
        val withScheme = if (trimmed.startsWith("http", ignoreCase = true)) trimmed else "https://$trimmed"
        val uri = runCatching { URI(withScheme) }.getOrElse {
          throw HuggingFaceClientException(
            kind = HuggingFaceClientException.Kind.INVALID_INPUT,
            message = "لینک مخزن هاگینگ‌فیس نامعتبر است.",
          )
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host != "huggingface.co" && host != "www.huggingface.co") {
          throw HuggingFaceClientException(
            kind = HuggingFaceClientException.Kind.INVALID_INPUT,
            message = "فقط لینک یا شناسهٔ مخازن دامنهٔ huggingface.co پشتیبانی می‌شود.",
          )
        }
        uri.path.orEmpty()
      } else {
        trimmed
      }

      val rawSegments = normalizedPath
        .trim('/')
        .split('/')
        .filter { it.isNotBlank() }

      val segments = if (rawSegments.firstOrNull()?.equals("models", ignoreCase = true) == true) {
        rawSegments.drop(1)
      } else {
        rawSegments
      }

      if (segments.size < 2) {
        throw HuggingFaceClientException(
          kind = HuggingFaceClientException.Kind.INVALID_INPUT,
          message = "قالب شناسهٔ مخزن باید به‌صورت «مالک/نام-مخزن» باشد (مثلاً mehdi-hf/cilla-mini).",
        )
      }

      val owner = segments[0]
      val repo = segments[1]
      if (!isValidRepoSegment(owner) || !isValidRepoSegment(repo)) {
        throw HuggingFaceClientException(
          kind = HuggingFaceClientException.Kind.INVALID_INPUT,
          message = "شناسهٔ مخزن دارای کاراکترهای غیرمجاز است.",
        )
      }
      return "$owner/$repo"
    }

    fun parseRevision(rawRevision: String?): String {
      val trimmed = rawRevision?.trim().orEmpty()
      if (trimmed.isEmpty()) return DEFAULT_REVISION
      if (trimmed == "." || trimmed == ".." || trimmed.contains("..") || !REVISION_REGEX.matches(trimmed)) {
        throw HuggingFaceClientException(
          kind = HuggingFaceClientException.Kind.INVALID_INPUT,
          message = "مقدار revision یا commit sha معتبر نیست.",
        )
      }
      return trimmed
    }

    fun parseTreeJson(jsonText: String): List<HuggingFaceTreeEntry> {
      val trimmed = jsonText.trim()
      if (!trimmed.startsWith("[")) {
        throw HuggingFaceClientException(
          kind = HuggingFaceClientException.Kind.INVALID_RESPONSE,
          message = "پاسخ دریافتی از API هاگینگ‌فیس ساختار JSON فهرست فایل‌ها را ندارد.",
        )
      }
      val array = try {
        JSONArray(trimmed)
      } catch (t: Throwable) {
        throw HuggingFaceClientException(
          kind = HuggingFaceClientException.Kind.INVALID_RESPONSE,
          message = "ساختار JSON درخت فایل‌های مخزن نامعتبر است.",
          cause = t,
        )
      }

      val entries = mutableListOf<HuggingFaceTreeEntry>()
      for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        if (!obj.optString("type").equals("file", ignoreCase = true)) continue
        val path = obj.optString("path").trim()
        if (path.isEmpty()) continue
        if (!isSafeRelativePath(path)) {
          throw HuggingFaceClientException(
            kind = HuggingFaceClientException.Kind.INVALID_RESPONSE,
            message = "مسیر فایل ناامن در پاسخ مخزن شناسایی شد: $path",
          )
        }

        val lfsObj: JSONObject? = obj.optJSONObject("lfs")
        val lfsSize = lfsObj?.optLong("size", -1L) ?: -1L
        val rawSize = obj.optLong("size", 0L).coerceAtLeast(0L)
        val resolvedSize = if (lfsSize >= 0L) lfsSize else rawSize

        val lfsSha = lfsObj?.optString("sha256")?.takeIf { isValidSha256Hex(it) }
          ?: lfsObj?.optString("oid")?.takeIf { isValidSha256Hex(it) }
        val xetHash = obj.optString("xetHash")
          .takeIf { it.isNotBlank() && it != "null" }
          ?: obj.optJSONObject("xet")?.optString("hash")?.takeIf { it.isNotBlank() && it != "null" }
        val gitOid = obj.optString("oid").takeIf { it.isNotBlank() && it != "null" }

        entries += HuggingFaceTreeEntry(
          path = path,
          sizeBytes = resolvedSize,
          sha256 = lfsSha?.lowercase(),
          xetHash = xetHash,
          gitOid = gitOid,
        )
      }
      return entries
    }

    fun isSafeRelativePath(path: String): Boolean {
      if (path.isBlank()) return false
      if (path.startsWith("/") || path.startsWith("\\")) return false
      if (path.length >= 2 && path[1] == ':') return false
      if (path.contains('\u0000') || path.contains('\\')) return false
      val segments = path.split('/')
      return segments.none { it.isEmpty() || it == "." || it == ".." }
    }

    fun isValidSha256Hex(value: String?): Boolean {
      return value != null && SHA256_REGEX.matches(value.trim())
    }

    fun isHuggingFaceHost(host: String): Boolean {
      val clean = host.lowercase()
      return clean == "huggingface.co" ||
        clean.endsWith(".huggingface.co") ||
        clean == "hf.co" ||
        clean.endsWith(".hf.co")
    }

    private fun isValidRepoSegment(seg: String): Boolean {
      return seg != "." && seg != ".." && !seg.contains("..") && REPO_SEGMENT_REGEX.matches(seg)
    }

    private fun encodeSegment(segment: String): String {
      return URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
    }
  }
}
