package dev.cl0ud9.krate.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.cl0ud9.krate.platform.appContainer
import dev.cl0ud9.krate.ui.apps.AddAppFlow
import dev.cl0ud9.krate.ui.apps.SharedSuggestion
import dev.cl0ud9.krate.ui.apps.SharedSuggestionSaver
import dev.cl0ud9.krate.ui.apps.SharedSuggestions
import dev.cl0ud9.krate.ui.apps.publishedFrom
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// a link shared to "Suggest to Krate": an app Krate already carries (or one you track) opens on its own page, anything
// else opens Suggest an app with the link filled in, which can also hand it to Track an app
@Composable
internal fun SharedSuggestionSheet(navController: NavHostController) {
    val pending by SharedSuggestions.pending.collectAsStateWithLifecycle()
    val catalog = LocalContext.current.appContainer().catalogRepository
    var showing by rememberSaveable(stateSaver = SharedSuggestionSaver) { mutableStateOf<SharedSuggestion?>(null) }
    LaunchedEffect(pending) {
        val suggestion = pending ?: return@LaunchedEffect
        val existing =
            suggestion.githubRepo?.let { repo ->
                withTimeoutOrNull(CATALOG_WAIT_MS) { catalog.observeApps().first() }?.publishedFrom(repo)
            }
        if (existing != null) navController.navigateFromOutside("apps/${existing.id}") else showing = suggestion
        // only once dealt with: clearing it changes this effect's key, which would cut off the catalog wait above
        SharedSuggestions.clear()
    }
    showing?.let { suggestion ->
        // a second link shared while the sheet is up starts it afresh
        key(suggestion) {
            AddAppFlow(
                onOpenApp = { id -> navController.navigateFromTap("apps/$id") },
                onDone = { showing = null },
                shared = suggestion,
            )
        }
    }
}

private const val CATALOG_WAIT_MS = 3000L
