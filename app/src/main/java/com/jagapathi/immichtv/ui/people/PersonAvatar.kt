package com.jagapathi.immichtv.ui.people

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size as CoilSize
import com.jagapathi.immichtv.R

/**
 * The person's face, filling a container its parent clips to a circle. A generic avatar shows
 * while it loads and stays if it can't be.
 */
@Composable
internal fun PersonAvatar(
    person: PersonUi,
    modifier: Modifier = Modifier,
    imageSize: CoilSize? = null
) {
    val context = LocalPlatformContext.current
    val model = remember(person.thumbnailUrl, imageSize, context) {
        if (imageSize == null) {
            person.thumbnailUrl
        } else {
            ImageRequest.Builder(context)
                .data(person.thumbnailUrl)
                .memoryCacheKey(person.thumbnailUrl)
                .size(imageSize)
                .scale(Scale.FILL)
                .precision(Precision.INEXACT)
                .build()
        }
    }
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(
            painter = painterResource(R.drawable.ic_account_circle),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxSize(0.5f)
        )
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}
