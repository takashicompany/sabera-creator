package glass.sabase.pluginmaker.app

import androidx.compose.runtime.Composable

/** iOS ではまだ写真への保存を作っていないので、ボタンを出さない */
@Composable
internal actual fun rememberGlassShotStore(): GlassShotStore? = null
