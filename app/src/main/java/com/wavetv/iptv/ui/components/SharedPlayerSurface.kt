package com.wavetv.iptv.ui.components

import android.view.LayoutInflater
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.wavetv.iptv.R
import com.wavetv.iptv.player.PlayerController

@Composable
fun SharedPlayerSurface(
    playerController: PlayerController,
    useTextureView: Boolean,
    modifier: Modifier = Modifier
) {
    var createdView by remember(useTextureView) { mutableStateOf<PlayerView?>(null) }

    DisposableEffect(createdView) {
        val view = createdView
        if (view != null) {
            playerController.attachView(view)
        }
        onDispose {
            if (view != null) {
                playerController.detachView(view)
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val layoutId = if (useTextureView) {
                R.layout.player_view_texture
            } else {
                R.layout.player_view_surface
            }
            val view = LayoutInflater.from(ctx).inflate(layoutId, null, false) as PlayerView
            view.isFocusable = false
            view.isFocusableInTouchMode = false
            createdView = view
            playerController.attachView(view)
            view
        },
        update = { view ->
            if (createdView !== view) {
                createdView = view
                playerController.attachView(view)
            }
        }
    )
}
