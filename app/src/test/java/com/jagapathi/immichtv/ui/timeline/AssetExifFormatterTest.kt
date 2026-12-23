package com.jagapathi.immichtv.ui.timeline

import com.jagapathi.immichtv.model.ImmichAssetDetailDto
import com.jagapathi.immichtv.model.ImmichAssetPersonDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssetExifFormatterTest {

    @Test
    fun `formatDimensionsAndMegapixels formats large and small dimensions cleanly`() {
        assertEquals("4032 × 3024 · 12.2 MP", AssetExifFormatter.formatDimensionsAndMegapixels(4032, 3024))
        assertEquals("3840 × 2160 · 8.3 MP", AssetExifFormatter.formatDimensionsAndMegapixels(3840, 2160))
        assertEquals("200 × 200", AssetExifFormatter.formatDimensionsAndMegapixels(200, 200))
        assertNull(AssetExifFormatter.formatDimensionsAndMegapixels(null, 1080))
        assertNull(AssetExifFormatter.formatDimensionsAndMegapixels(0, 1080))
    }

    @Test
    fun `formatFileSize formats bytes, KB, MB, and GB`() {
        assertNull(AssetExifFormatter.formatFileSize(null))
        assertNull(AssetExifFormatter.formatFileSize(0L))
        assertEquals("512 B", AssetExifFormatter.formatFileSize(512L))
        assertEquals("450 KB", AssetExifFormatter.formatFileSize(450L * 1024L))
        assertEquals("4.5 MB", AssetExifFormatter.formatFileSize((4.5 * 1024 * 1024).toLong()))
        assertEquals("1.25 GB", AssetExifFormatter.formatFileSize((1.25 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun `formatCameraName deduplicates repeated make prefix`() {
        assertEquals("Canon EOS R6", AssetExifFormatter.formatCameraName("Canon", "Canon EOS R6"))
        assertEquals("Sony ILCE-7M4", AssetExifFormatter.formatCameraName("Sony", "ILCE-7M4"))
        assertEquals("Pixel 9 Pro", AssetExifFormatter.formatCameraName(null, "Pixel 9 Pro"))
        assertEquals("Leica", AssetExifFormatter.formatCameraName("Leica", "  "))
        assertNull(AssetExifFormatter.formatCameraName(null, null))
    }

    @Test
    fun `formatExposureSummary trims trailing zero decimals and omits invalid values`() {
        assertEquals(
            "f/1.8 · 1/250 s · 35 mm · ISO 400",
            AssetExifFormatter.formatExposureSummary(1.8, "1/250", 35.0, 400)
        )
        assertEquals(
            "f/2 · 1/60s · ISO 100",
            AssetExifFormatter.formatExposureSummary(2.0, "1/60s", null, 100)
        )
        assertNull(AssetExifFormatter.formatExposureSummary(0.0, "", -10.0, 0))
    }

    @Test
    fun `formatLocation deduplicates city equal to state and formats GPS coordinates`() {
        assertEquals("Hyderabad, Telangana, India", AssetExifFormatter.formatLocation("Hyderabad", "Telangana", "India"))
        assertEquals("Tokyo, Japan", AssetExifFormatter.formatLocation("Tokyo", "Tokyo", "Japan"))
        assertNull(AssetExifFormatter.formatLocation(null, " ", ""))

        assertEquals("37.7749° N, 122.4194° W", AssetExifFormatter.formatCoordinates(37.7749, -122.4194))
        assertEquals("33.8688° S, 151.2093° E", AssetExifFormatter.formatCoordinates(-33.8688, 151.2093))
        assertNull(AssetExifFormatter.formatCoordinates(0.0, 0.0))
        assertNull(AssetExifFormatter.formatCoordinates(95.0, 10.0))
    }

    @Test
    fun `formatPeopleNames filters hidden and blank entries and deduplicates`() {
        val detail = ImmichAssetDetailDto(
            id = "a1",
            people = listOf(
                ImmichAssetPersonDto("p1", "Asha", isHidden = false),
                ImmichAssetPersonDto("p2", "Secret", isHidden = true),
                ImmichAssetPersonDto("p3", "  ", isHidden = false),
                ImmichAssetPersonDto("p4", "Ravi", isHidden = false),
                ImmichAssetPersonDto("p5", "Asha", isHidden = false)
            )
        )
        assertEquals("Asha, Ravi", AssetExifFormatter.formatPeopleNames(detail))
        assertNull(AssetExifFormatter.formatPeopleNames(ImmichAssetDetailDto(id = "a2")))
    }
}
