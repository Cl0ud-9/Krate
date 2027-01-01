package dev.cl0ud9.krate.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.cl0ud9.krate.ui.navigation.LocalTabInFront

// tells the slip when Home stops being what's looked at: another tab, or Krate put in the background. A page opened
// over Home is still part of the same visit. Being composed says nothing, as the tabs are all kept composed
@Composable
internal fun TrackHomeInFront(onChange: (Boolean) -> Unit) {
    val front = LocalTabInFront.current
    LaunchedEffect(front) { onChange(front) }
    // the whole app's lifecycle, which a page opened over Home, a rotation or a system dialog doesn't stop
    val app = ProcessLifecycleOwner.get()
    LifecycleEventEffect(Lifecycle.Event.ON_START, app) { if (front) onChange(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP, app) { if (front) onChange(false) }
}
