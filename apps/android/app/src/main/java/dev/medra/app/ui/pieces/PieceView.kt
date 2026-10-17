package dev.medra.app.ui.pieces

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.medra.app.data.Piece
import dev.medra.app.data.Poster

@Composable
fun PieceView(piece: Piece, modifier: Modifier = Modifier) {
  when (piece) {
    is Piece.Text -> TextPiece(piece, modifier)
    is Piece.Photo -> PhotoPiece(piece, modifier)
    is Piece.Posters -> PostersPiece(piece, modifier)
  }
}

@Composable
private fun TextPiece(piece: Piece.Text, modifier: Modifier) {
  val colors = MaterialTheme.colorScheme
  Text(piece.text, style = MaterialTheme.typography.bodyLarge, color = if (piece.muted) colors.onSurfaceVariant else colors.onBackground, modifier = modifier)
}

/** A photo with its title over it, on glass: the photo shows through and the text reads on it. */
@Composable
private fun PhotoPiece(piece: Piece.Photo, modifier: Modifier) {
  Box(modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp))) {
    Image(painterResource(piece.image), contentDescription = piece.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f))
    if (piece.title != null) {
      Column(
        Modifier.align(Alignment.BottomStart).padding(10.dp).background(Glass, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
      ) {
        Text(piece.title, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
        if (piece.sub != null) Text(piece.sub, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.82f))
      }
    }
  }
}

@Composable
private fun PostersPiece(piece: Piece.Posters, modifier: Modifier) {
  LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(piece.items, key = { it.title }) { PosterCard(it) } }
}

@Composable
private fun PosterCard(poster: Poster) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.width(150.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Box(Modifier.fillMaxWidth().height(214.dp).clip(RoundedCornerShape(22.dp))) {
      Image(painterResource(poster.image), contentDescription = poster.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(214.dp))
      Text(
        text = poster.mark,
        style = MaterialTheme.typography.labelMedium,
        color = colors.onSurface,
        modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).background(colors.surfaceContainer.copy(alpha = 0.86f), RoundedCornerShape(percent = 50)).padding(horizontal = 9.dp, vertical = 5.dp),
      )
    }
    Text(poster.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp), maxLines = 1)
    Text(poster.text, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
  }
}

private val Glass = Color(0x8C101214)
