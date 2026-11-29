package mx.xpulse.rutas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class BetaUpdatePolicyTest {
    @Test
    fun selectsNewestPublishedBetaWithTheExactApkAndChecksumPair() {
        val older = release("v0.2.0-beta.1", "2026-11-20T10:00:00Z")
        val newer = release("v0.2.0-beta.2", "2026-11-22T10:00:00Z")
        val stable = release("v0.2.0", "2026-11-23T10:00:00Z", prerelease = false)
        val draft = release("v0.3.0-beta.1", "2026-11-24T10:00:00Z", draft = true)

        val candidate = BetaUpdatePolicy.orderedCandidates(
            listOf(older, stable, draft, newer),
            installedVersionName = "0.1.0-beta.1",
        )

        assertEquals(listOf("0.2.0-beta.2", "0.2.0-beta.1"), candidate.map { it.versionName })
        val newest = candidate.first()
        assertEquals("xpulse-rutas-0.2.0-beta.2.apk", newest.apk.name)
        assertEquals("xpulse-rutas-0.2.0-beta.2.apk.sha256", newest.checksum.name)
    }

    @Test
    fun rejectsWrongChannelTagsAssetPairsAndUntrustedUrls() {
        val wrongChecksum = release(
            tag = "v0.3.0-beta.1",
            publishedAt = "2026-11-25T10:00:00Z",
            checksumName = "unrelated.apk.sha256",
        )
        val wrongHost = release(
            tag = "v0.4.0-beta.1",
            publishedAt = "2026-11-26T10:00:00Z",
            host = "example.invalid",
        )
        val malformedTag = release("beta-latest", "2026-11-27T10:00:00Z")

        val candidate = BetaUpdatePolicy.orderedCandidates(
            listOf(wrongChecksum, wrongHost, malformedTag),
            installedVersionName = "0.1.0-beta.1",
        )

        assertTrue(candidate.isEmpty())
    }

    @Test
    fun doesNotOfferTheAlreadyInstalledVersion() {
        assertTrue(
            BetaUpdatePolicy.orderedCandidates(
                listOf(release("v0.1.0-beta.1", "2026-11-20T10:00:00Z")),
                installedVersionName = "0.1.0-beta.1",
            ).isEmpty(),
        )
    }

    @Test
    fun parsesOnlyOneSha256DigestAndIgnoresTheShaSumFilename() {
        val digest = "a".repeat(64)

        assertEquals(digest, BetaUpdatePolicy.parseSha256("$digest  /tmp/xpulse-rutas.apk\n"))
        assertEquals(digest, BetaUpdatePolicy.parseSha256("$digest\n"))
        assertNull(BetaUpdatePolicy.parseSha256(""))
        assertNull(BetaUpdatePolicy.parseSha256("not-a-digest  /tmp/file"))
        assertNull(BetaUpdatePolicy.parseSha256("$digest\n${"b".repeat(64)}  second.apk"))
    }

    @Test
    fun verifiesTheDownloadedApkDigestFromAStream() {
        val content = "abc".toByteArray()
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

        assertTrue(BetaUpdatePolicy.matchesSha256(ByteArrayInputStream(content), expected))
        assertFalse(BetaUpdatePolicy.matchesSha256(ByteArrayInputStream(content), "c".repeat(64)))
        assertFalse(BetaUpdatePolicy.matchesSha256(ByteArrayInputStream(content), "invalid"))
    }

    @Test(expected = CancellationException::class)
    fun abortsHashingAtAStopCheckpoint() {
        val input = ByteArrayInputStream(ByteArray(64 * 1024))
        val expected = BetaUpdatePolicy.sha256Hex(ByteArray(64 * 1024))
        BetaUpdatePolicy.matchesSha256(input, expected) {
            if (input.available() < 64 * 1024) throw CancellationException("Stopped after first buffer")
        }
    }

    @Test
    fun acceptsOnlyHigherSamePackageApkWithMatchingTagAndSigningCertificate() {
        val candidate = BetaUpdatePolicy.orderedCandidates(
            listOf(release("v0.2.0-beta.1", "2026-11-22T10:00:00Z")),
            installedVersionName = "0.1.0-beta.1",
        ).single()
        val valid = apk(versionName = "0.2.0-beta.1", versionCode = 35)

        assertTrue(BetaUpdatePolicy.isCompatibleApk(candidate, PACKAGE, 34, setOf(SIGNER), valid, deviceApiLevel = 35))
        assertFalse(BetaUpdatePolicy.isCompatibleApk(candidate, PACKAGE, 35, setOf(SIGNER), valid, deviceApiLevel = 35))
        assertFalse(BetaUpdatePolicy.isCompatibleApk(candidate, PACKAGE, 36, setOf(SIGNER), valid.copy(versionCode = 35), deviceApiLevel = 35))
        assertFalse(BetaUpdatePolicy.isCompatibleApk(candidate, PACKAGE, 34, setOf(SIGNER), valid.copy(packageName = "other.package"), deviceApiLevel = 35))
        assertFalse(BetaUpdatePolicy.isCompatibleApk(candidate, PACKAGE, 34, setOf(SIGNER), valid.copy(versionName = "0.2.0-beta.2"), deviceApiLevel = 35))
        assertFalse(BetaUpdatePolicy.isCompatibleApk(candidate, PACKAGE, 34, setOf(SIGNER), valid.copy(signingCertificateSha256 = setOf("b".repeat(64))), deviceApiLevel = 35))
        assertFalse(BetaUpdatePolicy.isCompatibleApk(candidate, PACKAGE, 34, emptySet(), valid, deviceApiLevel = 35))
        assertFalse(BetaUpdatePolicy.isCompatibleApk(candidate, PACKAGE, 34, setOf(SIGNER), valid.copy(minSdkVersion = 36), deviceApiLevel = 35))
        assertFalse(BetaUpdatePolicy.isCompatibleApk(candidate, PACKAGE, 34, setOf(SIGNER), valid.copy(minSdkVersion = 0), deviceApiLevel = 35))
    }

    @Test
    fun ordersPublishedCandidatesAndKeepsSearchingPastIncompatibleApks() {
        val installed = "0.1.0-beta.1"
        val retained = "0.2.0-beta.9"
        val releases = listOf(
            release("v0.3.0-beta.1", "2026-11-22T11:00:00+01:00"),
            release("v0.4.0-beta.1", "2026-11-22T10:30:00Z"),
            release("v0.5.0-beta.1", "2026-11-22T11:00:00Z"),
            release("v0.6.0-beta.1", "not-a-date"),
            release("v0.7.0-beta.1", "2026-11-22T12:00:00Z", checksumName = "wrong.sha256"),
            release("v$retained", "2026-11-20T10:00:00Z"),
            release("v$installed", "2026-11-19T10:00:00Z"),
        )
        val candidates = BetaUpdatePolicy.orderedCandidates(releases, installed, retained)
        assertEquals(listOf("0.5.0-beta.1", "0.4.0-beta.1", "0.3.0-beta.1"), candidates.map { it.versionName })
        val archives = mapOf(
            "0.5.0-beta.1" to apk("0.5.0-beta.1", 40).copy(minSdkVersion = 36),
            "0.4.0-beta.1" to apk("0.4.0-beta.1", 35), // Newer than installed, but a downgrade from retained.
            "0.3.0-beta.1" to apk("0.3.0-beta.1", 38),
        )
        val compatible = candidates.firstOrNull {
            BetaUpdatePolicy.isCompatibleApk(
                it, PACKAGE, 34, setOf(SIGNER), archives.getValue(it.versionName), 35, retainedVersionCode = 36,
            )
        }
        assertEquals("0.3.0-beta.1", compatible?.versionName)
    }

    @Test
    fun requiresLiteralReleasePathAndCanonicalAuthority() {
        val release = release("v0.2.0-beta.1", "2026-11-22T10:00:00Z")
        val original = release.assets.first()
        val rejected = listOf(
            original.downloadUrl.replace("/releases/", "/%72eleases/"),
            original.downloadUrl.replace("/download/", "/download%2F"),
            original.downloadUrl.replace("/releases/", "/x/../releases/"),
            original.downloadUrl.replace("github.com", "github.com:"),
            original.downloadUrl.replace("github.com", "user@github.com"),
            original.downloadUrl + "?query",
            original.downloadUrl + "#fragment",
        )
        for (url in rejected) {
            val altered = release.copy(assets = listOf(original.copy(downloadUrl = url), release.assets.last()))
            assertTrue(url, BetaUpdatePolicy.orderedCandidates(listOf(altered), "0.1.0-beta.1").isEmpty())
        }
    }

    @Test
    fun redirectAuthorityAllowsSignedQueriesButRejectsAmbiguousTargets() {
        val hosts = setOf("release-assets.githubusercontent.com")
        val host = hosts.single()
        assertTrue(BetaUpdatePolicy.isTrustedDownloadUrl("https://$host/asset?token=a%2Fb", hosts))
        assertTrue(BetaUpdatePolicy.isTrustedDownloadUrl("https://${host.uppercase()}:443/asset", hosts))
        for (url in listOf(
            "http://$host/asset", "https://$host:444/asset", "https://$host:/asset",
            "https://$host:0443/asset", "https://@$host/asset", "https://$host./asset",
            "https://$host@other.invalid/asset", "https://other.invalid/asset", "https://$host/asset#fragment",
            "https://%72elease-assets.githubusercontent.com/asset",
        )) assertFalse(url, BetaUpdatePolicy.isTrustedDownloadUrl(url, hosts))

        val origin = "https://github.com/Phyton06/Xpulse-Rutas/releases/download/tag/update.apk"
        val asset = "https://$host/asset?token=a%2Fb"
        assertEquals(asset, BetaUpdatePolicy.resolveDownloadRedirect(origin, asset, hosts))
        assertEquals(asset, BetaUpdatePolicy.resolveDownloadRedirect(asset, "/asset?token=a%2Fb", hosts))
        assertNull(BetaUpdatePolicy.resolveDownloadRedirect(origin, "/asset", hosts))
        assertNull(BetaUpdatePolicy.resolveDownloadRedirect(asset, "///asset", hosts))
        assertNull(BetaUpdatePolicy.resolveDownloadRedirect(origin, "//user@$host:443/asset", hosts))
    }

    @Test
    fun retriesOnlyTransientHttpFailuresAndRateLimits() {
        for (status in listOf(408, 429, 500, 503, 599)) {
            assertTrue("status $status", BetaUpdatePolicy.isRetryableHttpStatus(status))
        }
        for (status in listOf(200, 302, 401, 403, 404, 410, 422)) {
            assertFalse("status $status", BetaUpdatePolicy.isRetryableHttpStatus(status))
        }
        assertTrue(BetaUpdatePolicy.isRetryableHttpStatus(403, rateLimited = true))
    }

    @Test
    fun stopWinsBeforePublicationAndPreventsItsEffects() {
        val run = BetaUpdateJobRun()
        run.cancel()

        var published = false
        assertThrows(CancellationException::class.java) { run.publish { published = true } }
        assertTrue(run.isCancelled)
        assertFalse(published)
    }

    @Test
    fun publicationThatWonCanFinishButDoesNotHoldUpStopOrPermitAnotherPublication() {
        val run = BetaUpdateJobRun()
        val inPublication = CountDownLatch(1)
        val releasePublication = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val publication = executor.submit<String> {
                run.publish {
                    inPublication.countDown()
                    releasePublication.await()
                    "published"
                }
            }
            assertTrue(inPublication.await(5, TimeUnit.SECONDS))
            executor.submit { run.cancel() }.get(5, TimeUnit.SECONDS)
            assertTrue(run.isCancelled)
            assertFalse(publication.isDone)

            releasePublication.countDown()
            assertEquals("published", publication.get(5, TimeUnit.SECONDS))
            assertThrows(CancellationException::class.java) { run.publish { error("unexpected publication") } }
        } finally {
            releasePublication.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun stopSchedulesTransportDisconnectInsteadOfCallingItInline() {
        val queued = mutableListOf<Runnable>()
        val run = BetaUpdateJobRun { queued.add(it) }
        var disconnects = 0

        val transport = run.attachTransport { disconnects++ }
        run.cancel()
        run.cancel()
        assertTrue(run.isCancelled)
        assertEquals(0, disconnects)
        queued.single().run()
        assertEquals(1, disconnects)

        run.closeTransport(transport)
        assertEquals(2, disconnects) // Worker still closes its own request in finally.
    }

    @Test
    fun transportStillClosesWhenNoStopIsRequested() {
        val run = BetaUpdateJobRun { error("unexpected stop cleanup") }
        var disconnects = 0
        val transport = run.attachTransport { disconnects++ }
        run.closeTransport(transport)
        run.cancel()
        assertEquals(1, disconnects)
    }

    @Test
    fun transientPendingReadFailureKeepsTheRecordAndSkipsTheThrottledCheck() {
        val offer = pendingOffer()
        for (lookupFails in listOf(false, true)) {
            var stored: PendingBetaUpdate? = offer
            val result = checkWithPendingBetaUpdate(
                BetaUpdateJobRun(),
                lookup = { if (lookupFails) throw IOException("cannot stat APK") else stored },
                verify = { throw IOException("cannot read APK") },
                clear = { stored = null },
                notify = { error("unverified update notified") },
                checkReleases = { error("release check could consume retry") },
            )
            assertEquals(BetaUpdateJobResult.RETRY, result)
            assertEquals(offer, stored)
        }
    }

    @Test
    fun definitiveValidationFailureClearsPendingButVerifiedOfferIsRepostedBeforeChecking() {
        val offer = pendingOffer()
        for (verified in listOf(false, true)) {
            val effects = mutableListOf<String>()
            val result = checkWithPendingBetaUpdate(
                BetaUpdateJobRun(),
                lookup = { offer },
                verify = { assertEquals(offer, it); verified },
                clear = { assertEquals(offer, it); effects.add("clear") },
                notify = { assertEquals(offer, it); effects.add("notify") },
                checkReleases = {
                    assertEquals(offer.takeIf { verified }, it)
                    effects.add("check")
                    BetaUpdateJobResult.COMPLETE
                },
            )
            assertEquals(BetaUpdateJobResult.COMPLETE, result)
            assertEquals(listOf(if (verified) "notify" else "clear", "check"), effects)
        }
    }

    private fun pendingOffer() = PendingBetaUpdate(File("test.apk"), "0.2.0-beta.1", 35, "a".repeat(64))

    private fun release(
        tag: String,
        publishedAt: String,
        draft: Boolean = false,
        prerelease: Boolean = true,
        checksumName: String = "xpulse-rutas-${tag.removePrefix("v")}.apk.sha256",
        host: String = "github.com",
    ) = BetaRelease(
        tagName = tag,
        draft = draft,
        prerelease = prerelease,
        publishedAt = publishedAt,
        assets = listOf(
            BetaReleaseAsset(
                "xpulse-rutas-${tag.removePrefix("v")}.apk",
                "https://$host/Phyton06/Xpulse-Rutas/releases/download/$tag/xpulse-rutas-${tag.removePrefix("v")}.apk",
            ),
            BetaReleaseAsset(
                checksumName,
                "https://$host/Phyton06/Xpulse-Rutas/releases/download/$tag/$checksumName",
            ),
        ),
    )

    private fun apk(
        versionName: String,
        versionCode: Long,
    ) = BetaApkMetadata(
        packageName = PACKAGE,
        versionName = versionName,
        versionCode = versionCode,
        signingCertificateSha256 = setOf(SIGNER),
        minSdkVersion = 31,
    )

    private companion object {
        const val PACKAGE = "mx.xpulse.rutas"
        val SIGNER = "a".repeat(64)
    }
}
