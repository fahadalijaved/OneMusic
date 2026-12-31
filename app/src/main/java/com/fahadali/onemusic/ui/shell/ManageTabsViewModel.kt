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

/** Manage tabs: the arrangement, and every change written straight to the settings (the main screen follows them). */
class ManageTabsViewModel(private val tabSettings: TabSettings) : ViewModel() {

    val tabs: StateFlow<TabArrangement> =
        tabSettings.flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), tabSettings.current)

    /** Turns [tab] on or off. Returns false (and changes nothing) for the last tab that is on. */
    fun setOn(tab: MainTab, on: Boolean): Boolean {
        val now = tabSettings.current
        if (!on && now.isLastOn(tab)) return false
        tabSettings.save(now.withTab(tab, on))
        return true
    }

    /** Stores a new order ([order]: every tab once), keeping which tabs are off. */
    fun setOrder(order: List<MainTab>) {
        val now = tabSettings.current
        if (order == now.order) return
        tabSettings.save(now.copy(order = order))
    }

    companion object {
        val Factory = viewModelFactory {
            initializer { ManageTabsViewModel(TabSettings(this[APPLICATION_KEY]!!.graph.settings)) }
        }
    }
}
