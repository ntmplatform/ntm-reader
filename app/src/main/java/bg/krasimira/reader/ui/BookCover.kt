package bg.krasimira.reader.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import bg.krasimira.reader.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bg.krasimira.reader.ui.theme.Literata
import bg.krasimira.reader.ui.theme.Lyra
import coil.compose.AsyncImage
import kotlin.math.abs

/** The cover image when the book has one, otherwise a typographic cover coloured by the title. */
@Composable
internal fun BookCover(title: String, author: String, cover: String, modifier: Modifier, radius: Dp = 6.dp,
                       titleSize: TextUnit? = null, authorSize: TextUnit = 9.sp, padding: Dp = 6.dp) {
    val shape = RoundedCornerShape(radius)
    if (cover.isNotBlank()) {
        AsyncImage(cover, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape).background(Lyra.CoverPalette[abs(title.hashCode()) % Lyra.CoverPalette.size]))
        return
    }
    Column(modifier.clip(shape).background(Lyra.CoverPalette[abs(title.hashCode()) % Lyra.CoverPalette.size]).padding(padding),
        verticalArrangement = Arrangement.SpaceBetween) {
        if (titleSize != null) {
            Text(title, color = Color.White, fontFamily = Literata, fontWeight = FontWeight.Bold, fontSize = titleSize,
                lineHeight = titleSize * 1.1f, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (author.isNotBlank()) Text(author, color = Color.White.copy(alpha = .85f), fontSize = authorSize, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The NTM logo on a white tile; the corner radius follows the 72/20 ratio of the design. */
@Composable
internal fun AppLogo(size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 20f / 72f)).background(Color.White)
        .outlined(Color(0xFFE3E5EE), size * 20f / 72f), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ntm_logo), contentDescription = "NTM Reader", modifier = Modifier.width(size * 0.76f))
    }
}
