package com.prism.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.prism.music.custom.LocalPrismDesignTokens
import com.prism.music.custom.PrismSynthPalette
import com.prism.music.ui.theme.GlassSurface
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalHazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/**
 * One of the Glass choices (#252) on its own small page: the cover playing and some lines, with a real piece of that glass
 * over them, drawn by the same [GlassSurface] as the tab bar, so it answers the sliders too. It only draws again when
 * something on it changes.
 */
@Composable
fun GlassSample(choice: GlassChoice, modifier: Modifier = Modifier) {
    val s = LocalAppSettings.current
    val song by LocalContainer.current.player.currentSong.collectAsState()
    val art = song?.let { com.prism.music.data.PlaylistCovers.artOf(it) }
    val scheme = MaterialTheme.colorScheme
    if (choice == GlassChoice.PRISM_SYNTH) {
        PrismSynthGlassSample(art = art, modifier = modifier)
        return
    }
    val v = LookChoices.glassValues(choice)
    val shown = s.copy(liquidGlass = v.liquid, frostedGlass = v.frosted ?: false, glassKind = v.kind ?: s.glassKind)
    val page = rememberHazeState()
    Box(modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(10.dp))) {
        Box(Modifier.fillMaxSize().hazeSource(page).background(scheme.background)) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight().background(Brush.linearGradient(listOf(Color(0xFF8A6BFF), Color(0xFFFF7A59))))) {
                    if (art != null) AsyncImage(art, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                // Lines of text, sharp, to show what the glass does to what passes behind it.
                Column(Modifier.weight(1f).fillMaxHeight().padding(8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf(0.9f, 0.6f, 0.8f, 0.5f, 0.9f, 0.7f).forEach { w ->
                        Box(Modifier.fillMaxWidth(w).height(5.dp).clip(CircleShape).background(scheme.onSurface.copy(alpha = 0.85f)))
                    }
                }
            }
        }
        CompositionLocalProvider(LocalHazeState provides page, LocalAppSettings provides shown) {
            GlassSurface(
                Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 8.dp).fillMaxWidth().height(44.dp),
                shape = RoundedCornerShape(22.dp), elevation = 3.dp,
            ) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    repeat(3) { Box(Modifier.size(12.dp).clip(CircleShape).background(scheme.onSurface)) }
                }
            }
        }
    }
}

@Composable
private fun PrismSynthGlassSample(art: Any?, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalPrismDesignTokens.current
    val crystalCut = tokens.isCrystalCut
    val synth = remember(scheme.primary, scheme.secondary, scheme.tertiary, tokens.intensityLevel, crystalCut) {
        PrismSynthPalette.fromAlbumColors(
            primary = scheme.primary,
            secondary = scheme.secondary,
            tertiary = scheme.tertiary,
            intensityLevel = tokens.intensityLevel,
            crystalCut = crystalCut,
        )
    }
    val dispersionAlpha = if (crystalCut) {
        (0.74f * tokens.prismDispersionScale).coerceIn(0.65f, 0.88f)
    } else {
        (0.58f * tokens.prismDispersionScale).coerceIn(0.36f, 0.95f)
    }
    val rimBrush = remember(synth.fiberAccent, dispersionAlpha, crystalCut) {
        Brush.linearGradient(
            listOf(
                Color(0xFF5CEBFF).copy(alpha = dispersionAlpha),
                if (crystalCut) Color.White.copy(alpha = (dispersionAlpha * 1.05f).coerceAtMost(0.92f)) else synth.fiberAccent.copy(alpha = dispersionAlpha),
                synth.fiberAccent.copy(alpha = dispersionAlpha),
                Color(0xFFB388FF).copy(alpha = dispersionAlpha * 0.92f),
                Color(0xFFFFD180).copy(alpha = dispersionAlpha * 0.85f),
            ),
        )
    }
    val dockShape = RoundedCornerShape(22.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(104.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(synth.obsidianBase)
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(synth.auroraPrimary.copy(alpha = 0.95f), Color.Transparent),
                        center = Offset(size.width * 0.22f, size.height * 0.24f),
                        radius = size.width * 0.85f,
                    ),
                )
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(synth.auroraSecondary.copy(alpha = 0.90f), Color.Transparent),
                        center = Offset(size.width * 0.86f, size.height * 0.28f),
                        radius = size.width * 0.78f,
                    ),
                )
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(synth.auroraTertiary.copy(alpha = 0.82f), Color.Transparent),
                        center = Offset(size.width * 0.54f, size.height * 0.96f),
                        radius = size.width * 0.76f,
                    ),
                )
            },
    ) {
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                synth.auroraPrimary.copy(alpha = 0.85f),
                                synth.auroraSecondary.copy(alpha = 0.75f),
                            ),
                        ),
                    ),
            ) {
                if (art != null) {
                    AsyncImage(art, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                // Obsidian optical veil over the cover half so dispersion and glow stay luminous
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    synth.obsidianBase.copy(alpha = if (crystalCut) 0.08f else 0.14f),
                                    synth.obsidianBase.copy(alpha = if (crystalCut) 0.34f else 0.56f),
                                ),
                            ),
                        ),
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                listOf(0.88f, 0.56f, 0.78f, 0.48f, 0.84f).forEachIndexed { idx, w ->
                    val barColor = if (idx == 0) {
                        synth.fiberAccent.copy(alpha = 0.94f)
                    } else {
                        Color.White.copy(alpha = if (idx == 2) 0.54f else 0.26f)
                    }
                    Box(
                        Modifier
                            .fillMaxWidth(w)
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(barColor),
                    )
                }
            }
        }

        // Signature top-right spectral spark mark
        Text(
            text = "✦",
            color = synth.fiberAccent.copy(alpha = 0.92f),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 5.dp, end = 7.dp),
        )

        // Obsidian slab or High-Transparency Cut Crystal dock preview
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .fillMaxWidth()
                .height(44.dp)
                .clip(dockShape)
                .background(
                    if (crystalCut) {
                        Brush.linearGradient(
                            0.00f to Color.White.copy(alpha = 0.14f),
                            0.44f to Color.Black.copy(alpha = 0.24f),
                            0.47f to Color.White.copy(alpha = 0.26f),
                            0.52f to Color.Black.copy(alpha = 0.26f),
                            1.00f to Color.White.copy(alpha = 0.09f),
                        )
                    } else {
                        Brush.verticalGradient(
                            listOf(
                                synth.obsidianBase.copy(alpha = 0.72f),
                                synth.obsidianBase.copy(alpha = 0.88f),
                            ),
                        )
                    },
                )
                .border(if (crystalCut) 1.8.dp else 1.1.dp, rimBrush, dockShape)
                .then(
                    if (crystalCut) {
                        Modifier
                            .padding(2.5.dp)
                            .border(0.5.dp, Color.White.copy(alpha = 0.42f), RoundedCornerShape(19.5.dp))
                    } else {
                        Modifier
                    },
                ),
        ) {
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(22.dp)
                        .height(10.dp)
                        .clip(CircleShape)
                        .background(synth.fiberAccent.copy(alpha = 0.92f)),
                )
                repeat(2) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = if (crystalCut) 0.62f else 0.42f)),
                    )
                }
            }
        }
    }
}
