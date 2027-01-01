package dev.cl0ud9.krate.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController

// how the screen holding the tabs gives way to a pushed page and comes back. Switching between the tabs themselves
// is TabsHost's: all three live inside this one screen
private const val FADE_DURATION_MS = 180
private const val TAB_ENTER_INITIAL_SCALE = 0.94f

private fun NavBackStackEntry.isTabs(): Boolean = destination.route == TABS_ROUTE

private fun fadeAndGrow(): EnterTransition =
    fadeIn(animationSpec = tween(FADE_DURATION_MS)) +
        scaleIn(initialScale = TAB_ENTER_INITIAL_SCALE, animationSpec = tween(FADE_DURATION_MS))

private fun fade(): ExitTransition = fadeOut(animationSpec = tween(FADE_DURATION_MS))

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.underPageEnter(
    navController: NavHostController,
): EnterTransition =
    when {
        ArrivalFromOutside.active -> EnterTransition.None
        // back from a pushed page that Navigation took for a step forward
        !initialState.isTabs() && isStepBack(navController) -> detailsPopEnterTransition()
        else -> fadeAndGrow()
    }

internal fun underPageExit(): ExitTransition = if (ArrivalFromOutside.active) ExitTransition.None else fade()

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.underPageSwipeEnter(): EnterTransition =
    when {
        ArrivalFromOutside.active -> EnterTransition.None
        !targetState.isTabs() -> detailsPopEnterTransition()
        else -> fadeAndGrow()
    }

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.underPageSwipeExit(): ExitTransition =
    when {
        ArrivalFromOutside.active -> ExitTransition.None
        !initialState.isTabs() -> detailsPopExitTransition()
        else -> fade()
    }
