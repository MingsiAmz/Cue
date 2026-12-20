package com.mingsiamz.cue.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationProfileCodecTest {

    private val customBar = TestBarConfig(
        barWidthDp = 640,
        barHeightDp = 52,
        indicatorWidthDp = 10,
        indicatorHeightDp = 72,
        sweepDurationMs = 3500L,
        targetZoneStartRatio = 0.31f,
        targetZoneEndRatio = 0.42f,
        targetZoneColor = 0xFF00AA00.toInt(),
        barBackgroundColor = 0xFFFFFFFF.toInt(),
        indicatorColor = 0xFFCC0000.toInt(),
        clickIntervalMs = 800L
    )

    private val custom = CalibrationProfile(
        id = "stable-id",
        name = "自定义状态",
        detectorConfig = DetectorConfig(
            roiLeft = 11,
            roiTop = 22,
            roiRight = 333,
            roiBottom = 444,
            hsvRange = HSVRange(
                hMin = 12f, hMax = 34f, sMin = 0.25f, sMax = 0.75f, vMin = 0.35f, vMax = 0.95f
            ),
            cooldownMs = 765L,
            sensitivityMode = DetectorConfig.MODE_EDGE
        ),
        clickTarget = ClickTarget(123.5f, 456.5f),
        createdAt = 1111L,
        updatedAt = 2222L,
        testBarConfig = customBar,
        schemaVersion = CalibrationProfile.CURRENT_SCHEMA_VERSION
    )

    @Test
    fun roundTripPreservesEveryFieldAndOrder() {
        val profiles = listOf(custom, CalibrationProfile.createDefault("第二个"))
        val decoded = CalibrationProfileCodec.decode(CalibrationProfileCodec.encode(profiles))
        assertEquals(profiles, decoded)
        assertEquals("stable-id", decoded[0].id)
        assertEquals(customBar, decoded[0].testBarConfig)
        assertEquals(custom.detectorConfig.hsvRange, decoded[0].detectorConfig.hsvRange)
        assertEquals(DetectorConfig.MODE_EDGE, decoded[0].detectorConfig.sensitivityMode)
        assertEquals(765L, decoded[0].detectorConfig.cooldownMs)
    }

    @Test
    fun legacyRecordMissingNewFieldsKeepsOldDataAndUsesDefaults() {
        // Shape written before test bar settings / sensitivity mode / schemaVersion existed.
        val raw = """
            [
              {
                "id": "legacy-id",
                "name": "旧状态",
                "detectorConfig": {
                  "roiLeft": 10, "roiTop": 20, "roiRight": 300, "roiBottom": 400,
                  "hsvRange": {"hMin": 100, "hMax": 120, "sMin": 0.4, "sMax": 0.8, "vMin": 0.3, "vMax": 0.9},
                  "cooldownMs": 750
                },
                "clickTarget": {"x": 12.5, "y": 34.25},
                "createdAt": 111,
                "updatedAt": 222
              }
            ]
        """.trimIndent()

        val p = CalibrationProfileCodec.decode(raw).single()
        assertEquals("legacy-id", p.id)
        assertEquals("旧状态", p.name)
        assertEquals(10, p.detectorConfig.roiLeft)
        assertEquals(20, p.detectorConfig.roiTop)
        assertEquals(300, p.detectorConfig.roiRight)
        assertEquals(400, p.detectorConfig.roiBottom)
        assertEquals(HSVRange(100f, 120f, 0.4f, 0.8f, 0.3f, 0.9f), p.detectorConfig.hsvRange)
        assertEquals(750L, p.detectorConfig.cooldownMs)
        assertEquals(DetectorConfig.MODE_LEVEL, p.detectorConfig.sensitivityMode)
        assertEquals(ClickTarget(12.5f, 34.25f), p.clickTarget)
        assertEquals(111L, p.createdAt)
        assertEquals(222L, p.updatedAt)
        assertEquals(TestBarConfig.DEFAULT, p.testBarConfig)
        assertEquals(CalibrationProfile.CURRENT_SCHEMA_VERSION, p.schemaVersion)
    }

    @Test
    fun legacyRecordWithoutDetectorStillDecodesWithDefaults() {
        val p = CalibrationProfileCodec.decode(
            """[{"id":"old","name":"一无所有","createdAt":1,"updatedAt":2}]"""
        ).single()
        assertEquals("old", p.id)
        assertEquals("一无所有", p.name)
        assertEquals(DetectorConfig.DEFAULT.roiLeft, p.detectorConfig.roiLeft)
        assertEquals(DetectorConfig.DEFAULT.hsvRange, p.detectorConfig.hsvRange)
        assertEquals(DetectorConfig.MODE_LEVEL, p.detectorConfig.sensitivityMode)
        assertEquals(TestBarConfig.DEFAULT, p.testBarConfig)
        assertEquals(ClickTarget(), p.clickTarget)
        assertEquals(1L, p.createdAt)
        assertEquals(2L, p.updatedAt)
    }

    @Test
    fun explicitLegacySensitivityAndCooldownAreNotOverwritten() {
        val raw = """
            [{"id":"p","name":"n","detectorConfig":{"roiLeft":1,"roiTop":2,"roiRight":3,"roiBottom":4,
              "hsvRange":{"hMin":1,"hMax":2,"sMin":0.1,"sMax":0.2,"vMin":0.3,"vMax":0.4},
              "cooldownMs":321,"sensitivityMode":0},"clickTarget":{"x":5,"y":6},"createdAt":7,"updatedAt":8}]
        """.trimIndent()
        val p = CalibrationProfileCodec.decode(raw).single()
        assertEquals(DetectorConfig.MODE_EDGE, p.detectorConfig.sensitivityMode)
        assertEquals(321L, p.detectorConfig.cooldownMs)
    }

    @Test
    fun partialTestBarAndHsvObjectsAreFilledFromDefaults() {
        val raw = """
            [{"id":"p","name":"n","detectorConfig":{"roiLeft":1,"roiTop":2,"roiRight":3,"roiBottom":4,
              "hsvRange":{"hMin":5},"cooldownMs":50,"sensitivityMode":0},
              "clickTarget":{"x":5,"y":6},"createdAt":7,"updatedAt":8,
              "testBarConfig":{"sweepDurationMs":4321,"targetZoneStartRatio":0.2}}]
        """.trimIndent()
        val p = CalibrationProfileCodec.decode(raw).single()
        val d = DetectorConfig.DEFAULT
        assertEquals(5f, p.detectorConfig.hsvRange.hMin)
        assertEquals(d.hsvRange.hMax, p.detectorConfig.hsvRange.hMax)
        assertEquals(d.hsvRange.sMin, p.detectorConfig.hsvRange.sMin)
        assertEquals(d.hsvRange.sMax, p.detectorConfig.hsvRange.sMax)
        assertEquals(d.hsvRange.vMin, p.detectorConfig.hsvRange.vMin)
        assertEquals(d.hsvRange.vMax, p.detectorConfig.hsvRange.vMax)

        assertEquals(4321L, p.testBarConfig.sweepDurationMs)
        assertEquals(0.2f, p.testBarConfig.targetZoneStartRatio)
        assertEquals(TestBarConfig.DEFAULT.targetZoneEndRatio, p.testBarConfig.targetZoneEndRatio)
        assertEquals(TestBarConfig.DEFAULT.barWidthDp, p.testBarConfig.barWidthDp)
        assertEquals(TestBarConfig.DEFAULT.indicatorColor, p.testBarConfig.indicatorColor)
        assertEquals(TestBarConfig.DEFAULT.clickIntervalMs, p.testBarConfig.clickIntervalMs)
    }

    @Test
    fun corruptValuesAreIgnoredAndMalformedPayloadsReturnEmptyList() {
        assertTrue(CalibrationProfileCodec.decode(null).isEmpty())
        assertTrue(CalibrationProfileCodec.decode("").isEmpty())
        assertTrue(CalibrationProfileCodec.decode("not json").isEmpty())
        assertTrue(CalibrationProfileCodec.decode("{}").isEmpty())
        val mixed = """[123, "oops", null, {"id":"ok","name":"good","createdAt":1,"updatedAt":2}]"""
        val decoded = CalibrationProfileCodec.decode(mixed)
        assertEquals(1, decoded.size)
        assertEquals("ok", decoded.single().id)
    }

    @Test
    fun missingIdNameAndTimestampsReceiveUsableDefaults() {
        val p = CalibrationProfileCodec.decode("""[{"name":"  "}]""").single()
        assertNotNull(p.id)
        assertTrue(p.id.isNotBlank())
        assertFalse(p.name.isBlank())
        assertTrue(p.createdAt > 0)
        assertTrue(p.updatedAt > 0)
        assertEquals(CalibrationProfile.CURRENT_SCHEMA_VERSION, p.schemaVersion)
    }

    @Test
    fun decodingDoesNotMutateTheInputAndDecodeIsRepeatable() {
        val raw = CalibrationProfileCodec.encode(listOf(custom))
        assertEquals(raw, CalibrationProfileCodec.encode(listOf(custom)))
        val first = CalibrationProfileCodec.decode(raw)
        val second = CalibrationProfileCodec.decode(raw)
        assertEquals(first, second)
        assertEquals(custom, first.single())
    }
}
