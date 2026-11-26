package app.ferry

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.ferry.placeholder.PlaceholderScreen
import app.ferry.ui.theme.FerryTheme
import dagger.hilt.android.AndroidEntryPoint

/** 唯一的 Activity（单 Activity 架构）；页面切换以后在 Compose 内完成。 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FerryTheme { PlaceholderScreen() }
        }
    }
}
