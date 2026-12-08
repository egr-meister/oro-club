package com.oroclub.game.integration

import android.app.Application
import android.content.Context
import android.util.Log
import com.adjust.sdk.Adjust
import com.adjust.sdk.AdjustAttribution
import com.adjust.sdk.AdjustConfig
import com.adjust.sdk.LogLevel
import com.oroclub.game.BuildConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Attribution via the Adjust SDK (v5).
 *
 * v5 differs from v4 where it is easy to trip: init is `Adjust.initSdk(config)` (not
 * `Adjust.onCreate`), and the Activity lifecycle callbacks are gone - sessions count
 * themselves.
 *
 * GAID is read from the SDK itself (`Adjust.getGoogleAdId`), not a separate
 * AdvertisingIdClient. Attribution is awaited until `campaign` is filled; the organic
 * fallback ([toMapWithOrganic]) guarantees that happens as soon as any non-empty
 * attribution arrives. A 30s cap keeps the splash from hanging forever when the tracker
 * never answers (no network on the very first launch).
 */
object AdjustManager {

    private const val TAG = "AdjustManager"
    private const val ATTRIBUTION_TIMEOUT_MS = 30_000L

    private lateinit var appContext: Context

    fun init(app: Application) {
        appContext = app.applicationContext

        val token = BuildConfig.ADJUST_APP_TOKEN
        if (token.isBlank()) {
            // A build without a tracker still runs: White works, the offer opens unattributed.
            Log.w(TAG, "ADJUST_APP_TOKEN is empty - attribution disabled for this build")
            return
        }

        val environment =
            if (BuildConfig.DEBUG) AdjustConfig.ENVIRONMENT_SANDBOX
            else AdjustConfig.ENVIRONMENT_PRODUCTION

        val config = AdjustConfig(app, token, environment)
        config.setLogLevel(if (BuildConfig.DEBUG) LogLevel.VERBOSE else LogLevel.WARN)

        // Set BEFORE initSdk, or the first attribution passes the listener by.
        config.setOnAttributionChangedListener { attribution ->
            attribution?.let { IntegrationStorage.mergeAttribution(it.toMapWithOrganic()) }
        }

        Adjust.initSdk(config)

        // adid is not available synchronously; it arrives on this callback.
        Adjust.getAdid { adid -> IntegrationStorage.adid = adid }
        // GAID straight from the SDK (as in the reference firmware); no AdvertisingIdClient.
        Adjust.getGoogleAdId(appContext) { gaid -> IntegrationStorage.gpsAdid = gaid }
        // Needed by the UnityAds/S2S block in the URL. Empty values are not stored.
        Adjust.getSdkVersion { v -> IntegrationStorage.sdkVersion = v }
        Adjust.getLastDeeplink(appContext) { dl -> IntegrationStorage.lastDeeplink = dl?.toString() }

        // Re-pull attribution that is already resolved: on a warm start the listener above
        // may not fire, while getAttribution returns the cache right away. This also
        // guarantees the organic fallback (and thus the end of the wait) on organic traffic.
        Adjust.getAttribution { attribution ->
            attribution?.let { IntegrationStorage.mergeAttribution(it.toMapWithOrganic()) }
        }
    }

    /**
     * Waits until Adjust has delivered both adid and a non-empty `campaign` (the organic
     * fallback fills `campaign` as soon as any attribution arrives), capped at 30s so a
     * first launch with no network does not hang the splash forever.
     */
    suspend fun awaitAttribution() {
        if (!::appContext.isInitialized || BuildConfig.ADJUST_APP_TOKEN.isBlank()) return
        withTimeoutOrNull(ATTRIBUTION_TIMEOUT_MS) {
            while (IntegrationStorage.adid.isNullOrBlank() ||
                IntegrationStorage.attributionParams["campaign"].isNullOrBlank()
            ) {
                delay(50)
            }
        }
    }

    /**
     * AdjustAttribution is a plain object, not a map. Spread it into fields and keep every
     * non-null one. A null means the field was absent; an empty string is kept, because the
     * offer side tells "sent empty" from "not sent".
     */
    private fun AdjustAttribution.toMap(): Map<String, String?> = linkedMapOf(
        "tracker_token" to trackerToken,
        "tracker_name" to trackerName,
        "network" to network,
        "campaign" to campaign,
        "adgroup" to adgroup,
        "creative" to creative,
        "click_label" to clickLabel
    )

    /**
     * As in the reference firmware: a non-empty attribution with no `campaign` is organic.
     * Set `campaign="organic"` and `sub1="null"` explicitly, client-side, so (a) the
     * attribution wait can end and (b) the tracker gets a distinguishable organic marker.
     * This is the branch that makes organic be set by the client, not decided by the
     * tracker - intentional, to match the reference.
     */
    private fun AdjustAttribution.toMapWithOrganic(): Map<String, String?> {
        val m = toMap().toMutableMap()
        if (m["campaign"].isNullOrBlank()) {
            m["campaign"] = "organic"
            m["sub1"] = "null"
        }
        return m
    }
}
