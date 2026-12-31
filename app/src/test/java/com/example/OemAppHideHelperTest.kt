package com.example

import com.example.util.DeviceBrand
import com.example.util.OemAppHideHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OemAppHideHelperTest {

    @Test
    fun getGuideForBrand_samsungReturnsAccurateSteps() {
        val guide = OemAppHideHelper.getGuideForBrand(DeviceBrand.SAMSUNG)
        assertEquals(DeviceBrand.SAMSUNG, guide.brand)
        assertTrue(guide.steps.any { it.contains("Hide apps on Home and Apps screens", ignoreCase = true) })
        assertTrue(guide.reopenTip.contains("7377"))
    }

    @Test
    fun getGuideForBrand_oppoReturnsPrivacySteps() {
        val guide = OemAppHideHelper.getGuideForBrand(DeviceBrand.OPPO)
        assertEquals(DeviceBrand.OPPO, guide.brand)
        assertTrue(guide.steps.any { it.contains("Hide apps", ignoreCase = true) })
        assertTrue(guide.reopenTip.contains("dialer", ignoreCase = true))
    }

    @Test
    fun getGuideForBrand_realmeReturnsPrivacySteps() {
        val guide = OemAppHideHelper.getGuideForBrand(DeviceBrand.REALME)
        assertEquals(DeviceBrand.REALME, guide.brand)
        assertTrue(guide.steps.any { it.contains("Hide apps", ignoreCase = true) })
        assertTrue(guide.reopenTip.contains("dialer", ignoreCase = true))
    }

    @Test
    fun getGuideForBrand_vivoReturnsEncryptionSteps() {
        val guide = OemAppHideHelper.getGuideForBrand(DeviceBrand.VIVO)
        assertEquals(DeviceBrand.VIVO, guide.brand)
        assertTrue(guide.steps.any { it.contains("Privacy and app encryption", ignoreCase = true) })
        assertTrue(guide.steps.any { it.contains("two fingers", ignoreCase = true) })
    }

    @Test
    fun getGuideForBrand_tecnoReturnsPhoneMasterSteps() {
        val guide = OemAppHideHelper.getGuideForBrand(DeviceBrand.TECNO)
        assertEquals(DeviceBrand.TECNO, guide.brand)
        assertTrue(guide.steps.any { it.contains("Phone Master", ignoreCase = true) || it.contains("Hide Apps", ignoreCase = true) })
    }

    @Test
    fun allBrandsHaveNonEmptyGuides() {
        for (brand in DeviceBrand.entries) {
            val guide = OemAppHideHelper.getGuideForBrand(brand)
            assertNotNull(guide)
            assertTrue(guide.steps.isNotEmpty())
            assertTrue(guide.recommendedMethod.isNotEmpty())
            assertTrue(guide.reopenTip.isNotEmpty())
        }
    }
}
