package com.prism.music

import androidx.compose.animation.core.Spring
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.prism.music.custom.CustomLiquidGlass
import com.prism.music.custom.GlassTiltFilter
import com.prism.music.custom.GlassTiltReflection
import com.prism.music.custom.LiquidCapsuleMotion
import com.prism.music.data.prefs.ScrubberStyle
import com.prism.music.data.prefs.ScrubberThumb
import com.prism.music.ui.player.resolveDefaultScrubberThumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class LiquidGlassSystemTest {

    @Test
    fun concentricRadiusSubtractsPaddingAndClampsMinimum() {
        assertEquals(16.dp, CustomLiquidGlass.concentricRadius(24.dp, 8.dp))
        assertEquals(10.dp, CustomLiquidGlass.concentricRadius(20.dp, 10.dp))
        assertEquals(6.dp, CustomLiquidGlass.concentricRadius(12.dp, 14.dp))
        assertEquals(10.dp, CustomLiquidGlass.concentricRadius(20.dp, 14.dp, min = 10.dp))
    }

    @Test
    fun harmonizeAccentProtectsExtremeRedYellowWhiteBlackCoversWithoutForcingMint() {
        // 1. 순빨강 커버 → 과포화 완화하되 따뜻한 레드 계열 유지 (민트/시안으로 변질 금지)
        val red = CustomLiquidGlass.harmonizeAccentForGlass(Color(0xFFFF0000), isDark = true)
        assertTrue("Red cover must stay red-dominant, got $red", red.red > red.green && red.red > red.blue)
        assertTrue("Red cover saturation should be softened, got $red", saturationOf(red) <= 0.72f)

        // 2. 순노랑 커버 → 눈부심 완화하되 따뜻한 노랑 계열 유지
        val yellow = CustomLiquidGlass.harmonizeAccentForGlass(Color(0xFFFFFF00), isDark = true)
        assertTrue("Yellow cover must stay warm (R,G > B), got $yellow", yellow.red > yellow.blue && yellow.green > yellow.blue)
        assertTrue("Yellow cover luminance should stay restrained on dark glass", yellow.luminance() < 0.72f)

        // 3. 완전 흰색 / 완전 검은색 커버 → 인위적 민트 주입 없이 깨끗한 중립 실버 톤으로 수렴
        val white = CustomLiquidGlass.harmonizeAccentForGlass(Color.White, isDark = true)
        val black = CustomLiquidGlass.harmonizeAccentForGlass(Color.Black, isDark = true)
        assertTrue("White cover should remain neutral achromatic, got $white", saturationOf(white) < 0.08f)
        assertTrue("Black cover should lift to readable neutral silver on dark glass, got $black", saturationOf(black) < 0.08f && black.luminance() > 0.35f)
    }

    @Test
    fun clampCoverSurfaceForWhiteTextGuaranteesWcagContrastOnPureWhiteCover() {
        val clamped = CustomLiquidGlass.clampCoverSurfaceForWhiteText(Color.White)
        val contrastWithWhite = (1.0f + 0.05f) / (clamped.luminance() + 0.05f)
        assertTrue(
            "Pure white cover clamped surface must guarantee >= 4.5:1 contrast with white text (got $contrastWithWhite)",
            contrastWithWhite >= 4.5f,
        )
    }

    @Test
    fun recessedGlassFillAllowsSubtleTintBleedAndStaysTranslucent() {
        val darkFill = CustomLiquidGlass.recessedGlassFill(dark = true, surfaceHint = Color(0xFF4A2030))
        assertTrue("Dark recessed fill must be translucent, not solid opaque", darkFill.alpha in 0.28f..0.72f)
        assertTrue("Dark recessed fill should retain subtle reddish surface hint", darkFill.red > darkFill.green)
    }

    @Test
    fun defaultScrubberThumbRemovesCircularDotAndOnlyKeepsExplicitLine() {
        assertEquals(ScrubberThumb.NONE, resolveDefaultScrubberThumb(ScrubberThumb.AUTO, ScrubberStyle.THUMB))
        assertEquals(ScrubberThumb.NONE, resolveDefaultScrubberThumb(ScrubberThumb.AUTO, ScrubberStyle.RIBBONS))
        assertEquals(ScrubberThumb.NONE, resolveDefaultScrubberThumb(ScrubberThumb.DOT, ScrubberStyle.THUMB))
        assertEquals(ScrubberThumb.NONE, resolveDefaultScrubberThumb(ScrubberThumb.RING, ScrubberStyle.THUMB))
        assertEquals(ScrubberThumb.LINE, resolveDefaultScrubberThumb(ScrubberThumb.LINE, ScrubberStyle.THUMB))
    }

    @Test
    fun liquidCapsuleSpringUsesLowBouncyMediumLowSpec() {
        val spec = LiquidCapsuleMotion.capsuleSpringSpec()
        assertEquals(Spring.DampingRatioLowBouncy, spec.dampingRatio, 1e-4f)
        assertEquals(Spring.StiffnessMediumLow, spec.stiffness, 1e-4f)
        assertEquals(0.95f, LiquidCapsuleMotion.BUTTON_PRESS_SCALE, 1e-4f)
    }

    @Test
    fun liquidDropletScaleStretchesDuringTravelAndRestoresAtRest() {
        // At rest -> exact (1.0, 1.0)
        val (restX, restY) = LiquidCapsuleMotion.computeDropletScale(
            currentX = 120f,
            targetX = 120f,
            capsuleWidthPx = 200f,
        )
        assertEquals(1f, restX, 1e-4f)
        assertEquals(1f, restY, 1e-4f)

        // Mid-travel (half capsule width away) -> stretched horizontally, subtly squashed vertically
        val (midX, midY) = LiquidCapsuleMotion.computeDropletScale(
            currentX = 0f,
            targetX = 100f,
            capsuleWidthPx = 200f,
        )
        assertTrue("Expected scaleX in (1.0, 1.08), got $midX", midX > 1f && midX < 1.08f)
        assertTrue("Expected scaleY in (0.95, 1.0), got $midY", midY < 1f && midY > 0.95f)

        // Large jump across multiple tabs -> strictly clamped to max 1.08f / min 0.95f
        val (farX, farY) = LiquidCapsuleMotion.computeDropletScale(
            currentX = 0f,
            targetX = 800f,
            capsuleWidthPx = 200f,
        )
        assertEquals(1.08f, farX, 1e-4f)
        assertEquals(0.95f, farY, 1e-4f)

        // Reduce motion -> disabled stretch, always (1.0, 1.0)
        val (rmX, rmY) = LiquidCapsuleMotion.computeDropletScale(
            currentX = 0f,
            targetX = 800f,
            capsuleWidthPx = 200f,
            reduceMotion = true,
        )
        assertEquals(1f, rmX, 1e-4f)
        assertEquals(1f, rmY, 1e-4f)
    }

    @Test
    fun tiltReflectionPolicyRespectsToggleSensorPerformanceAndReduceMotion() {
        assertTrue(
            GlassTiltReflection.shouldEnableTiltReflection(
                toggleEnabled = true,
                glassEnabled = true,
                performanceMode = false,
                performancePaused = false,
                reduceMotion = false,
                hasSensor = true,
            ),
        )
        assertTrue(
            !GlassTiltReflection.shouldEnableTiltReflection(
                toggleEnabled = false,
                glassEnabled = true,
                performanceMode = false,
                performancePaused = false,
                reduceMotion = false,
                hasSensor = true,
            ),
        )
        assertTrue(
            !GlassTiltReflection.shouldEnableTiltReflection(
                toggleEnabled = true,
                glassEnabled = true,
                performanceMode = true,
                performancePaused = false,
                reduceMotion = false,
                hasSensor = true,
            ),
        )
        assertTrue(
            !GlassTiltReflection.shouldEnableTiltReflection(
                toggleEnabled = true,
                glassEnabled = true,
                performanceMode = false,
                performancePaused = false,
                reduceMotion = false,
                hasSensor = false,
            ),
        )
    }

    @Test
    fun tiltFilterAnchorsRelativePostureSmoothsTremorsAndSupportsGravityFallback() {
        val filter = GlassTiltFilter()

        // 1. Anchoring when lying down (phone facing down: Z = -1) produces zero relative tilt at entry
        val lyingBase = floatArrayOf(
            1f, 0f, 0f,
            0f, -1f, 0f,
            0f, 0f, -1f,
        )
        assertEquals(Offset.Zero, filter.onRotationMatrix(lyingBase))

        // Tiny micro hand tremor (< deadzone) stays at zero without jitter
        val tremorSin = 0.004f
        val tremorCos = kotlin.math.sqrt(1f - tremorSin * tremorSin)
        val tremorMatrix = floatArrayOf(
            tremorCos, 0f, tremorSin,
            0f, -1f, 0f,
            tremorSin, 0f, -tremorCos,
        )
        assertEquals(Offset.Zero, filter.onRotationMatrix(tremorMatrix))

        // Deliberate 20-deg tilt moves smoothly via low-pass filter (not snapping in 1 frame)
        val tiltRad = Math.toRadians(20.0)
        val s = kotlin.math.sin(tiltRad).toFloat()
        val c = kotlin.math.cos(tiltRad).toFloat()
        val tiltedMatrix = floatArrayOf(
            c, 0f, s,
            0f, -1f, 0f,
            s, 0f, -c,
        )
        val firstStep = filter.onRotationMatrix(tiltedMatrix)
        assertTrue("First low-pass sample should rise smoothly, got ${firstStep.x}", firstStep.x > 0.02f && firstStep.x < 0.25f)
        var latest = firstStep
        repeat(40) { latest = filter.onRotationMatrix(tiltedMatrix) }
        assertTrue("After settling, tilt should converge smoothly in (0.5..1.0], got ${latest.x}", latest.x in 0.55f..1f)

        // 2. Gravity fallback works smoothly for upright phone posture
        val gravFilter = GlassTiltFilter()
        assertEquals(Offset.Zero, gravFilter.onGravityVector(0f, 9.81f, 0f))
        var gTilt = Offset.Zero
        repeat(25) {
            gTilt = gravFilter.onGravityVector(3.2f, 9.2f, 0f)
        }
        assertTrue("Gravity fallback should reflect horizontal tilt smoothly, got ${gTilt.x}", gTilt.x > 0.45f && gTilt.x <= 1f)
    }

    @Test
    fun specularGradientEndpointsStayStaticAtZeroTiltAndShiftWhenTilted() {
        val (s0, e0) = GlassTiltReflection.computeSpecularGradientEndpoints(200f, 100f, Offset.Zero)
        assertEquals(Offset.Zero, s0)
        assertEquals(Offset(200f, 100f), e0)

        val (s1, e1) = GlassTiltReflection.computeSpecularGradientEndpoints(200f, 100f, Offset(0.75f, 0.2f))
        assertTrue("Tilted gradient start should move away from static origin", s1 != s0)
        assertTrue("Tilted gradient end should move away from static corner", e1 != e0)

        val staticLens = GlassTiltReflection.computeLensHighlightCenter(200f, 100f, Offset.Zero)
        assertEquals(Offset(36f, 10f), staticLens)
        val rightLens = GlassTiltReflection.computeLensHighlightCenter(200f, 100f, Offset(0.8f, 0f))
        assertTrue("Tilting right should glide lens highlight right", rightLens.x > staticLens.x)

        val restSheen = GlassTiltReflection.computeGlassTiltSheen(Offset.Zero)
        assertEquals(0f, restSheen.sheenAlpha, 1e-4f)
        assertEquals(0f, restSheen.rimBoostAlpha, 1e-4f)
        val activeSheen = GlassTiltReflection.computeGlassTiltSheen(Offset(0.7f, 0.2f), intensityScale = 1.1f, dark = true)
        assertTrue("Active tilt sheen should be visible, got ${activeSheen.sheenAlpha}", activeSheen.sheenAlpha > 0.10f)
        assertTrue("Active tilt rim boost should be visible, got ${activeSheen.rimBoostAlpha}", activeSheen.rimBoostAlpha > 0.15f)
    }

    @Test
    fun coverHolographicTiltUsesTwelveDegreeBoostedRangeAndNineXCameraDistance() {
        assertEquals(9f, GlassTiltReflection.COVER_CAMERA_DISTANCE_MULTIPLIER, 1e-4f)
        assertEquals(12f, GlassTiltReflection.COVER_MAX_TILT_DEG, 1e-4f)
        assertTrue(
            "Cover tilt sensitivity must be 2.5x..3.0x, got ${GlassTiltReflection.COVER_TILT_SENSITIVITY}",
            GlassTiltReflection.COVER_TILT_SENSITIVITY in 2.5f..3.0f,
        )

        // At rest or zero weight -> exact (0, 0)
        assertEquals(0f to 0f, GlassTiltReflection.computeCoverTiltAngles(Offset.Zero))
        assertEquals(0f to 0f, GlassTiltReflection.computeCoverTiltAngles(Offset(0.9f, -0.7f), weight = 0f))

        // Small wrist tilt (0.25) -> strongly amplified (~7.8 deg) within ±12f
        val (smallX, smallY) = GlassTiltReflection.computeCoverTiltAngles(Offset(0.25f, -0.25f))
        assertTrue("Small tilt should produce noticeable 3D bend (~7-9 deg), got $smallX / $smallY", smallX in 7.0f..9.0f && smallY in 7.0f..9.0f)

        // Extreme tilt -> strictly clamped to ±12f
        val (maxX, maxY) = GlassTiltReflection.computeCoverTiltAngles(Offset(5f, 5f))
        assertEquals(-12f, maxX, 1e-4f)
        assertEquals(12f, maxY, 1e-4f)
    }

    @Test
    fun coverHolographicFoilSweepsFullWidthWithColorDodgeAlphaAndTracksSpotlightGlare() {
        val (restCenter, restAlpha) = GlassTiltReflection.computeCoverHolographicSweep(Offset.Zero)
        assertEquals(0.5f, restCenter, 1e-4f)
        assertEquals(0f, restAlpha, 1e-4f)

        // Opposite tilts sweep broadly toward -40% .. +140% with refined subdued foil alpha in 0.10f..0.18f
        val (leftCenter, leftAlpha) = GlassTiltReflection.computeCoverHolographicSweep(Offset(-0.6f, -0.4f), intensityScale = 0.5f)
        val (rightCenter, rightAlpha) = GlassTiltReflection.computeCoverHolographicSweep(Offset(0.6f, 0.4f), intensityScale = 1.4f)
        assertTrue("Left tilt should sweep past left edge toward -40%, got $leftCenter", leftCenter in -0.40f..0.0f)
        assertTrue("Right tilt should sweep past right edge toward 140%, got $rightCenter", rightCenter in 1.0f..1.40f)
        assertEquals(0.10f, leftAlpha, 1e-2f)
        assertEquals(0.18f, rightAlpha, 1e-2f)

        // Spotlight glare stays off at rest and tracks tilt direction with subdued max 15% white center
        val restSpot = GlassTiltReflection.computeCoverSpotlightGlare(400f, 400f, Offset.Zero)
        assertEquals(0f, restSpot.centerAlpha, 1e-4f)
        val rightSpot = GlassTiltReflection.computeCoverSpotlightGlare(400f, 400f, Offset(0.5f, -0.5f), intensityScale = 1.0f)
        assertTrue("Right-up tilt should move spotlight right and up, got ${rightSpot.center}", rightSpot.center.x > 300f && rightSpot.center.y < 100f)
        assertTrue("Spotlight center alpha must be within (0.08..0.15], got ${rightSpot.centerAlpha}", rightSpot.centerAlpha in 0.08f..0.15f)
    }

    @Test
    fun slidingCapsuleLayoutSatisfiesMatchParentFixedConstraintsWithoutCenteringDrift() {
        // Simulates PlayerOptionsSegmentTabs: Box(Modifier.matchParentSize().liquidSlidingCapsule(...))
        val fixed = androidx.compose.ui.unit.Constraints.fixed(width = 600, height = 96)
        val dims = LiquidCapsuleMotion.computeCapsuleLayoutDimensions(
            constraints = fixed,
            hasPlaced = true,
            animatedWidthPx = 296f,
        )
        assertEquals(296, dims[0]) // child measured to exact tab width
        assertEquals(96, dims[1])
        assertEquals(600, dims[2]) // layout width matches minWidth=600 -> zero Compose apparentToRealOffset!
        assertEquals(96, dims[3])

        // Simulates fillMaxHeight() loose width constraints
        val loose = androidx.compose.ui.unit.Constraints(minWidth = 0, maxWidth = 600, minHeight = 96, maxHeight = 96)
        val looseDims = LiquidCapsuleMotion.computeCapsuleLayoutDimensions(
            constraints = loose,
            hasPlaced = true,
            animatedWidthPx = 296f,
        )
        assertEquals(296, looseDims[0])
        assertEquals(296, looseDims[2])
    }

    @Test
    fun artistSectionsMatchesKoreanVideosAndParserReadsPlaylistShelfAndTitleParams() {
        val mv = com.prism.music.data.model.Song(id = "vid1", title = "Official MV", isVideo = true)
        val song = com.prism.music.data.model.Song(id = "song1", title = "Hit Song", isVideo = false)
        val page = com.prism.music.data.model.ArtistPage(
            id = "UC123",
            name = "Test Artist",
            thumbnail = null,
            description = null,
            subscribers = null,
            shelves = listOf(
                com.prism.music.data.model.Shelf("인기 곡", items = listOf(com.prism.music.data.model.SongItem(song))),
                com.prism.music.data.model.Shelf("동영상", items = listOf(com.prism.music.data.model.SongItem(mv)), moreBrowseId = "VLOLAK123"),
            ),
            radioPlaylistId = null,
            shufflePlaylistId = null,
        )
        val sections = com.prism.music.ui.screens.ArtistSections(page)
        assertTrue("Korean '동영상' shelf must map to ArtistSections.videos", sections.videos != null)
        assertEquals("VLOLAK123", sections.videos?.moreBrowseId)
        assertTrue("Video shelf must be detected for vertical layout", com.prism.music.ui.screens.isVideoShelf(sections.videos!!))

        // Verify Parser.shelves parses musicPlaylistShelfRenderer (used by Artist Videos VL... pages)
        val playlistJson = kotlinx.serialization.json.Json.parseToJsonElement(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicPlaylistShelfRenderer": {
                              "contents": [{
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": { "videoId": "mv_abc" },
                                  "overlay": {
                                    "musicItemThumbnailOverlayRenderer": {
                                      "content": {
                                        "musicPlayButtonRenderer": {
                                          "playNavigationEndpoint": {
                                            "watchEndpoint": {
                                              "videoId": "mv_abc",
                                              "watchEndpointMusicSupportedConfigs": {
                                                "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_OMV" }
                                              }
                                            }
                                          }
                                        }
                                      }
                                    }
                                  },
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Music Video 1" }] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Test Artist" }] } } }
                                  ]
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )
        val parsed = com.prism.music.data.innertube.Parser.shelves(playlistJson)
        assertEquals(1, parsed.size)
        assertEquals(1, parsed[0].items.size)
        val parsedVideo = parsed[0].items[0] as com.prism.music.data.model.SongItem
        assertEquals("mv_abc", parsedVideo.song.id)
        assertTrue("Parsed OMV item must be flagged as video", parsedVideo.song.isVideo)
    }

    private fun saturationOf(c: Color): Float {
        val maxC = max(c.red, max(c.green, c.blue))
        val minC = min(c.red, min(c.green, c.blue))
        val delta = maxC - minC
        if (delta < 1e-4f) return 0f
        val l = (maxC + minC) * 0.5f
        return delta / (1f - kotlin.math.abs(2f * l - 1f)).coerceAtLeast(1e-4f)
    }
}
