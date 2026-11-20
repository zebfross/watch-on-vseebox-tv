package app.ember.tv.ui.title

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.KeyEvent
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import app.ember.tv.BuildConfig
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType
import kotlinx.coroutines.delay

/**
 * A trailer, played inside Ember: YouTube's embedded player (the IFrame
 * player websites use) in a web view, full screen. BACK closes it and you're
 * where you were; going out to the YouTube app, BACK took you further into
 * YouTube instead. OK pauses and plays, Left and Right skip 10 s.
 *
 * Some videos can't be embedded (their owners say so): [onCantEmbed] then
 * opens them in the YouTube app as before. The page is given the site's
 * address as its origin: YouTube refuses to play for a page with none.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TrailerPlayer(youtubeId: String, onClose: () -> Unit, onCantEmbed: () -> Unit) {
    val focus = remember { FocusRequester() }
    var web by remember { mutableStateOf<WebView?>(null) }
    var paused by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf(true) }
    LaunchedEffect(hint, paused) { if (hint && !paused) { delay(4_000); hint = false } }

    fun js(code: String) = web?.evaluateJavascript(code, null)

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler(onBack = onClose)
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .focusRequester(focus)
                .focusable()
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (e.key.nativeKeyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { js("toggle()"); hint = true; true }
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { js("skip(-10)"); hint = true; true }
                        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { js("skip(10)"); hint = true; true }
                        // Up and Down: nothing to move to; keep focus here.
                        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { hint = true; true }
                        else -> false
                    }
                },
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        // The remote talks to the box around it, not the page.
                        isFocusable = false
                        isFocusableInTouchMode = false
                        setBackgroundColor(AndroidColor.BLACK)
                        settings.javaScriptEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.domStorageEnabled = true
                        webChromeClient = WebChromeClient()
                        addJavascriptInterface(object {
                            @JavascriptInterface fun ended() = post { onClose() }
                            @JavascriptInterface fun cantEmbed() = post { onCantEmbed() }
                            @JavascriptInterface fun pausedChanged(p: Boolean) = post { paused = p; if (p) hint = true }
                        }, "Ember")
                        loadDataWithBaseURL(ORIGIN, page(youtubeId), "text/html", "utf-8", null)
                        web = this
                    }
                },
            )
            if (hint || paused) {
                Text(
                    (if (paused) "Paused  ·  " else "") + "OK play/pause  ·  ◀ ▶ 10 s  ·  BACK close",
                    style = EmberType.labelMd,
                    color = Ember.onSurface,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }

    DisposableEffect(Unit) {
        onDispose {
            web?.apply { loadUrl("about:blank"); stopLoading(); removeAllViews(); destroy() }
            web = null
        }
    }
}

/** The page's origin: the site's address (YouTube wants one, error 153 without). */
private val ORIGIN = BuildConfig.API_BASE.trimEnd('/') + "/"

/** YouTube's IFrame player, full screen, starting at once; tells Ember when it ends or can't play. */
private fun page(id: String): String {
    val safe = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
    return """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p{position:fixed;inset:0;width:100%;height:100%}</style>
</head><body><div id="p"></div>
<script src="https://www.youtube.com/iframe_api"></script>
<script>
var player;
function onYouTubeIframeAPIReady(){
  player = new YT.Player('p', {videoId:'$safe', width:'100%', height:'100%',
    playerVars:{autoplay:1, controls:0, rel:0, playsinline:1, iv_load_policy:3, fs:0, disablekb:1, origin:location.origin},
    events:{
      onReady:function(e){ e.target.playVideo(); },
      onStateChange:function(e){
        if (e.data===0) Ember.ended();
        if (e.data===1) Ember.pausedChanged(false);
        if (e.data===2) Ember.pausedChanged(true);
      },
      onError:function(e){ Ember.cantEmbed(); }
    }});
}
function toggle(){ if(!player||!player.getPlayerState) return; player.getPlayerState()===1 ? player.pauseVideo() : player.playVideo(); }
function skip(s){ if(!player||!player.getCurrentTime) return; player.seekTo(Math.max(0, player.getCurrentTime()+s), true); }
</script></body></html>"""
}
