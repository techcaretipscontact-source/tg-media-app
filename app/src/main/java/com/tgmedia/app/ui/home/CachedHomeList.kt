package com.tgmedia.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.ui.components.TouchKind
import com.tgmedia.app.ui.components.glassPressable
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.components.pressableTile
import com.tgmedia.app.ui.theme.LocalAppLook

/** Home with titles in their places and empty boxes instead of pictures. Every tap calls onTap. */
@Composable
fun CachedHomeList(home: CachedHome?, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalAppLook.current
    LazyColumn(modifier = modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 110.dp)) {
        item {
            val hero = home?.featured?.firstOrNull()
            Box(modifier = Modifier.fillMaxWidth().height(if (hero != null) 340.dp else 130.dp)) {
                Row(modifier = Modifier.padding(start = 20.dp, top = 72.dp)) {
                    listOf("All", "Series", "Movies", "FanDub").forEach { name ->
                        Text(
                            name,
                            color = look.text,
                            fontSize = 15.sp,
                            modifier = Modifier.pressable(onClick = onTap)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
                if (hero != null) {
                    Column(
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(start = 24.dp, end = 24.dp, bottom = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(hero.subtitle, color = look.textSecondary, fontSize = 13.sp)
                        Text(
                            hero.title,
                            color = look.text,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        if (home == null) return@LazyColumn
        if (home.featured.isNotEmpty()) {
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(home.featured) { c ->
                        Row(
                            modifier = Modifier.fillParentMaxWidth(0.76f)
                                .glassPressable(look.radius, TouchKind.Tile, onClick = onTap)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EmptyPicture(Modifier.size(width = 56.dp, height = 78.dp), 10.dp)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                CardTitle(c.title, 15)
                                Text(c.subtitle, color = look.textSecondary, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
        if (home.latest.isNotEmpty()) {
            item { SectionTitle("Latest episodes") }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(home.latest) { c ->
                        Column(
                            modifier = Modifier.fillParentMaxWidth(0.62f)
                                .glassPressable(look.radius, TouchKind.Tile, onClick = onTap)
                                .padding(8.dp)
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().height(112.dp)) {
                                EmptyPicture(Modifier.fillMaxSize(), 12.dp)
                                Text(
                                    c.badge,
                                    color = look.text,
                                    fontSize = 11.sp,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                                )
                            }
                            Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)) {
                                CardTitle(c.title, 14)
                                Text(
                                    c.subtitle,
                                    color = look.textSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
        listOf("New series" to home.series, "Movies" to home.movies, "FanDub" to home.fandubs)
            .forEach { (name, cards) ->
                if (cards.isNotEmpty()) {
                    item { SectionTitle(name) }
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(cards) { c ->
                                Column(modifier = Modifier.width(104.dp).pressableTile(onClick = onTap)) {
                                    EmptyPicture(Modifier.size(width = 104.dp, height = 146.dp), 14.dp)
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        c.title,
                                        color = look.text,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
    }
}

@Composable
private fun EmptyPicture(modifier: Modifier, corner: Dp) {
    Box(modifier = modifier.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceVariant))
}

@Composable
private fun CardTitle(text: String, size: Int) {
    Text(
        text,
        color = LocalAppLook.current.text,
        fontSize = size.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}
