package com.roomly.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Graphite = Color(0xFF101112)
private val Panel = Color(0xFF1A1C1F)
private val Muted = Color(0xFF92969D)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { RoomlyApp() }
    }
}

@Composable
private fun RoomlyApp() {
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color.White, background = Graphite, surface = Panel,
        onBackground = Color.White, onSurface = Color.White
    )) {
        Surface(modifier = Modifier.fillMaxSize(), color = Graphite) { DiscoverScreen() }
    }
}

@Composable
private fun DiscoverScreen() {
    var compact by remember { mutableStateOf(false) }
    val navWidth by animateDpAsState(if (compact) 184.dp else 320.dp, label = "navWidth")
    val scrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (available.y < -8f) compact = true
                if (available.y > 8f) compact = false
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    val rooms = listOf("Tonight's cinema", "Weekend watch party", "Anime lounge")
    Box(Modifier.fillMaxSize().nestedScroll(scrollConnection)) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Spacer(Modifier.height(42.dp))
                Text("ROOMLY", color = Muted, fontSize = 12.sp, letterSpacing = 4.sp)
                Spacer(Modifier.height(12.dp))
                Text("Watch together.", color = Color.White, fontSize = 32.sp)
                Spacer(Modifier.height(8.dp))
                Text("Your people. Your screen. One moment.", color = Muted)
                Spacer(Modifier.height(28.dp))
                Text("Discover rooms", color = Color.White, fontSize = 20.sp)
            }
            items(rooms) { room ->
                Surface(color = Panel, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp)) {
                        Text(room, color = Color.White, fontSize = 18.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("A shared room is waiting for you", color = Muted, fontSize = 13.sp)
                    }
                }
            }
            item { Spacer(Modifier.height(112.dp)) }
        }
        Surface(
            color = Color(0xE6222427), shape = RoundedCornerShape(32.dp),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp).size(width = navWidth, height = 64.dp)
        ) {
            Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Explore, contentDescription = "Discover", tint = Color.White)
                Icon(Icons.Rounded.Groups, contentDescription = "Friends", tint = Muted)
                Icon(Icons.Rounded.Add, contentDescription = "Create room", tint = Muted)
                Icon(Icons.Rounded.Person, contentDescription = "Profile", tint = Muted)
            }
        }
    }
}
