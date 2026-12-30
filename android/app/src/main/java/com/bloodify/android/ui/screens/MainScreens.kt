package com.bloodify.android.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bloodify.android.R
import com.bloodify.android.core.*
import com.bloodify.android.ui.BloodifyUiState
import com.bloodify.android.ui.BloodifyViewModel
import com.bloodify.android.ui.NavTab
import com.bloodify.android.ui.theme.BloodifyColors
import com.bloodify.android.ui.theme.Geist
import com.bloodify.android.ui.theme.InstrumentSerif
import java.util.Calendar

private fun greetingForHour(): String {
    val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return when {
        h < 5 -> "Still up"
        h < 12 -> "Good morning"
        h < 18 -> "Good afternoon"
        else -> "Good evening"
    }
}

@Composable
fun HomeScreen(
    state: BloodifyUiState,
    vm: BloodifyViewModel,
    onRequestAudioPermission: () -> Unit
) {
    val ctx = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 160.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(R.drawable.bloodify_mark),
                        contentDescription = "Bloodify",
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Text(
                        text = greetingForHour(),
                        fontFamily = InstrumentSerif,
                        fontSize = 38.sp,
                        color = Color.White
                    )
                }
                IconButton(
                    onClick = { vm.setShowVisualizer(true) },
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(BloodifyColors.Raised)
                ) {
                    Icon(Icons.Rounded.AutoAwesome, "Open Visualizer", tint = BloodifyColors.Bright, modifier = Modifier.size(20.dp))
                }
            }
        }

        // Quick-access tiles (On This Phone + Liked Songs + Recent)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    QuickTile(
                        title = "On This Phone",
                        subtitle = "${state.localTracks.size} songs",
                        icon = Icons.Rounded.PhoneAndroid,
                        accent = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (!state.hasAudioPermission) onRequestAudioPermission()
                        vm.openLocalSongsDetail()
                    }
                    if (state.signedInUser != null) {
                        QuickTile(
                            title = "Liked Songs",
                            subtitle = "${state.likedCount} songs",
                            icon = Icons.Rounded.Favorite,
                            accent = false,
                            modifier = Modifier.weight(1f)
                        ) {
                            vm.openLikedSongsDetail()
                        }
                    } else {
                        QuickTile(
                            title = "Visualizers",
                            subtitle = "${state.visuals.size} GPU looks",
                            icon = Icons.Rounded.AutoAwesome,
                            accent = false,
                            modifier = Modifier.weight(1f)
                        ) {
                            vm.setShowVisualizer(true)
                        }
                    }
                }
            }
        }

        // Sign-in hero card when not signed in
        if (state.signedInUser == null) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF28080F), BloodifyColors.Raised)
                            )
                        )
                        .border(1.dp, BloodifyColors.Blood.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Bloodify for Android",
                        fontFamily = InstrumentSerif,
                        fontSize = 28.sp,
                        color = Color.White
                    )
                    Text(
                        text = "Native Blood 0.0.25 ARM64 core: 320 kbps Ogg Vorbis, 10-band RBJ Equalizer, 5 OpenGL ES 3.0 GPU visualizers, and your Spotify library.",
                        fontFamily = Geist,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        color = BloodifyColors.Dim
                    )
                    if (!state.authError.isNullOrBlank()) {
                        Text(state.authError, fontFamily = Geist, fontSize = 12.5.sp, color = BloodifyColors.Bright)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { vm.signInWithSpotify(ctx) },
                            enabled = !state.signingIn,
                            colors = ButtonDefaults.buttonColors(containerColor = BloodifyColors.Blood),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            if (state.signingIn) {
                                CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Waiting for Spotify…", fontFamily = Geist, fontWeight = FontWeight.SemiBold, color = Color.White)
                            } else {
                                Text("Sign in with Spotify", fontFamily = Geist, fontWeight = FontWeight.SemiBold, color = Color.White)
                            }
                        }
                        if (state.signingIn) {
                            TextButton(onClick = { vm.cancelSignIn() }) {
                                Text("Cancel", color = BloodifyColors.Dim)
                            }
                        }
                    }
                }
            }
        }

        if (state.loadingHome && state.recent.isEmpty() && state.madeForYou.isEmpty()) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = BloodifyColors.Blood)
                }
            }
        }

        if (state.recent.isNotEmpty()) {
            item {
                ShelfSection("Recently played", state.recent) { card ->
                    vm.openSpotifyCard(card.uri, card.name, card.coverUrl)
                }
            }
        }

        if (state.madeForYou.isNotEmpty()) {
            item {
                ShelfSection("Made for you", state.madeForYou) { card ->
                    vm.openSpotifyCard(card.uri, card.name, card.coverUrl)
                }
            }
        }

        if (state.newReleases.isNotEmpty()) {
            item {
                ShelfSection("New releases", state.newReleases) { card ->
                    vm.openSpotifyCard(card.uri, card.name, card.coverUrl)
                }
            }
        }

        if (state.localTracks.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("On This Phone", fontFamily = Geist, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = Color.White)
                    Text(
                        "See all",
                        fontFamily = Geist,
                        fontSize = 13.sp,
                        color = BloodifyColors.Bright,
                        modifier = Modifier.clickable { vm.openLocalSongsDetail() }
                    )
                }
            }
            itemsIndexed(state.localTracks.take(8)) { idx, track ->
                TrackRow(
                    track = track,
                    isPlaying = state.currentTrack?.uri == track.uri,
                    onClick = { vm.playFromList(state.localTracks, idx) }
                )
            }
        }
    }
}

@Composable
private fun QuickTile(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(62.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(BloodifyColors.Raised)
            .border(1.dp, BloodifyColors.Border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(62.dp)
                .background(if (accent) BloodifyColors.Blood else Color(0xFF28171B)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontFamily = Geist, fontSize = 11.5.sp, color = BloodifyColors.Dim, maxLines = 1)
        }
    }
}

@Composable
private fun ShelfSection(title: String, cards: List<CardItem>, onCardClick: (CardItem) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, fontFamily = Geist, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = Color.White)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cards) { card ->
                Column(
                    modifier = Modifier
                        .width(142.dp)
                        .clickable { onCardClick(card) },
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AsyncImage(
                        model = card.coverUrl.ifBlank { null },
                        contentDescription = card.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(142.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(BloodifyColors.Raised)
                    )
                    Text(card.name, fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = BloodifyColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (card.by.isNotBlank()) {
                        Text(card.by, fontFamily = Geist, fontSize = 12.sp, color = BloodifyColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
fun SearchScreen(state: BloodifyUiState, vm: BloodifyViewModel) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text("Search", fontFamily = InstrumentSerif, fontSize = 38.sp, color = Color.White)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = { vm.updateSearchQuery(it) },
            placeholder = { Text("Songs, artists, albums, local files…", fontFamily = Geist, color = BloodifyColors.Faint) },
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = BloodifyColors.Dim) },
            trailingIcon = {
                if (state.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { vm.updateSearchQuery("") }) {
                        Icon(Icons.Rounded.Close, "Clear", tint = BloodifyColors.Faint)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(999.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = BloodifyColors.Raised,
                unfocusedContainerColor = BloodifyColors.Raised,
                focusedBorderColor = BloodifyColors.Bright,
                unfocusedBorderColor = BloodifyColors.Border,
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                cursorColor = BloodifyColors.Bright
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(14.dp))

        if (state.searching) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = BloodifyColors.Blood)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 160.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val res = state.searchResults
                if (res.songs.isNotEmpty()) {
                    item {
                        Text("Songs", fontFamily = Geist, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Color.White, modifier = Modifier.padding(vertical = 4.dp))
                    }
                    itemsIndexed(res.songs) { idx, track ->
                        TrackRow(
                            track = track,
                            isPlaying = state.currentTrack?.uri == track.uri,
                            onClick = { vm.playFromList(res.songs, idx) }
                        )
                    }
                }
                if (res.artists.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(8.dp))
                        ShelfSection("Artists", res.artists) { vm.openSpotifyCard(it.uri, it.name, it.coverUrl) }
                    }
                }
                if (res.albums.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(8.dp))
                        ShelfSection("Albums", res.albums) { vm.openSpotifyCard(it.uri, it.name, it.coverUrl) }
                    }
                }
                if (res.playlists.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(8.dp))
                        ShelfSection("Playlists", res.playlists) { vm.openSpotifyCard(it.uri, it.name, it.coverUrl) }
                    }
                }
            }
        }
    }
}

@Composable
fun LibraryScreen(
    state: BloodifyUiState,
    vm: BloodifyViewModel,
    onRequestAudioPermission: () -> Unit
) {
    var filter by remember { mutableIntStateOf(0) } // 0=All, 1=Playlists, 2=Albums, 3=Artists
    val chips = listOf("All", "Playlists", "Albums", "Artists")

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 160.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("Library", fontFamily = InstrumentSerif, fontSize = 38.sp, color = Color.White)
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(chips) { idx, label ->
                    val on = filter == idx
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (on) BloodifyColors.Blood else BloodifyColors.WhiteGlass)
                            .clickable { filter = idx }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(label, fontFamily = Geist, fontWeight = FontWeight.Medium, fontSize = 13.sp, color = Color.White)
                    }
                }
            }
        }

        // Always pinned: On This Phone + Liked Songs
        if (filter == 0) {
            item {
                LibraryRowItem(
                    title = "On This Phone",
                    subtitle = "${state.localTracks.size} local files • Offline Blood EQ",
                    coverUrl = "",
                    icon = Icons.Rounded.PhoneAndroid,
                    iconBg = BloodifyColors.Blood
                ) {
                    if (!state.hasAudioPermission) onRequestAudioPermission()
                    vm.openLocalSongsDetail()
                }
            }
            if (state.signedInUser != null) {
                item {
                    LibraryRowItem(
                        title = "Liked Songs",
                        subtitle = "Playlist • ${state.likedCount} songs",
                        coverUrl = "",
                        icon = Icons.Rounded.Favorite,
                        iconBg = Color(0xFF4C0D1A)
                    ) { vm.openLikedSongsDetail() }
                }
            }
        }

        if (filter == 0 || filter == 1) {
            items(state.playlists) { pl ->
                LibraryRowItem(
                    title = pl.name,
                    subtitle = buildString {
                        append("Playlist")
                        if (pl.owner.isNotBlank()) append(" • ${pl.owner}")
                        if (pl.folder.isNotBlank()) append(" • ${pl.folder}")
                    },
                    coverUrl = pl.coverUrl,
                    icon = Icons.Rounded.QueueMusic,
                    iconBg = BloodifyColors.Raised
                ) { vm.openSpotifyCard(pl.uri, pl.name, pl.coverUrl) }
            }
        }
        if (filter == 0 || filter == 2) {
            items(state.savedAlbums) { al ->
                LibraryRowItem(
                    title = al.name,
                    subtitle = "Album • ${al.by}",
                    coverUrl = al.coverUrl,
                    icon = Icons.Rounded.Album,
                    iconBg = BloodifyColors.Raised
                ) { vm.openSpotifyCard(al.uri, al.name, al.coverUrl) }
            }
        }
        if (filter == 0 || filter == 3) {
            items(state.savedArtists) { ar ->
                LibraryRowItem(
                    title = ar.name,
                    subtitle = "Artist",
                    coverUrl = ar.coverUrl,
                    icon = Icons.Rounded.Person,
                    iconBg = BloodifyColors.Raised
                ) { vm.openSpotifyCard(ar.uri, ar.name, ar.coverUrl) }
            }
        }
    }
}

@Composable
private fun LibraryRowItem(
    title: String,
    subtitle: String,
    coverUrl: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconBg: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            if (coverUrl.isNotBlank()) {
                AsyncImage(model = coverUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = BloodifyColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontFamily = Geist, fontSize = 12.5.sp, color = BloodifyColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ListDetailScreen(state: BloodifyUiState, vm: BloodifyViewModel) {
    val detail = state.openDetail ?: return
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 160.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.closeDetail() }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White)
                }
                Text("Back", fontFamily = Geist, fontSize = 14.sp, color = BloodifyColors.Dim, modifier = Modifier.clickable { vm.closeDetail() })
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(BloodifyColors.Raised),
                    contentAlignment = Alignment.Center
                ) {
                    if (detail.coverUrl.isNotBlank()) {
                        AsyncImage(model = detail.coverUrl, contentDescription = detail.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Rounded.MusicNote, null, tint = BloodifyColors.Blood, modifier = Modifier.size(38.dp))
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(detail.name, fontFamily = InstrumentSerif, fontSize = 30.sp, lineHeight = 32.sp, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (detail.by.isNotBlank()) {
                        Text(detail.by, fontFamily = Geist, fontSize = 13.5.sp, color = BloodifyColors.Dim)
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                Button(
                    onClick = { vm.playFromList(detail.tracks, 0, shuffled = false) },
                    enabled = detail.tracks.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = BloodifyColors.Blood),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Play", fontFamily = Geist, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
                OutlinedButton(
                    onClick = { vm.playFromList(detail.tracks, 0, shuffled = true) },
                    enabled = detail.tracks.isNotEmpty(),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Icon(Icons.Rounded.Shuffle, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Shuffle", fontFamily = Geist, color = Color.White)
                }
            }
        }
        if (state.loadingDetail) {
            item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = BloodifyColors.Blood)
                }
            }
        } else if (detail.tracks.isEmpty()) {
            item {
                Text("No songs found here yet.", fontFamily = Geist, color = BloodifyColors.Dim, modifier = Modifier.padding(vertical = 24.dp))
            }
        } else {
            itemsIndexed(detail.tracks) { idx, track ->
                TrackRow(
                    track = track,
                    isPlaying = state.currentTrack?.uri == track.uri,
                    onClick = { vm.playFromList(detail.tracks, idx) }
                )
            }
        }
        if (detail.albums.isNotEmpty()) {
            item {
                Spacer(Modifier.height(12.dp))
                ShelfSection("Discography", detail.albums) { vm.openSpotifyCard(it.uri, it.name, it.coverUrl) }
            }
        }
    }
}

@Composable
fun TrackRow(track: TrackItem, isPlaying: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isPlaying) BloodifyColors.Blood.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(BloodifyColors.Raised),
            contentAlignment = Alignment.Center
        ) {
            if (track.coverUrl.isNotBlank()) {
                AsyncImage(model = track.coverUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Rounded.MusicNote, null, tint = BloodifyColors.Faint, modifier = Modifier.size(20.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.name,
                fontFamily = Geist,
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp,
                color = if (isPlaying) BloodifyColors.Bright else BloodifyColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (track.album.isNotBlank()) "${track.artist} • ${track.album}" else track.artist,
                fontFamily = Geist,
                fontSize = 12.5.sp,
                color = BloodifyColors.Dim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = formatClock(track.durationMs),
            fontFamily = Geist,
            fontSize = 12.sp,
            color = BloodifyColors.Faint
        )
    }
}

@Composable
fun SettingsScreen(
    state: BloodifyUiState,
    vm: BloodifyViewModel,
    onRequestAudioPermission: () -> Unit
) {
    val ctx = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 160.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Settings", fontFamily = InstrumentSerif, fontSize = 40.sp, color = Color.White)
        }
        item {
            SettingCard(
                title = "Spotify",
                subtitle = if (state.signedInUser != null) "Signed in as ${state.signedInUser}" else "Not signed in",
                buttonLabel = if (state.signedInUser != null) "Sign out" else if (state.signingIn) "Waiting…" else "Sign in",
                accent = state.signedInUser == null
            ) {
                if (state.signedInUser != null) vm.signOut() else vm.signInWithSpotify(ctx)
            }
        }
        if (state.signedInUser != null) {
            item {
                StandaloneEngineCard(state = state, vm = vm)
            }
        }
        item {
            SettingCard(
                title = "On This Phone",
                subtitle = "${state.localTracks.size} local audio files indexed via MediaStore",
                buttonLabel = "Rescan",
                accent = false
            ) {
                if (!state.hasAudioPermission) onRequestAudioPermission() else vm.scanLocalMusic()
            }
        }
        item {
            SettingCard(
                title = "Equalizer",
                subtitle = if (state.eq.enabled) "Active (Blood 10-band RBJ + Limiter)" else "Off",
                buttonLabel = "Open",
                accent = false
            ) { vm.selectTab(NavTab.EQUALIZER) }
        }
        item {
            val mb = (state.cacheBytes + 500_000L) / 1_000_000L
            SettingCard(
                title = "Kept songs cache",
                subtitle = "$mb MB cached in app storage (up to 400 MB LRU)",
                buttonLabel = "Clear",
                accent = false
            ) { vm.clearSongCache() }
        }
        if (state.signedInUser != null) {
            item {
                SettingCard(
                    title = "Spotify Connect devices",
                    subtitle = if (state.connectDevices.isEmpty()) "No active devices seen yet"
                    else state.connectDevices.joinToString(", ") { it.name },
                    buttonLabel = "Refresh",
                    accent = false
                ) { vm.refreshDevices() }
            }
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(BloodifyColors.Raised)
                    .border(1.dp, BloodifyColors.Border, RoundedCornerShape(14.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("About Bloodify for Android", fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Color.White)
                Text(
                    "Native Android ARM64 port of awesamarth/bloodify (0.2.4) compiled with Blood 0.0.25 (libbloodify_core.so v${state.coreVersion}), AAudio, OpenGL ES 3.00 & Jetpack Compose.",
                    fontFamily = Geist,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = BloodifyColors.Dim
                )
            }
        }
    }
}

@Composable
private fun SettingCard(
    title: String,
    subtitle: String,
    buttonLabel: String,
    accent: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(BloodifyColors.Raised)
            .border(1.dp, BloodifyColors.Border, RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp, color = Color.White)
            Text(subtitle, fontFamily = Geist, fontSize = 12.5.sp, color = BloodifyColors.Dim)
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (accent) BloodifyColors.Blood else BloodifyColors.WhiteGlassStrong)
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(buttonLabel, fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color.White)
        }
    }
}

@Composable
private fun StandaloneEngineCard(
    state: BloodifyUiState,
    vm: BloodifyViewModel
) {
    val ctx = LocalContext.current
    var clientIdInput by remember { mutableStateOf("") }
    var useAltRedirect by remember { mutableStateOf(false) } // false=8989/login, true=8888/callback
    val redirPort = if (useAltRedirect) 8888 else 8989
    val redirPath = if (useAltRedirect) "/callback" else "/login"
    val redirDisplay = "http://127.0.0.1:$redirPort$redirPath"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(BloodifyColors.Raised)
            .border(
                1.dp,
                if (state.webEngineReady) BloodifyColors.Blood.copy(alpha = 0.6f) else BloodifyColors.Border,
                RoundedCornerShape(14.dp)
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Standalone Audio Engine",
                    fontFamily = Geist,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.5.sp,
                    color = Color.White
                )
                Text(
                    "Play Spotify Premium inside Bloodify (Widevine DRM) without opening the Spotify app.",
                    fontFamily = Geist,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = BloodifyColors.Dim
                )
            }
        }

        val connectedCid = state.connectedAppClientId
        if (!connectedCid.isNullOrBlank()) {
            val masked = if (connectedCid.length >= 12) {
                "${connectedCid.take(8)}••••${connectedCid.takeLast(4)}"
            } else connectedCid
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (state.webEngineReady) Color(0xFF22C55E) else BloodifyColors.Bright)
                )
                Text(
                    text = "${state.webEngineStatus ?: "Connected"} • App $masked",
                    fontFamily = Geist,
                    fontSize = 12.5.sp,
                    color = BloodifyColors.Text
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.restartWebEngine() },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("Reconnect", fontFamily = Geist, fontSize = 12.5.sp, color = Color.White)
                }
                OutlinedButton(
                    onClick = { vm.disconnectSpotifyApp() },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("Disconnect", fontFamily = Geist, fontSize = 12.5.sp, color = BloodifyColors.Dim)
                }
            }
        } else {
            OutlinedTextField(
                value = clientIdInput,
                onValueChange = { clientIdInput = it.filter { ch -> !ch.isWhitespace() }.take(32) },
                placeholder = { Text("Spotify Developer Client ID (32 hex chars)", fontFamily = Geist, fontSize = 13.sp, color = BloodifyColors.Faint) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BloodifyColors.Blood,
                    unfocusedBorderColor = BloodifyColors.Border,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = BloodifyColors.Bright
                )
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !useAltRedirect,
                    onClick = { useAltRedirect = false },
                    label = { Text(":8989/login", fontFamily = Geist, fontSize = 11.5.sp) }
                )
                FilterChip(
                    selected = useAltRedirect,
                    onClick = { useAltRedirect = true },
                    label = { Text(":8888/callback", fontFamily = Geist, fontSize = 11.5.sp) }
                )
            }
            Text(
                "In developer.spotify.com -> your app -> enable Web API + Web Playback SDK and add Redirect URI: $redirDisplay",
                fontFamily = Geist,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = BloodifyColors.Faint
            )
            if (!state.appAuthError.isNullOrBlank()) {
                Text(
                    state.appAuthError,
                    fontFamily = Geist,
                    fontSize = 12.sp,
                    color = BloodifyColors.Bright
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { vm.connectSpotifyApp(ctx, clientIdInput, redirPort, redirPath) },
                    enabled = !state.connectingApp && clientIdInput.length == 32,
                    colors = ButtonDefaults.buttonColors(containerColor = BloodifyColors.Blood),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    if (state.connectingApp) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Waiting for browser…", fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color.White)
                    } else {
                        Text("Connect Standalone Engine", fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color.White)
                    }
                }
                if (state.connectingApp) {
                    TextButton(onClick = { vm.cancelAppConnect() }) {
                        Text("Cancel", fontFamily = Geist, fontSize = 12.5.sp, color = BloodifyColors.Dim)
                    }
                }
            }
        }
    }
}
