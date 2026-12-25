package com.rishdeskdroid.app.desktop

import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rishdeskdroid.app.data.AppInfo
import com.rishdeskdroid.app.data.AppRepository
import com.rishdeskdroid.app.data.LauncherPrefs
import com.rishdeskdroid.app.data.RecentStore
import com.rishdeskdroid.app.data.dockApps
import com.rishdeskdroid.app.ui.AppIconImage
import com.rishdeskdroid.app.ui.GlassTheme
import com.rishdeskdroid.app.ui.Wallpaper
import com.rishdeskdroid.app.ui.glass
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

/** The RishDesk desktop shown on the external display: apps, search and a taskbar. */
class DesktopActivity : ComponentActivity() {

    private lateinit var repo: AppRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DesktopController.init(this)
        RecentStore.ensureLoaded(this)
        repo = AppRepository(this)
        val prefs = LauncherPrefs(this)
        setContent {
            GlassTheme {
                BackHandler { } // The desktop is the bottom of the stack on its screen
                Desktop(prefs, repo.apps)
            }
        }
    }

    /** Visible in logcat only; used to check that the trackpad really reaches this screen. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) Log.d("RishDesk", "desktop touched")
        return super.dispatchTouchEvent(event)
    }

    override fun onStart() {
        super.onStart()
        repo.reload()
    }

    override fun onResume() {
        super.onResume()
        // When the screen is unplugged Android moves this activity to the phone: close it there
        @Suppress("DEPRECATION")
        if (windowManager.defaultDisplay.displayId == Display.DEFAULT_DISPLAY) finish()
    }

    override fun onDestroy() {
        repo.close()
        super.onDestroy()
    }
}

@Composable
private fun Desktop(prefs: LauncherPrefs, apps: List<AppInfo>) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
            delay(10_000)
        }
    }
    val visible = apps.filter {
        it.packageName !in prefs.hiddenApps && it.label.contains(query.trim(), ignoreCase = true)
    }
    val pinned = dockApps(prefs, apps)
    val recent = RecentStore.recents
        .mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
        .filter { app -> pinned.none { it.packageName == app.packageName } }

    fun open(app: AppInfo) {
        DesktopController.launch(context, app, prefs.windowedApps)
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF14163A))) {
        Wallpaper(prefs, blurred = false)
        Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search apps") },
                singleLine = true,
                modifier = Modifier.width(360.dp),
            )
            LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(visible, key = { it.key }) { app ->
                    Column(
                        Modifier.clip(RoundedCornerShape(14.dp)).clickable { open(app) }.padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AppIconImage(app, 52.dp)
                        Text(
                            app.label,
                            color = Color.White,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(18.dp), prefs.glassOpacity, dark = true)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(pinned + recent, key = { it.key }) { app ->
                        Box(Modifier.clickable(onClickLabel = "Open ${app.label}") { open(app) }) {
                            AppIconImage(app, 40.dp)
                        }
                    }
                }
                Text(time, color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(start = 16.dp))
            }
        }
    }
}
