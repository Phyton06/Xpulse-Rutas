package mx.xpulse.rutas

import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeParseException

internal data class BetaReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val size: Long? = null,
)

internal data class BetaRelease(
    val tagName: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val publishedAt: String,
    val assets: List<BetaReleaseAsset>,
)

internal data class BetaUpdateCandidate(
    val versionName: String,
    val apk: BetaReleaseAsset,
    val checksum: BetaReleaseAsset,
)

internal data class BetaApkMetadata(
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val signingCertificateSha256: Set<String>,
    val minSdkVersion: Int,
)

internal object BetaUpdatePolicy {
    private const val OWNER = "Phyton06"
    private const val REPOSITORY = "Xpulse-Rutas"
    private val betaTag = Regex("v(\\d+\\.\\d+\\.\\d+-beta\\.\\d+)")
    private val sha256Line = Regex("([0-9a-fA-F]{64})(?:[ \\t]+[^\\r\\n]+)?")

    fun orderedCandidates(
        releases: List<BetaRelease>,
        installedVersionName: String?,
        retainedVersionName: String? = null,
    ): List<BetaUpdateCandidate> = releases
        .asSequence()
        .filter { !it.draft && it.prerelease }
        .mapNotNull { release -> candidateFor(release, installedVersionName, retainedVersionName) }
        .sortedByDescending { it.publishedAt }
        .map { it.candidate }
        .toList()

    fun isTrustedDownloadUrl(url: String, allowedHosts: Set<String>): Boolean =
        parseUri(url)?.let { isTrustedDownloadUri(it, allowedHosts) } == true

    fun resolveDownloadRedirect(current: String, location: String, allowedHosts: Set<String>): String? {
        if (location.isEmpty()) return null
        val reference = parseUri(location) ?: return null
        if (location.startsWith("//") && reference.rawAuthority == null) return null
        val base = parseUri(current) ?: return null
        val target = base.resolve(reference)
        return target.takeIf { isTrustedDownloadUri(it, allowedHosts) }?.toString()
    }

    fun isRetryableHttpStatus(status: Int, rateLimited: Boolean = false): Boolean =
        status == 408 || status == 429 || status in 500..599 || (status == 403 && rateLimited)

    fun parseSha256(contents: String): String? {
        val singleLine = contents.removeSuffix("\n").removeSuffix("\r")
        if (singleLine.isEmpty() || '\n' in singleLine || '\r' in singleLine) return null
        return sha256Line.matchEntire(singleLine)?.groupValues?.get(1)?.lowercase()
    }

    fun matchesSha256(input: InputStream, expectedSha256: String, checkpoint: () -> Unit = {}): Boolean {
        if (!expectedSha256.matches(Regex("[0-9a-fA-F]{64}"))) return false
        val digest = MessageDigest.getInstance("SHA-256")
        input.use { stream ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                checkpoint()
                val count = stream.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().toLowerHex()
        return MessageDigest.isEqual(
            actual.lowercase().toByteArray(Charsets.US_ASCII),
            expectedSha256.lowercase().toByteArray(Charsets.US_ASCII),
        )
    }

    fun isCompatibleApk(
        candidate: BetaUpdateCandidate,
        expectedPackageName: String,
        installedVersionCode: Long,
        installedSignerSha256: Set<String>,
        apk: BetaApkMetadata,
        deviceApiLevel: Int,
        retainedVersionCode: Long = installedVersionCode,
    ): Boolean = isCompatibleApk(
        candidate.versionName,
        expectedPackageName,
        maxOf(installedVersionCode, retainedVersionCode),
        installedSignerSha256,
        apk,
        deviceApiLevel,
    )

    fun isCompatibleApk(
        candidateVersionName: String,
        expectedPackageName: String,
        installedVersionCode: Long,
        installedSignerSha256: Set<String>,
        apk: BetaApkMetadata,
        deviceApiLevel: Int,
    ): Boolean {
        val installedSigners = installedSignerSha256.normalizedDigests() ?: return false
        val candidateSigners = apk.signingCertificateSha256.normalizedDigests() ?: return false
        return apk.minSdkVersion in 1..deviceApiLevel &&
            apk.packageName == expectedPackageName &&
            apk.versionName == candidateVersionName &&
            apk.versionCode > installedVersionCode &&
            installedSigners.isNotEmpty() &&
            installedSigners == candidateSigners
    }

    fun sha256Hex(content: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(content).toLowerHex()

    private fun candidateFor(
        release: BetaRelease,
        installedVersionName: String?,
        retainedVersionName: String?,
    ): PublishedCandidate? {
        val tagMatch = betaTag.matchEntire(release.tagName) ?: return null
        val versionName = tagMatch.groupValues[1]
        if (versionName == installedVersionName || versionName == retainedVersionName) return null
        val publishedAt = try {
            Instant.parse(release.publishedAt)
        } catch (_: DateTimeParseException) {
            return null
        }
        val apkName = "xpulse-rutas-$versionName.apk"
        val checksumName = "$apkName.sha256"
        val apkAssets = release.assets.filter { it.name == apkName }
        val checksumAssets = release.assets.filter { it.name == checksumName }
        if (apkAssets.size != 1 || checksumAssets.size != 1) return null
        val apk = apkAssets.single()
        val checksum = checksumAssets.single()
        if (!isReleaseAssetUrl(apk.downloadUrl, release.tagName, apkName) ||
            !isReleaseAssetUrl(checksum.downloadUrl, release.tagName, checksumName)
        ) return null
        return PublishedCandidate(
            publishedAt = publishedAt,
            candidate = BetaUpdateCandidate(versionName, apk, checksum),
        )
    }

    private fun isReleaseAssetUrl(url: String, tagName: String, assetName: String): Boolean {
        val uri = parseUri(url) ?: return false
        return isTrustedDownloadUri(uri, setOf("github.com")) && uri.rawQuery == null &&
            uri.rawPath == "/$OWNER/$REPOSITORY/releases/download/$tagName/$assetName"
    }

    private fun parseUri(url: String): URI? = try {
        URI(url)
    } catch (_: java.net.URISyntaxException) {
        null
    }

    private fun isTrustedDownloadUri(uri: URI, allowedHosts: Set<String>): Boolean {
        val host = uri.host ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && host.lowercase() in allowedHosts &&
            uri.rawFragment == null && (uri.rawAuthority == host || uri.rawAuthority == "$host:443")
    }

    private fun Set<String>.normalizedDigests(): Set<String>? {
        if (isEmpty() || any { !it.matches(Regex("[0-9a-fA-F]{64}")) }) return null
        return mapTo(linkedSetOf()) { it.lowercase() }
    }

    private fun ByteArray.toLowerHex(): String {
        val hex = "0123456789abcdef"
        val chars = CharArray(size * 2)
        forEachIndexed { index, byte ->
            val value = byte.toInt() and 0xff
            chars[index * 2] = hex[value ushr 4]
            chars[index * 2 + 1] = hex[value and 0x0f]
        }
        return String(chars)
    }

    private data class PublishedCandidate(
        val publishedAt: Instant,
        val candidate: BetaUpdateCandidate,
    )
}
