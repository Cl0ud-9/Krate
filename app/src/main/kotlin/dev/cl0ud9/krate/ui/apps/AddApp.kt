package dev.cl0ud9.krate.ui.apps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.cl0ud9.krate.ui.navigation.LocalTabInFront
import dev.cl0ud9.krate.ui.navigation.glassRim
import dev.cl0ud9.krate.ui.navigation.pressable
import dev.cl0ud9.krate.ui.theme.ShapeCache
import dev.cl0ud9.krate.voice.KrateMemory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// as tall as the round header buttons beside it
private val AddButtonHeight = 40.dp

private const val ICON_ONLY_FONT_SCALE = 1.6f

// the Apps tab's "+": the way to get an app that isn't here, one tap from anywhere on the tab
@Composable
fun AddAppAction(onOpenApp: (String) -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    // a word beside the plus, so it reads as "get an app that isn't here" rather than an unlabelled button
    Button(
        onClick = {
            adding = true
            KrateMemory.addHintDone = true
        },
        modifier = Modifier.heightIn(min = AddButtonHeight),
        contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
        colors =
            ButtonDefaults.buttonColors(
                // a tonal pill, so it reads as a button on the header's colour wash, quieter than Settings beside it
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
    ) {
        // at the biggest text sizes the word would squeeze the tab's title to nothing, so the plus stands alone
        val wordFits = LocalDensity.current.fontScale < ICON_ONLY_FONT_SCALE
        Icon(
            Icons.Rounded.Add,
            contentDescription = if (wordFits) null else "Add app",
            modifier = Modifier.size(20.dp),
        )
        if (wordFits) {
            Spacer(modifier = Modifier.width(6.dp))
            Text("Add app", style = MaterialTheme.typography.labelLarge)
        }
    }
    // the tab stays loaded when another comes in front, so its sheet steps aside with it
    if (adding && LocalTabInFront.current) AddAppFlow(onOpenApp = onOpenApp, onDone = { adding = false })
}

// adding an app: paste its link to follow it yourself, or, from there, suggest it for everyone. A link shared to Krate
// starts on the suggestion instead, filled in
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddAppFlow(
    onOpenApp: (String) -> Unit,
    onDone: () -> Unit,
    shared: SharedSuggestion? = null,
) {
    var suggesting by rememberSaveable { mutableStateOf(shared != null) }
    // what has been filled in so far, carried from one sheet to the other
    var draft by rememberSaveable(stateSaver = SharedSuggestionSaver) { mutableStateOf(shared) }
    if (suggesting) {
        SuggestAppSheet(
            onDismiss = onDone,
            initial = draft,
            onTrackInstead = {
                draft = it
                suggesting = false
            },
        )
    } else {
        TrackAppSheet(
            onDismiss = onDone,
            onOpenApp = onOpenApp,
            initialLink = draft?.link.orEmpty(),
            onSuggestInstead = { link ->
                draft = (draft ?: SharedSuggestion("", "")).relinked(link)
                suggesting = true
            },
        )
    }
}

// one sheet slides away before the other rises, rather than being swapped out from under the finger; a drag that
// catches it on the way down calls the change off
@OptIn(ExperimentalMaterial3Api::class)
internal fun CoroutineScope.afterHiding(
    sheetState: SheetState,
    then: () -> Unit,
) {
    launch { sheetState.hide() }.invokeOnCompletion { cause -> if (cause == null) then() }
}

// keeps a suggestion through a rotation; an empty list stands for none
internal val SharedSuggestionSaver =
    listSaver<SharedSuggestion?, String>(
        save = { it?.run { listOf(name, link, why, githubRepo.orEmpty()) }.orEmpty() },
        restore = { saved ->
            val (name, link, why) = saved
            SharedSuggestion(name, link, why, githubRepo = saved.last().ifEmpty { null })
        },
    )

// a one-line nudge at the top of the list until the "+" has been found, or the nudge put away
@Composable
internal fun AddAppHint(
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth().glassRim(ShapeCache.rounded16).pressable(ShapeCache.rounded16, onOpen),
        shape = ShapeCache.rounded16,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 6.dp, end = 4.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                text = "Missing an app? Add it with a link.",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(18.dp))
            }
        }
    }
}
