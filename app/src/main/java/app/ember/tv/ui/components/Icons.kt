package app.ember.tv.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons as M
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.PlaylistRemove
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Stars
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon as TvIcon
import androidx.tv.material3.LocalContentColor

/** The icons the app uses, named for what they mean here. */
@Suppress("DEPRECATION")
object Icons {
    val STAR = M.Filled.Star
    val STAR_OUTLINE = M.Outlined.StarBorder
    val PLAY = M.Filled.PlayArrow
    val CHECK = M.Filled.Check
    val PLAY_CIRCLE = M.Outlined.PlayCircle
    val ADD = M.Outlined.Add
    val CLOSE = M.Outlined.Close
    val DELETE = M.Outlined.Delete
    val RENAME = M.Outlined.DriveFileRenameOutline
    val LIST = M.Outlined.Folder
    val LIST_ACTIVE = M.Outlined.FolderSpecial
    val INFO = M.Outlined.Info
    val NEW_LIST = M.Outlined.LibraryAdd
    val SIGN_OUT = M.Outlined.Logout
    val MOVIE = M.Outlined.Movie
    val OPEN = M.Outlined.OpenInNew
    val PERSON = M.Outlined.Person
    val REMOVE = M.Outlined.PlaylistRemove
    val SEARCH = M.Outlined.Search
    val HOME = M.Outlined.Home
    val SETTINGS = M.Outlined.Settings
    val RATING = M.Outlined.Stars
    val TIMER = M.Outlined.Timer
    val SYNC = M.Outlined.Refresh
    val TV = M.Outlined.Tv
    val LIBRARY = M.Outlined.VideoLibrary
    val WATCHLISTS = M.Outlined.Bookmark
    val SAVE = M.Outlined.BookmarkBorder
}

/** An icon; [tint] defaults to the surrounding content colour. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun Icon(vector: ImageVector, size: Dp = 20.dp, tint: Color = Color.Unspecified, modifier: Modifier = Modifier) {
    TvIcon(
        vector,
        contentDescription = null,
        tint = if (tint == Color.Unspecified) LocalContentColor.current else tint,
        modifier = modifier.size(size),
    )
}
