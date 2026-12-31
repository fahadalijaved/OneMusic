package com.fahadali.onemusic.ui.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.graph
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * The main screen's state: which tabs it shows, in which order (starting with the stored arrangement, so the first frame is right),
 * and where each tab's list was scrolled to.
 */
class MainViewModel(tabSettings: TabSettings) : ViewModel() {

    val tabs: StateFlow<TabArrangement> =
        tabSettings.flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), tabSettings.current)

    /** Where each tab's list was scrolled to when its page last went away; kept while the screen is made again (fold, unfold). */
    val scrolls = HashMap<MainTab, IntArray>()

    /** The same for the tabs made of shelves: where each shelf was, too. */
    val states = HashMap<MainTab, android.os.Bundle>()

    companion object {
        val Factory = viewModelFactory {
            initializer { MainViewModel(TabSettings(this[APPLICATION_KEY]!!.graph.settings)) }
        }
    }
}
