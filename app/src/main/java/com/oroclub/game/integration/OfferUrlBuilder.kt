package com.oroclub.game.integration

/**
 * Assembles the offer URL from the base URL and everything Adjust reported.
 *
 * Built by string concatenation on purpose: android.net.Uri.Builder percent-encodes
 * values that are already encoded, so a campaign carrying `%26` would reach the tracker
 * as `%2526`. Order of assembly matters and every step is deliberate.
 *
 * Two link shapes, chosen by [sub1InPath] (BuildConfig.OFFER_ROUTING):
 *   aso   : https://domain/{alias}?{params}
 *   prily : https://domain/{alias}/{sub1}?{params}   (sub1 also in the path)
 *
 * Pure (no Android imports) so it stays unit-testable: the optional UnityAds/S2S tails
 * (sdk version, last deeplink, idfv) come in through [meta] rather than being read from
 * storage here.
 */
object OfferUrlBuilder {

    private const val CAMPAIGN_KEY = "campaign"
    private const val ADID_KEY = "adid"
    private const val SUB1_KEY = "sub1"

    fun build(
        baseUrl: String,
        attribution: Map<String, String>,
        adid: String?,
        extras: Map<String, String> = emptyMap(),
        sub1InPath: Boolean = false,
        meta: Map<String, String?> = emptyMap()
    ): String {
        val base = baseUrl.trim()
        if (base.isEmpty()) return ""

        // Split without decoding - anything already encoded must pass through as-is.
        val hashIndex = base.indexOf('#')
        val fragment = if (hashIndex >= 0) base.substring(hashIndex) else ""
        val withoutFragment = if (hashIndex >= 0) base.substring(0, hashIndex) else base

        val questionIndex = withoutFragment.indexOf('?')
        var path = if (questionIndex >= 0) withoutFragment.substring(0, questionIndex) else withoutFragment
        val baseQuery = if (questionIndex >= 0) withoutFragment.substring(questionIndex + 1) else ""

        val params = LinkedHashMap<String, String>()
        parseQuery(baseQuery, params)
        // Every key Adjust sent, in arrival order. Filtering to a known subset here is the
        // single most common way this integration silently loses attribution.
        params.putAll(attribution)

        val campaign = attribution[CAMPAIGN_KEY].orEmpty()
        if (campaign.isNotEmpty()) params[CAMPAIGN_KEY] = campaign

        // Parsed subs win over any sub1..subN that arrived whole.
        val subs = CampaignParser.parse(campaign)
        params.putAll(subs)

        // UnityAds/S2S constant block (reference firmware). Goes AFTER attribution/campaign
        // but BEFORE device extras, so the device signals below still win on a collision.
        params.putAll(unityS2sExtras(attribution, adid, meta))

        // The app's own signals win over a same-named campaign segment: a campaign of 12 or
        // more segments produces its own sub12. Re-putting replaces the value in place.
        params.putAll(extras)

        // A blank adid would read as "attributed to nothing" rather than "not known yet".
        if (!adid.isNullOrBlank()) params[ADID_KEY] = adid.trim()

        // prily: sub1 also goes in the path right after the alias. A blank sub1 adds no
        // segment, and the already-appended check keeps build() safe to run over its output.
        if (sub1InPath) {
            val sub1 = subs[SUB1_KEY].orEmpty()
            if (sub1.isNotEmpty()) {
                val segment = PercentEncoder.encodePathSegment(sub1)
                val trimmed = path.trimEnd('/')
                path = if (trimmed.endsWith("/$segment")) trimmed else "$trimmed/$segment"
            }
        }

        val query = CampaignParser.toQuery(params)
        return buildString {
            append(path)
            if (query.isNotEmpty()) {
                append('?')
                append(query)
            }
            append(fragment)
        }
    }

    /**
     * UnityAds/S2S constant block (reference firmware). These values used to be filled by
     * Adjust's click_url macros ({gamer_id}, {campaign_id}, …); the client now puts them in
     * the link itself. `unityads_gamer_id` = adid, `campaign_id`/`unityads_campaign_id` =
     * tracker_token, `unityads_sub_pub` = tracker_name (or adgroup). "null" is the agreed
     * "none" marker, not "". The optional tails come from [meta] so this stays pure.
     */
    private fun unityS2sExtras(
        attr: Map<String, String>,
        adid: String?,
        meta: Map<String, String?>
    ): LinkedHashMap<String, String> {
        fun orNull(v: String?) = if (v.isNullOrBlank()) "null" else v
        val trackerToken = attr["tracker_token"]
        val sourceAppId = attr["tracker_name"] ?: attr["adgroup"]   // tracker_name ?: adgroup
        val m = linkedMapOf(
            "epm" to "false",
            "s2s" to "1",
            "unityads_click_id" to "1",
            "external_tracker_ids" to "1",
            "campaign_id" to orNull(trackerToken),
            "unityads_campaign_id" to orNull(trackerToken),
            "unityads_sub_pub" to orNull(sourceAppId),
            "unityads_gamer_id" to orNull(adid?.trim()),   // = adid
            "idfa" to "null",                 // Android: no IDFA
            "ip_address" to "null",           // the tracker fills these from the click
            "user_agent" to "null",
            "android_id_lower_md5" to "null"
        )
        // Optional tails - only when non-empty.
        meta["adjust_sdk_version"]?.takeIf { it.isNotBlank() }?.let { m["adjust_sdk_version"] = it }
        meta["last_deeplink"]?.takeIf { it.isNotBlank() }?.let { m["last_deeplink"] = it }
        meta["idfv"]?.takeIf { it.isNotBlank() }?.let { m["idfv"] = it }
        return m
    }

    private fun parseQuery(query: String, into: LinkedHashMap<String, String>) {
        if (query.isEmpty()) return
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            if (eq < 0) into[pair] = "" else into[pair.substring(0, eq)] = pair.substring(eq + 1)
        }
    }
}
