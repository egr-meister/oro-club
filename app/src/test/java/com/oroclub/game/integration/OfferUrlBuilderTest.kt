package com.oroclub.game.integration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfferUrlBuilderTest {

    private val base = "https://oro-club.cfd/alias"
    private val attribution = linkedMapOf(
        "network" to "unityads",
        "campaign" to "android1_AR_sub3%26_sub4_WBZ_sub6",
        "adgroup" to "ru_19_45"
    )
    private val extras = linkedMapOf(
        "sub12" to "85_true",
        "sub13" to "0.012,0.034,9.807_0.015,0.031,9.811",
        "sub14" to "false",
        "gps_adid" to "gaid-123",
        "push_token" to "fcm-xyz",
        "push_id" to ""
    )

    @Test fun campaignPresentWholeAndParsed() {
        val url = OfferUrlBuilder.build(base, attribution, adid = "adid-1", extras = extras)
        assertTrue(url.contains("campaign=android1_AR_sub3%26_sub4_WBZ_sub6"))
        assertTrue(url.contains("sub1=android1"))
        assertTrue(url.contains("sub2=AR"))
        assertTrue(url.contains("sub5=WBZ"))
    }

    @Test fun percentStaysEncodedAndIdempotent() {
        val once = OfferUrlBuilder.build(base, attribution, adid = null, extras = extras)
        assertTrue(once.contains("sub3=sub3%26"))
        assertFalse(once.contains("%2526"))
        val twice = OfferUrlBuilder.build(once, attribution, adid = null, extras = extras)
        assertFalse(twice.contains("%2526"))
    }

    @Test fun extrasBeatSameNamedCampaignSubs() {
        val longCampaign = linkedMapOf("campaign" to "a_b_c_d_e_f_g_h_i_j_k_fromCampaign")
        val url = OfferUrlBuilder.build(base, longCampaign, adid = null, extras = linkedMapOf("sub12" to "85_true"))
        assertTrue(url.contains("sub12=85_true"))
        assertFalse(url.contains("sub12=fromCampaign"))
        assertEquals(1, Regex("(^|[?&])sub12=").findAll(url).count())
    }

    @Test fun gpsAdidAlwaysInUrlEvenEmpty() {
        val url = OfferUrlBuilder.build(base, attribution, adid = null, extras = linkedMapOf("gps_adid" to ""))
        assertTrue(url.contains("gps_adid="))
    }

    @Test fun emptyAdidNotInUrl() {
        val url = OfferUrlBuilder.build(base, attribution, adid = "", extras = extras)
        assertFalse(Regex("(^|[?&])adid=").containsMatchIn(url))
    }

    @Test fun prilySub1InPathAndInQuery() {
        val url = OfferUrlBuilder.build(base, attribution, adid = "adid-1", extras = extras, sub1InPath = true)
        assertTrue(url.startsWith("https://oro-club.cfd/alias/android1?"))
        assertTrue(url.contains("sub1=android1"))
        assertTrue(url.contains("campaign=android1_AR_sub3%26_sub4_WBZ_sub6"))
    }

    @Test fun prilyEmptySub1NoExtraSegmentAndNoDoubleSlash() {
        val baseSlash = "https://oro-club.cfd/alias/"
        val url = OfferUrlBuilder.build(baseSlash, linkedMapOf(), adid = null, extras = emptyMap(), sub1InPath = true)
        assertTrue(url.startsWith("https://oro-club.cfd/alias/"))
        assertFalse(url.removePrefix("https://").contains("//"))
    }

    @Test fun prilyRepeatBuildDoesNotAddSub1Twice() {
        val once = OfferUrlBuilder.build(base, attribution, adid = null, extras = extras, sub1InPath = true)
        val twice = OfferUrlBuilder.build(once, attribution, adid = null, extras = extras, sub1InPath = true)
        assertEquals(1, Regex("/alias/android1").findAll(twice).count())
    }

    @Test fun prilySlashInSub1BecomesEncoded() {
        val attr = linkedMapOf("campaign" to "a/b_c")
        val url = OfferUrlBuilder.build(base, attr, adid = null, extras = emptyMap(), sub1InPath = true)
        assertTrue(url.contains("/alias/a%2Fb"))
    }

    @Test fun asoPathUnchanged() {
        val url = OfferUrlBuilder.build(base, attribution, adid = null, extras = extras, sub1InPath = false)
        assertTrue(url.startsWith("https://oro-club.cfd/alias?"))
    }

    @Test fun blankBaseYieldsEmpty() {
        assertEquals("", OfferUrlBuilder.build("", attribution, adid = "a"))
        assertEquals("", OfferUrlBuilder.build("   ", attribution, adid = "a"))
    }

    // --- UnityAds/S2S constant block ----------------------------------------

    @Test fun unityS2sBlockPresent() {
        val attr = linkedMapOf(
            "campaign" to "c",
            "tracker_token" to "abc123",
            "tracker_name" to "SourceApp",
            "adgroup" to "grp"
        )
        val url = OfferUrlBuilder.build(base, attr, adid = "myadid", extras = emptyMap())
        assertTrue(url.contains("s2s=1"))
        assertTrue(url.contains("epm=false"))
        assertTrue(url.contains("unityads_click_id=1"))
        assertTrue(url.contains("external_tracker_ids=1"))
        assertTrue(url.contains("campaign_id=abc123"))
        assertTrue(url.contains("unityads_campaign_id=abc123"))
        assertTrue(url.contains("unityads_sub_pub=SourceApp"))   // tracker_name wins
        assertTrue(url.contains("unityads_gamer_id=myadid"))     // = adid
        assertTrue(url.contains("idfa=null"))
    }

    @Test fun unitySubPubFallsBackToAdgroupAndNullsWhenMissing() {
        val attr = linkedMapOf("campaign" to "c", "adgroup" to "grp")
        val url = OfferUrlBuilder.build(base, attr, adid = null, extras = emptyMap())
        assertTrue(url.contains("unityads_sub_pub=grp"))   // no tracker_name -> adgroup
        assertTrue(url.contains("campaign_id=null"))        // no tracker_token
        assertTrue(url.contains("unityads_gamer_id=null"))  // no adid
    }

    @Test fun unityOptionalTailsOnlyWhenPresent() {
        val without = OfferUrlBuilder.build(base, attribution, adid = "a", extras = emptyMap())
        assertFalse(without.contains("adjust_sdk_version="))
        val with = OfferUrlBuilder.build(
            base, attribution, adid = "a", extras = emptyMap(),
            meta = mapOf("adjust_sdk_version" to "android5.8.0", "last_deeplink" to "", "idfv" to null)
        )
        assertTrue(with.contains("adjust_sdk_version=android5.8.0"))
        assertFalse(with.contains("last_deeplink="))   // blank dropped
        assertFalse(with.contains("idfv="))            // null dropped
    }
}
