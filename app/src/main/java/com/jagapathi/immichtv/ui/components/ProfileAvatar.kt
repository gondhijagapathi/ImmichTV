package com.jagapathi.immichtv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.jagapathi.immichtv.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.absoluteValue

private val WhitespaceRegex = Regex("\\s+")

/** Resolves a cached profile avatar file on [Dispatchers.IO] so composition never blocks on `stat()`. */
@Composable
fun rememberAvatarFile(
    profileId: String?,
    avatarVersion: Long,
    lookup: (String) -> File?
): File? {
    val file by produceState<File?>(initialValue = null, key1 = profileId, key2 = avatarVersion) {
        value = if (profileId == null) null else withContext(Dispatchers.IO) { lookup(profileId) }
    }
    return file
}
private val AvatarPalette = listOf(
    Color(0xFF3949AB),
    Color(0xFF00796B),
    Color(0xFF5E35B1),
    Color(0xFFC2185B),
    Color(0xFF1565C0),
    Color(0xFF6D4C41),
    Color(0xFF2E7D32),
    Color(0xFFB71C1C),
    Color(0xFFBF360C),
    Color(0xFF00838F)
)

/**
 * Circular avatar for an Immich profile. Prefers [avatarFile] from the local avatar store (so
 * inactive profiles render without an active session token), falls back to [fallbackUrl] when
 * supplied for the active profile, and shows a colored initials circle (or generic icon) beneath.
 */
@Composable
fun ProfileAvatar(
    profileId: String?,
    name: String?,
    modifier: Modifier = Modifier,
    avatarFile: File? = null,
    avatarVersion: Long = 0L,
    fallbackUrl: String? = null,
    contentDescription: String? = null,
    initialsStyle: TextStyle = MaterialTheme.typography.titleLarge
) {
    val context = LocalPlatformContext.current
    val initials = remember(name) { initialsFor(name) }
    val backgroundColor = remember(profileId, name) {
        val key = profileId ?: name
        if (key.isNullOrBlank()) null else AvatarPalette[key.hashCode().absoluteValue % AvatarPalette.size]
    }

    val imageModel = remember(context, avatarFile, avatarVersion, fallbackUrl, profileId) {
        when {
            avatarFile != null -> ImageRequest.Builder(context)
                .data(avatarFile)
                // avatarVersion bumps on every atomic overwrite/delete in ProfileAvatarStore, so
                // skip avatarFile.lastModified() (a blocking stat() syscall during composition).
                .memoryCacheKey("profile_avatar:$profileId:$avatarVersion:${avatarFile.name}")
                // Already persisted in app-private storage; avoid duplicating in Coil's shared disk cache.
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
            fallbackUrl != null -> fallbackUrl
            else -> null
        }
    }

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(backgroundColor ?: MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (initials != null) {
            Text(
                text = initials,
                style = initialsStyle.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_account_circle),
                contentDescription = if (imageModel == null) contentDescription else null,
                tint = if (backgroundColor != null) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (imageModel != null) {
            AsyncImage(
                model = imageModel,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

internal fun initialsFor(name: String?): String? {
    val parts = name?.trim()?.split(WhitespaceRegex)?.filter { it.isNotEmpty() }.orEmpty()
    if (parts.isEmpty()) return null
    val first = parts.first().firstOrNull { it.isLetterOrDigit() } ?: return null
    val second = parts.getOrNull(1)?.firstOrNull { it.isLetterOrDigit() }
    return if (second != null) "${first.uppercaseChar()}${second.uppercaseChar()}" else first.uppercaseChar().toString()
}
